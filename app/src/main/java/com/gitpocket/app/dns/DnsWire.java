package com.gitpocket.app.dns;

import java.io.ByteArrayOutputStream;
import java.net.IDN;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;

/** Minimal DNS wire-format codec (RFC 1035) for the DNS-only VPN and diagnostics. */
public final class DnsWire {
    public static final int TYPE_A = 1;
    public static final int TYPE_AAAA = 28;
    public static final int TYPE_OPT = 41;
    public static final int TYPE_HTTPS = 65;

    public static final class Question {
        public final String name;
        public final int type;
        public final int qclass;
        public final int endOffset;

        Question(String name, int type, int qclass, int endOffset) {
            this.name = name;
            this.type = type;
            this.qclass = qclass;
            this.endOffset = endOffset;
        }
    }

    private DnsWire() {
    }

    public static byte[] buildQuery(String domain, int qtype) {
        String host = domain == null ? "" : domain.trim();
        while (host.endsWith(".")) {
            host = host.substring(0, host.length() - 1);
        }
        try {
            host = IDN.toASCII(host);
        } catch (Exception ignored) {
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream(64);
        int id = ThreadLocalRandom.current().nextInt(0, 0x10000);
        writeU16(out, id);
        writeU16(out, 0x0100); // RD
        writeU16(out, 1);
        writeU16(out, 0);
        writeU16(out, 0);
        writeU16(out, 0);
        if (host.isEmpty()) {
            out.write(0);
        } else {
            for (String label : host.split("\\.")) {
                if (label.isEmpty()) {
                    continue;
                }
                byte[] bytes = label.getBytes(StandardCharsets.UTF_8);
                if (bytes.length > 63) {
                    bytes = new byte[0];
                }
                out.write(bytes.length);
                out.write(bytes, 0, bytes.length);
            }
            out.write(0);
        }
        writeU16(out, qtype);
        writeU16(out, 1);
        return out.toByteArray();
    }

    public static Question parseQuestion(byte[] data, int len) {
        if (data == null || len < 12 || len > data.length) {
            return null;
        }
        int qd = u16(data, 4);
        if (qd < 1) {
            return null;
        }
        int[] consumed = new int[1];
        String name = readName(data, 12, len, consumed);
        if (name == null || consumed[0] < 0 || consumed[0] + 4 > len) {
            return null;
        }
        int type = u16(data, consumed[0]);
        int qclass = u16(data, consumed[0] + 2);
        return new Question(name, type, qclass, consumed[0] + 4);
    }

    public static int questionType(byte[] data, int len) {
        Question q = parseQuestion(data, len);
        return q == null ? -1 : q.type;
    }

    public static String questionName(byte[] data, int len) {
        Question q = parseQuestion(data, len);
        return q == null ? null : q.name;
    }

    /**
     * Cache key ignores transaction id, EDNS padding and the DNSSEC DO bit so that prefetched
     * plain queries and resolver queries carrying different EDNS options share one entry.
     */
    public static String cacheKey(byte[] query, int len) {
        if (query == null || len < 12 || len > query.length || (query[2] & 0x80) != 0) {
            return null;
        }
        Question q = parseQuestion(query, len);
        if (q == null) {
            return null;
        }
        return q.name.toLowerCase(Locale.ROOT) + "|" + q.type + "|" + q.qclass;
    }

    public static byte[] buildErrorResponse(byte[] query, int len, int rcode) {
        Question q = parseQuestion(query, len);
        if (q == null) {
            return null;
        }
        byte[] out = new byte[q.endOffset];
        System.arraycopy(query, 0, out, 0, q.endOffset);
        int rd = u16(query, 2) & 0x0100;
        int flags = 0x8000 | 0x0080 | rd | (rcode & 0x000F);
        putU16(out, 2, flags);
        putU16(out, 4, 1);
        putU16(out, 6, 0);
        putU16(out, 8, 0);
        putU16(out, 10, 0);
        return out;
    }

    /** NOERROR + empty answer (NODATA), used for AAAA/HTTPS queries on our IPv4-only tunnel. */
    public static byte[] buildNoDataResponse(byte[] query, int len) {
        Question q = parseQuestion(query, len);
        if (q == null) {
            return null;
        }
        byte[] out = new byte[q.endOffset];
        System.arraycopy(query, 0, out, 0, q.endOffset);
        int rd = u16(query, 2) & 0x0100;
        putU16(out, 2, 0x8000 | 0x0080 | rd);
        putU16(out, 4, 1);
        putU16(out, 6, 0);
        putU16(out, 8, 0);
        putU16(out, 10, 0);
        return out;
    }

    public static boolean isResponse(byte[] data, int len) {
        return data != null && len >= 12 && len <= data.length && (data[2] & 0x80) != 0;
    }

    public static byte[] withId(byte[] response, int id) {
        byte[] out = response.clone();
        out[0] = (byte) ((id >>> 8) & 0xFF);
        out[1] = (byte) (id & 0xFF);
        return out;
    }

    /** Minimum TTL across answer/authority/additional records, clamped to 15..3600 seconds. */
    public static int minTtl(byte[] response, int len) {
        if (!isResponse(response, len)) {
            return 30;
        }
        int qd = u16(response, 4);
        int an = u16(response, 6);
        int ns = u16(response, 8);
        int ar = u16(response, 10);
        int p = 12;
        for (int i = 0; i < qd; i++) {
            int[] consumed = new int[1];
            int after = skipName(response, p, len, consumed);
            if (after < 0 || after + 4 > len) {
                return 30;
            }
            p = after + 4;
        }
        int min = Integer.MAX_VALUE;
        int records = an + ns + ar;
        for (int i = 0; i < records; i++) {
            int[] consumed = new int[1];
            int after = skipName(response, p, len, consumed);
            if (after < 0 || after + 10 > len) {
                break;
            }
            int type = u16(response, after);
            long ttl = u32(response, after + 4);
            int rdlen = u16(response, after + 8);
            int next = after + 10 + rdlen;
            if (next > len) {
                break;
            }
            if (type != TYPE_OPT) {
                min = (int) Math.min(min, ttl);
            }
            p = next;
        }
        int ttl = min == Integer.MAX_VALUE ? 60 : min;
        return Math.max(15, Math.min(3600, ttl));
    }

    public static List<String> extractIPv4(byte[] response, int len) {
        List<String> result = new ArrayList<>();
        if (!isResponse(response, len)) {
            return result;
        }
        int qd = u16(response, 4);
        int an = u16(response, 6);
        int p = 12;
        for (int i = 0; i < qd; i++) {
            int[] consumed = new int[1];
            int after = skipName(response, p, len, consumed);
            if (after < 0 || after + 4 > len) {
                return result;
            }
            p = after + 4;
        }
        for (int i = 0; i < an; i++) {
            int[] consumed = new int[1];
            int after = skipName(response, p, len, consumed);
            if (after < 0 || after + 10 > len) {
                break;
            }
            int type = u16(response, after);
            int qclass = u16(response, after + 2);
            int rdlen = u16(response, after + 8);
            int rdata = after + 10;
            if (rdata + rdlen > len) {
                break;
            }
            if (type == TYPE_A && qclass == 1 && rdlen == 4) {
                result.add((response[rdata] & 0xFF) + "." + (response[rdata + 1] & 0xFF)
                        + "." + (response[rdata + 2] & 0xFF) + "." + (response[rdata + 3] & 0xFF));
            }
            p = rdata + rdlen;
        }
        return result;
    }

    public static int rcode(byte[] response, int len) {
        if (response == null || len < 12) {
            return -1;
        }
        return response[3] & 0x0F;
    }

    static String readName(byte[] data, int offset, int len, int[] consumed) {
        StringBuilder sb = new StringBuilder();
        int p = offset;
        int end = -1;
        int jumps = 0;
        int total = 0;
        while (p >= 0 && p < len) {
            int l = data[p] & 0xFF;
            if (l == 0) {
                if (end < 0) {
                    end = p + 1;
                }
                break;
            }
            if ((l & 0xC0) == 0xC0) {
                if (p + 1 >= len) {
                    return null;
                }
                if (end < 0) {
                    end = p + 2;
                }
                int ptr = ((l & 0x3F) << 8) | (data[p + 1] & 0xFF);
                if (++jumps > 24 || ptr >= len) {
                    return null;
                }
                p = ptr;
                continue;
            }
            if ((l & 0xC0) != 0) {
                return null;
            }
            p++;
            if (p + l > len || total + l + 1 > 255) {
                return null;
            }
            total += l + 1;
            if (sb.length() > 0) {
                sb.append('.');
            }
            for (int i = 0; i < l; i++) {
                int c = data[p + i] & 0xFF;
                sb.append(c >= 33 && c <= 126 ? (char) c : '?');
            }
            p += l;
        }
        if (end < 0) {
            return null;
        }
        if (consumed != null) {
            consumed[0] = end;
        }
        return sb.length() == 0 ? "." : sb.toString();
    }

    static int skipName(byte[] data, int offset, int len, int[] consumed) {
        int p = offset;
        int end = -1;
        int jumps = 0;
        while (p >= 0 && p < len) {
            int l = data[p] & 0xFF;
            if (l == 0) {
                if (end < 0) {
                    end = p + 1;
                }
                break;
            }
            if ((l & 0xC0) == 0xC0) {
                if (p + 1 >= len) {
                    return -1;
                }
                if (end < 0) {
                    end = p + 2;
                }
                int ptr = ((l & 0x3F) << 8) | (data[p + 1] & 0xFF);
                if (++jumps > 24 || ptr >= len) {
                    return -1;
                }
                p = ptr;
                continue;
            }
            if ((l & 0xC0) != 0) {
                return -1;
            }
            p += 1 + l;
            if (p > len) {
                return -1;
            }
        }
        if (end < 0) {
            return -1;
        }
        if (consumed != null) {
            consumed[0] = end;
        }
        return end;
    }

    static int u16(byte[] data, int offset) {
        if (offset < 0 || offset + 2 > data.length) {
            return 0;
        }
        return ((data[offset] & 0xFF) << 8) | (data[offset + 1] & 0xFF);
    }

    static long u32(byte[] data, int offset) {
        if (offset < 0 || offset + 4 > data.length) {
            return 0;
        }
        return ((long) (data[offset] & 0xFF) << 24) | ((data[offset + 1] & 0xFF) << 16)
                | ((data[offset + 2] & 0xFF) << 8) | (data[offset + 3] & 0xFF);
    }

    static void putU16(byte[] data, int offset, int value) {
        data[offset] = (byte) ((value >>> 8) & 0xFF);
        data[offset + 1] = (byte) (value & 0xFF);
    }

    private static void writeU16(ByteArrayOutputStream out, int value) {
        out.write((value >>> 8) & 0xFF);
        out.write(value & 0xFF);
    }
}