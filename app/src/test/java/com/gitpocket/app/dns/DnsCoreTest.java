package com.gitpocket.app.dns;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.IOException;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import okhttp3.OkHttpClient;

/** Pure-JVM tests for the DNS wire codec, TUN packet framing, cache and DoH client logic. */
public class DnsCoreTest {

    // ---------------------------------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------------------------------

    static byte[] answerResponse(byte[] query, String ip, int ttl, int rcode) {
        DnsWire.Question q = DnsWire.parseQuestion(query, query.length);
        assertNotNull(q);
        int qEnd = q.endOffset;
        boolean hasAnswer = ip != null;
        int answerLen = hasAnswer ? 16 : 0; // name ptr(2) + type(2) + class(2) + ttl(4) + rdlen(2) + ipv4(4)
        byte[] out = new byte[qEnd + answerLen];
        System.arraycopy(query, 0, out, 0, qEnd);
        int flags = 0x8180 | (rcode & 0x0F); // QR + RD + RA
        DnsWire.putU16(out, 2, flags);
        DnsWire.putU16(out, 4, 1);
        DnsWire.putU16(out, 6, hasAnswer ? 1 : 0);
        DnsWire.putU16(out, 8, 0);
        DnsWire.putU16(out, 10, 0);
        if (hasAnswer) {
            int p = qEnd;
            DnsWire.putU16(out, p, 0xC00C); // pointer to question name at offset 12
            DnsWire.putU16(out, p + 2, 1); // A
            DnsWire.putU16(out, p + 4, 1); // IN
            out[p + 6] = (byte) ((ttl >>> 24) & 0xFF);
            out[p + 7] = (byte) ((ttl >>> 16) & 0xFF);
            out[p + 8] = (byte) ((ttl >>> 8) & 0xFF);
            out[p + 9] = (byte) (ttl & 0xFF);
            DnsWire.putU16(out, p + 10, 4);
            String[] parts = ip.split("\\.");
            for (int i = 0; i < 4; i++) {
                out[p + 12 + i] = (byte) Integer.parseInt(parts[i]);
            }
        }
        return out;
    }

    static byte[] withDifferentId(byte[] query, int id) {
        byte[] copy = query.clone();
        copy[0] = (byte) ((id >>> 8) & 0xFF);
        copy[1] = (byte) (id & 0xFF);
        return copy;
    }

    static byte[] queryWithOpt(byte[] query, boolean dnssecDo) {
        byte[] out = new byte[query.length + 11];
        System.arraycopy(query, 0, out, 0, query.length);
        DnsWire.putU16(out, 10, 1); // ARCOUNT = 1
        int p = query.length;
        out[p] = 0; // root name
        DnsWire.putU16(out, p + 1, 41); // OPT
        DnsWire.putU16(out, p + 3, 4096); // UDP payload size
        out[p + 5] = 0;
        out[p + 6] = 0;
        out[p + 7] = dnssecDo ? (byte) 0x80 : 0; // DO bit is high bit of lower 16-bit flags
        out[p + 8] = 0;
        DnsWire.putU16(out, p + 9, 0); // RDLENGTH
        return out;
    }

    // ---------------------------------------------------------------------------------------------
    // DnsWire
    // ---------------------------------------------------------------------------------------------

    @Test
    public void buildQuery_encodesNameTypeAndHeader() {
        byte[] q = DnsWire.buildQuery("github.com", DnsWire.TYPE_A);
        assertEquals(12 + 1 + 6 + 1 + 3 + 1 + 4, q.length);
        assertEquals(0x01, q[2]); // RD set
        assertEquals((byte) 0x00, q[3]);
        DnsWire.Question parsed = DnsWire.parseQuestion(q, q.length);
        assertNotNull(parsed);
        assertEquals("github.com", parsed.name);
        assertEquals(1, parsed.type);
        assertEquals(1, parsed.qclass);
        assertEquals(q.length, parsed.endOffset);
        assertEquals("github.com", DnsWire.questionName(q, q.length));
        assertEquals(1, DnsWire.questionType(q, q.length));
    }

    @Test
    public void buildQuery_handlesTrailingDotUppercaseAndUnicode() {
        byte[] upper = DnsWire.buildQuery("GitHub.COM.", DnsWire.TYPE_AAAA);
        DnsWire.Question parsed = DnsWire.parseQuestion(upper, upper.length);
        assertNotNull(parsed);
        assertEquals("GitHub.COM", parsed.name);
        assertEquals(28, parsed.type);

        byte[] idn = DnsWire.buildQuery("例子.测试", DnsWire.TYPE_A);
        DnsWire.Question idnQ = DnsWire.parseQuestion(idn, idn.length);
        assertNotNull(idnQ);
        assertTrue(idnQ.name.startsWith("xn--"));
    }

    @Test
    public void parseQuestion_rejectsMalformedInput() {
        assertNull(DnsWire.parseQuestion(null, 12));
        assertNull(DnsWire.parseQuestion(new byte[11], 11));
        byte[] q = DnsWire.buildQuery("github.com", 1);
        assertNull(DnsWire.parseQuestion(q, 14));
        byte[] truncated = new byte[q.length - 3];
        System.arraycopy(q, 0, truncated, 0, truncated.length);
        assertNull(DnsWire.parseQuestion(truncated, truncated.length));
        byte[] zeroQuestions = q.clone();
        DnsWire.putU16(zeroQuestions, 4, 0);
        assertNull(DnsWire.parseQuestion(zeroQuestions, zeroQuestions.length));
    }

    @Test
    public void cacheKey_ignoresTxIdAndDistinguishesTypeAndDnssec() {
        byte[] q1 = withDifferentId(DnsWire.buildQuery("github.com", 1), 0x1234);
        byte[] q2 = withDifferentId(DnsWire.buildQuery("github.com", 1), 0xABCD);
        assertEquals(DnsWire.cacheKey(q1, q1.length), DnsWire.cacheKey(q2, q2.length));

        byte[] aaaa = DnsWire.buildQuery("github.com", 28);
        assertFalse(DnsWire.cacheKey(aaaa, aaaa.length).equals(DnsWire.cacheKey(q1, q1.length)));

        byte[] plain = queryWithOpt(DnsWire.buildQuery("github.com", 1), false);
        byte[] doQuery = queryWithOpt(DnsWire.buildQuery("github.com", 1), true);
        String plainKey = DnsWire.cacheKey(plain, plain.length);
        String doKey = DnsWire.cacheKey(doQuery, doQuery.length);
        assertTrue(plainKey.endsWith("|1|1"));
        // DO bit is ignored so prefetched plain queries hit resolver queries with EDNS/DNSSEC.
        assertEquals(plainKey, doKey);

        // A response must never be used as a cache key.
        byte[] response = answerResponse(q1, "140.82.121.4", 60, 0);
        assertNull(DnsWire.cacheKey(response, response.length));
        assertNull(DnsWire.cacheKey(null, 0));
    }

    @Test
    public void errorResponse_preservesQuestionAndSetsRcode() {
        byte[] q = DnsWire.buildQuery("api.github.com", 1);
        byte[] err = DnsWire.buildErrorResponse(q, q.length, 2);
        assertNotNull(err);
        assertTrue(DnsWire.isResponse(err, err.length));
        assertEquals(2, DnsWire.rcode(err, err.length));
        assertEquals(0x81, err[2] & 0xFF & 0x81); // QR set, RD kept
        assertEquals(1, DnsWire.u16(err, 4));
        assertEquals(0, DnsWire.u16(err, 6));
        assertEquals("api.github.com", DnsWire.questionName(err, err.length));
        assertEquals(err.length, DnsWire.parseQuestion(q, q.length).endOffset);
        assertNull(DnsWire.buildErrorResponse(new byte[4], 4, 2));
    }

    @Test
    public void noDataResponse_isNoErrorEmptyAnswerForAaaaAndHttps() {
        for (int type : new int[]{DnsWire.TYPE_AAAA, DnsWire.TYPE_HTTPS}) {
            byte[] q = DnsWire.buildQuery("raw.githubusercontent.com", type);
            byte[] nodata = DnsWire.buildNoDataResponse(q, q.length);
            assertNotNull(nodata);
            assertTrue(DnsWire.isResponse(nodata, nodata.length));
            assertEquals(0, DnsWire.rcode(nodata, nodata.length));
            assertEquals(1, DnsWire.u16(nodata, 4));
            assertEquals(0, DnsWire.u16(nodata, 6));
            assertEquals(0, DnsWire.u16(nodata, 8));
            assertEquals(0, DnsWire.u16(nodata, 10));
            assertEquals("raw.githubusercontent.com", DnsWire.questionName(nodata, nodata.length));
            assertEquals(type, DnsWire.questionType(nodata, nodata.length));
            assertTrue(DnsWire.extractIPv4(nodata, nodata.length).isEmpty());
        }
        assertNull(DnsWire.buildNoDataResponse(new byte[4], 4));
    }

    @Test
    public void withId_rewritesFirstTwoBytesWithoutSharingArray() {
        byte[] src = {(byte) 0xAA, (byte) 0xBB, 0x12, 0x34};
        byte[] out = DnsWire.withId(src, 0x0102);
        assertEquals((byte) 0x01, out[0]);
        assertEquals((byte) 0x02, out[1]);
        assertEquals((byte) 0x12, out[2]);
        assertEquals((byte) 0xAA, src[0]);
        assertEquals((byte) 0xBB, src[1]);
    }

    @Test
    public void extractIPv4_readsCompressedAnswerAndSkipsNonARecords() {
        byte[] q = DnsWire.buildQuery("github.com", 1);
        byte[] resp = answerResponse(q, "140.82.121.4", 300, 0);
        List<String> ips = DnsWire.extractIPv4(resp, resp.length);
        assertEquals(1, ips.size());
        assertEquals("140.82.121.4", ips.get(0));

        // Build a response with a CNAME answer followed by an A answer using a compressed name pointing at the CNAME target.
        int qEnd = DnsWire.parseQuestion(q, q.length).endOffset;
        byte[] cnameTarget = {0x03, 'f', 'o', 'o', 0x00}; // foo.
        int cnameLen = 2 + 10 + cnameTarget.length;
        int aLen = 2 + 10 + 4;
        byte[] out = new byte[qEnd + cnameLen + aLen];
        System.arraycopy(resp, 0, out, 0, qEnd);
        DnsWire.putU16(out, 6, 2);
        int p = qEnd;
        // CNAME record github.com -> foo.
        DnsWire.putU16(out, p, 0xC00C);
        DnsWire.putU16(out, p + 2, 5);
        DnsWire.putU16(out, p + 4, 1);
        DnsWire.putU16(out, p + 8, 60); // ttl low bytes fine
        DnsWire.putU16(out, p + 10, cnameTarget.length);
        System.arraycopy(cnameTarget, 0, out, p + 12, cnameTarget.length);
        int targetStart = p + 12;
        p += cnameLen;
        // A record for CNAME target using pointer to targetStart.
        DnsWire.putU16(out, p, 0xC000 | targetStart);
        DnsWire.putU16(out, p + 2, 1);
        DnsWire.putU16(out, p + 4, 1);
        DnsWire.putU16(out, p + 8, 60);
        DnsWire.putU16(out, p + 10, 4);
        out[p + 12] = 20;
        out[p + 13] = (byte) 205;
        out[p + 14] = (byte) 233;
        out[p + 15] = 40;
        List<String> ips2 = DnsWire.extractIPv4(out, out.length);
        assertEquals(1, ips2.size());
        assertEquals("20.205.233.40", ips2.get(0));
    }

    @Test
    public void minTtl_clampsAndIgnoresOptRecord() {
        byte[] q = DnsWire.buildQuery("github.com", 1);
        byte[] r120 = answerResponse(q, "1.2.3.4", 120, 0);
        assertEquals(120, DnsWire.minTtl(r120, r120.length));
        byte[] rMax = answerResponse(q, "1.2.3.4", 86400, 0);
        assertEquals(3600, DnsWire.minTtl(rMax, rMax.length));
        byte[] rMin = answerResponse(q, "1.2.3.4", 1, 0);
        assertEquals(15, DnsWire.minTtl(rMin, rMin.length));
        byte[] rNx = answerResponse(q, null, 0, 3);
        assertEquals(60, DnsWire.minTtl(rNx, rNx.length));
        // answer 40s vs OPT TTL 0 attached after answer: min should remain 40
        byte[] resp = answerResponse(q, "1.2.3.4", 40, 0);
        int oldLen = resp.length;
        byte[] withOpt = new byte[oldLen + 11];
        System.arraycopy(resp, 0, withOpt, 0, oldLen);
        DnsWire.putU16(withOpt, 10, 1);
        int p = oldLen;
        withOpt[p] = 0;
        DnsWire.putU16(withOpt, p + 1, 41);
        DnsWire.putU16(withOpt, p + 3, 4096);
        DnsWire.putU16(withOpt, p + 9, 0);
        assertEquals(40, DnsWire.minTtl(withOpt, withOpt.length));
        // Clamps
        assertEquals(30, DnsWire.minTtl(new byte[4], 4));
    }

    // ---------------------------------------------------------------------------------------------
    // DnsPacket
    // ---------------------------------------------------------------------------------------------

    private static byte[] ipv4UdpPacket(byte[] src, byte[] dst, int srcPort, int dstPort, byte[] payload, int protocol) {
        int total = 20 + 8 + payload.length;
        byte[] packet = new byte[total];
        packet[0] = 0x45;
        packet[1] = 0;
        DnsWire.putU16(packet, 2, total);
        DnsWire.putU16(packet, 6, 0x4000);
        packet[8] = 64;
        packet[9] = (byte) protocol;
        System.arraycopy(src, 0, packet, 12, 4);
        System.arraycopy(dst, 0, packet, 16, 4);
        DnsWire.putU16(packet, 10, DnsPacket.checksum(packet, 0, 20));
        DnsWire.putU16(packet, 20, srcPort);
        DnsWire.putU16(packet, 22, dstPort);
        DnsWire.putU16(packet, 24, 8 + payload.length);
        DnsWire.putU16(packet, 26, 0);
        System.arraycopy(payload, 0, packet, 28, payload.length);
        return packet;
    }

    @Test
    public void dnsPacket_parsesIpv4UdpDnsQueryAndBuildsResponse() {
        byte[] src = {10, 26, 0, 2};
        byte[] dst = {10, 26, 0, 1};
        byte[] dns = DnsWire.buildQuery("github.com", 1);
        byte[] packet = ipv4UdpPacket(src, dst, 53000, 53, dns, 17);

        DnsPacket.UdpQuery q = DnsPacket.parseQuery(packet, packet.length);
        assertNotNull(q);
        assertArrayEquals(src, q.srcIp);
        assertArrayEquals(dst, q.dstIp);
        assertEquals(53000, q.srcPort);
        assertEquals(53, q.dstPort);
        assertArrayEquals(dns, q.payload);

        byte[] replyDns = answerResponse(dns, "140.82.121.4", 60, 0);
        byte[] resp = DnsPacket.buildUdpResponse(q, replyDns);
        assertNotNull(resp);
        assertEquals(20 + 8 + replyDns.length, resp.length);
        assertEquals(0x45, resp[0] & 0xFF);
        assertEquals(17, resp[9] & 0xFF);
        assertArrayEquals(dst, java.util.Arrays.copyOfRange(resp, 12, 16));
        assertArrayEquals(src, java.util.Arrays.copyOfRange(resp, 16, 20));
        assertEquals(53, DnsWire.u16(resp, 20));
        assertEquals(53000, DnsWire.u16(resp, 22));
        assertEquals(8 + replyDns.length, DnsWire.u16(resp, 24));
        assertArrayEquals(replyDns, java.util.Arrays.copyOfRange(resp, 28, resp.length));
        assertEquals(0, DnsPacket.checksum(resp, 0, 20));
        // Parsing our own reply with a DNS port check would be rejected (dstPort isn't 53), as intended.
        assertNull(DnsPacket.parseQuery(resp, resp.length));
    }

    @Test
    public void dnsPacket_rejectsInvalidOrForeignPackets() {
        byte[] src = {10, 26, 0, 2};
        byte[] dst = {10, 26, 0, 1};
        byte[] dns = DnsWire.buildQuery("github.com", 1);
        byte[] good = ipv4UdpPacket(src, dst, 53000, 53, dns, 17);
        assertNull(DnsPacket.parseQuery(null, 40));
        assertNull(DnsPacket.parseQuery(good, 20));
        assertNull(DnsPacket.parseQuery(good, good.length + 5));
        assertNull(DnsPacket.parseQuery(new byte[60], 60));

        byte[] wrongPort = ipv4UdpPacket(src, dst, 53000, 80, dns, 17);
        assertNull(DnsPacket.parseQuery(wrongPort, wrongPort.length));

        byte[] tcp = ipv4UdpPacket(src, dst, 53000, 53, dns, 6);
        assertNull(DnsPacket.parseQuery(tcp, tcp.length));

        byte[] udpTooShort = new byte[]{1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11};
        byte[] wrongProto = ipv4UdpPacket(src, dst, 53000, 53, udpTooShort, 17);
        DnsWire.putU16(wrongProto, 2, 16);
        assertNull(DnsPacket.parseQuery(wrongProto, wrongProto.length));

        byte[] fragment = good.clone();
        DnsWire.putU16(fragment, 6, 0x2000); // MF
        assertNull(DnsPacket.parseQuery(fragment, fragment.length));

        byte[] fragmentOffset = good.clone();
        DnsWire.putU16(fragmentOffset, 6, 0x0001);
        assertNull(DnsPacket.parseQuery(fragmentOffset, fragmentOffset.length));

        byte[] ipv6 = good.clone();
        ipv6[0] = 0x60;
        assertNull(DnsPacket.parseQuery(ipv6, ipv6.length));

        byte[] wrongUdpLen = good.clone();
        DnsWire.putU16(wrongUdpLen, 24, 8); // no room for DNS header
        assertNull(DnsPacket.parseQuery(wrongUdpLen, wrongUdpLen.length));

        byte[] udpLenPastTotal = good.clone();
        DnsWire.putU16(udpLenPastTotal, 24, 60000);
        assertNull(DnsPacket.parseQuery(udpLenPastTotal, udpLenPastTotal.length));
    }

    @Test
    public void checksum_matchesKnownVector() {
        // Classic IPv4 header example (Wikipedia) without options.
        byte[] header = {
                0x45, 0x00, 0x00, 0x73, 0x00, 0x00, 0x40, 0x00, 0x40, 0x11,
                0x00, 0x00, (byte) 0xC0, (byte) 0xA8, 0x00, 0x01, (byte) 0xC0, (byte) 0xA8, 0x00, (byte) 0xC7
        };
        assertEquals(0xB861, DnsPacket.checksum(header, 0, 20));
        DnsWire.putU16(header, 10, 0xB861);
        assertEquals(0, DnsPacket.checksum(header, 0, 20));
    }

    // ---------------------------------------------------------------------------------------------
    // DnsCache + DohClient
    // ---------------------------------------------------------------------------------------------

    @Test
    public void dnsCache_rewritesTxIdAndEvictsToMaxSize() {
        DnsCache cache = new DnsCache();
        byte[] q = DnsWire.buildQuery("github.com", 1);
        byte[] resp = answerResponse(q, "140.82.121.4", 300, 0);
        String key = DnsWire.cacheKey(q, q.length);
        cache.put(key, resp);
        byte[] got = cache.get(key, 0xBEEF);
        assertNotNull(got);
        assertEquals((byte) 0xBE, got[0]);
        assertEquals((byte) 0xEF, got[1]);
        assertEquals("140.82.121.4", DnsWire.extractIPv4(got, got.length).get(0));
        assertNull(cache.get("missing", 1));

        cache.put(null, resp);
        cache.put(key, new byte[4]);
        cache.put(key, new byte[12]); // not a response
        assertEquals(1, cache.size());

        DnsCache small = new DnsCache();
        for (int i = 0; i < 1100; i++) {
            byte[] qi = DnsWire.buildQuery("host" + i + ".example.com", 1);
            small.put(DnsWire.cacheKey(qi, qi.length), answerResponse(qi, "1.2.3.4", 60, 0));
        }
        assertEquals(1024, small.size());
        small.clear();
        assertEquals(0, small.size());
    }

    @Test
    public void dnsCache_servesStaleAndDoesNotCacheTransientFailures() {
        DnsCache cache = new DnsCache();
        byte[] q = DnsWire.buildQuery("github.com", 1);
        byte[] resp = answerResponse(q, "140.82.121.4", 300, 0);
        String key = DnsWire.cacheKey(q, q.length);
        long now = System.currentTimeMillis();
        cache.putForTest(key, resp, now - 1000L);
        DnsCache.Hit stale = cache.getHit(key, 0x1234);
        assertNotNull(stale);
        assertTrue(stale.stale);
        assertEquals(0x12, stale.response[0]);
        assertEquals(0x34, stale.response[1]);
        assertEquals("140.82.121.4", DnsWire.extractIPv4(stale.response, stale.response.length).get(0));
        assertNull(cache.get(key, 1)); // get() returns fresh entries only

        cache.putForTest(key, resp, now - 7L * 60L * 60L * 1000L);
        assertNull(cache.getHit(key, 1));

        DnsCache failures = new DnsCache();
        byte[] servfail = answerResponse(q, null, 0, 2);
        failures.put(key, servfail);
        assertEquals(0, failures.size());
        byte[] nxdomain = answerResponse(q, null, 0, 3);
        failures.put(key, nxdomain);
        assertEquals(1, failures.size());
        assertNotNull(failures.get(key, 1));
    }

    @Test
    public void dohClient_usesCacheRewritesIdAndValidates() throws Exception {
        byte[] q = DnsWire.buildQuery("github.com", 1);
        byte[] resp = answerResponse(q, "140.82.121.4", 300, 0);
        byte[] wrongIdResp = withDifferentId(resp, 0x7777);
        AtomicInteger calls = new AtomicInteger();
        List<byte[]> seenQueries = new ArrayList<>();
        DohTransport transport = query -> {
            calls.incrementAndGet();
            seenQueries.add(query);
            return wrongIdResp;
        };
        DohClient client = new DohClient(DohProvider.ALI, transport);

        byte[] first = client.resolve(q);
        assertEquals(1, calls.get());
        assertEquals((byte) q[0], first[0]);
        assertEquals((byte) q[1], first[1]);
        assertArrayEquals(q, seenQueries.get(0));

        // Same question, new transaction id: served from cache, id matches the new query.
        byte[] q2 = withDifferentId(q, 0x2222);
        byte[] second = client.resolve(q2);
        assertEquals(1, calls.get());
        assertEquals((byte) 0x22, second[0]);
        assertEquals((byte) 0x22, second[1]);
        assertEquals("140.82.121.4", DnsWire.extractIPv4(second, second.length).get(0));

        // resolveIPv4 shares the same cache entry.
        List<String> ips = client.resolveIPv4("github.com");
        assertEquals(1, calls.get());
        assertEquals(1, ips.size());
        assertEquals("140.82.121.4", ips.get(0));
        client.close();
        assertEquals("ali", client.provider().id);
    }

    @Test
    public void dohClient_rejectsBadPayloadsAndReportsDnsErrors() throws Exception {
        byte[] q = DnsWire.buildQuery("github.com", 1);
        DohClient invalid = new DohClient(DohProvider.ALI, query -> new byte[]{1, 2, 3});
        try {
            invalid.resolve(q);
            fail("expected IOException for short response");
        } catch (IOException expected) {
        }
        DohClient notAResponse = new DohClient(DohProvider.ALI, query -> DnsWire.buildQuery("github.com", 1));
        try {
            notAResponse.resolve(q);
            fail("expected IOException for query-echo");
        } catch (IOException expected) {
        }
        DohClient nullResponse = new DohClient(DohProvider.ALI, query -> null);
        try {
            nullResponse.resolve(q);
            fail("expected IOException for null response");
        } catch (IOException expected) {
        }
        try {
            nullResponse.resolve(new byte[4]);
            fail("expected IOException for malformed query");
        } catch (IOException expected) {
        }

        byte[] nxdomain = answerResponse(q, null, 0, 3);
        DohClient failingDns = new DohClient(DohProvider.ALI, query -> nxdomain);
        try {
            failingDns.resolveIPv4("github.com");
            fail("expected IOException on NXDOMAIN");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("rcode=3"));
        }

        byte[] noAnswer = answerResponse(q, null, 0, 0);
        DohClient empty = new DohClient(DohProvider.ALI, query -> noAnswer);
        try {
            empty.resolveIPv4("github.com");
            fail("expected UnknownHostException when NOERROR has no A record");
        } catch (java.net.UnknownHostException expected) {
        }
    }

    @Test
    public void dohClient_lookupReturnsInetAddressesAndBootstrapDnsIsFixed() throws Exception {
        byte[] q = DnsWire.buildQuery("github.com", 1);
        byte[] resp = answerResponse(q, "140.82.121.4", 300, 0);
        DohClient client = new DohClient(DohProvider.ALI, query -> resp);
        List<InetAddress> addresses = client.lookup("github.com");
        assertEquals(1, addresses.size());
        assertEquals("140.82.121.4", addresses.get(0).getHostAddress());

        DohClient dead = new DohClient(DohProvider.ALI, query -> {
            throw new IOException("network down");
        });
        try {
            dead.lookup("github.com");
            fail("expected UnknownHostException");
        } catch (java.net.UnknownHostException expected) {
            assertTrue(expected.getMessage().contains("network down"));
        }

        // Bootstrap DNS must resolve the DoH hostname without consulting the system resolver.
        OkHttpClient http = DohClient.buildHttpClient(DohProvider.ALI);
        List<InetAddress> boot = http.dns().lookup("dns.alidns.com");
        assertEquals(2, boot.size());
        assertEquals("223.5.5.5", boot.get(0).getHostAddress());
        assertEquals("223.6.6.6", boot.get(1).getHostAddress());
        http.dispatcher().executorService().shutdown();
        http.connectionPool().evictAll();
    }

    @Test
    public void dohProviders_areCompleteAndStable() {
        assertEquals(4, DohProvider.values().length);
        for (DohProvider p : DohProvider.values()) {
            assertNotNull(p.id);
            assertNotNull(p.displayName);
            assertTrue(p.url.startsWith("https://"));
            assertTrue(p.bootstrapIps.length >= 1);
            assertEquals(p, DohProvider.fromId(p.id));
            assertEquals(java.util.Arrays.asList(DohProvider.values()).indexOf(p), DohProvider.indexOf(p.id));
        }
        assertEquals(DohProvider.ALI, DohProvider.fromId("nope"));
        assertEquals("https://dns.alidns.com/dns-query", DohProvider.ALI.url);
        assertEquals("https://doh.pub/dns-query", DohProvider.DNSPOD.url);
        assertEquals(4, DohProvider.displayNames().length);
    }

    @Test
    public void dohClient_hedgesSlowPrimaryToBackup() throws Exception {
        byte[] q = DnsWire.buildQuery("github.com", 1);
        byte[] backupResp = answerResponse(q, "20.205.243.166", 60, 0);
        AtomicInteger primaryCalls = new AtomicInteger();
        DohTransport slow = query -> {
            primaryCalls.incrementAndGet();
            try {
                Thread.sleep(1200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("interrupted", e);
            }
            return answerResponse(query, "1.1.1.1", 60, 0);
        };
        DohTransport fast = query -> {
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("interrupted", e);
            }
            return backupResp;
        };
        DohClient client = new DohClient(
                Arrays.asList(DohProvider.ALI, DohProvider.DNSPOD),
                Arrays.asList(slow, fast));
        long start = System.nanoTime();
        byte[] result = client.resolve(q);
        long elapsedMs = (System.nanoTime() - start) / 1_000_000L;
        assertEquals("20.205.243.166", DnsWire.extractIPv4(result, result.length).get(0));
        assertTrue("hedged query took " + elapsedMs + " ms", elapsedMs < 900);
        assertEquals(1, primaryCalls.get());
        client.close();
    }

    @Test
    public void dohClient_failsOverImmediatelyAndCoolsDownFailedProvider() throws Exception {
        byte[] q1 = DnsWire.buildQuery("github.com", 1);
        byte[] q2 = DnsWire.buildQuery("api.github.com", 1);
        AtomicInteger badCalls = new AtomicInteger();
        AtomicInteger goodCalls = new AtomicInteger();
        DohTransport bad = query -> {
            badCalls.incrementAndGet();
            throw new IOException("primary down");
        };
        DohTransport good = query -> {
            goodCalls.incrementAndGet();
            return answerResponse(query, "20.205.243.168", 60, 0);
        };
        DohClient client = new DohClient(
                Arrays.asList(DohProvider.ALI, DohProvider.DNSPOD),
                Arrays.asList(bad, good));
        assertNotNull(client.resolve(q1));
        assertEquals(1, badCalls.get());
        assertEquals(1, goodCalls.get());
        assertNotNull(client.resolve(q2));
        // Primary is in cooldown and moved behind the healthy backup, so it is not called again.
        assertEquals(1, badCalls.get());
        assertEquals(2, goodCalls.get());
        client.close();
    }

    @Test
    public void dohClient_coalescesConcurrentIdenticalQueries() throws Exception {
        byte[] q1 = DnsWire.buildQuery("github.com", 1);
        byte[] q2 = withDifferentId(q1, 0x2222);
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        DohTransport transport = query -> {
            calls.incrementAndGet();
            entered.countDown();
            try {
                release.await(2, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("interrupted", e);
            }
            return answerResponse(query, "140.82.121.4", 300, 0);
        };
        DohClient client = new DohClient(DohProvider.ALI, transport);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<byte[]> f1 = pool.submit(() -> client.resolve(q1));
            assertTrue(entered.await(1, TimeUnit.SECONDS));
            Future<byte[]> f2 = pool.submit(() -> client.resolve(q2));
            Thread.sleep(60);
            release.countDown();
            byte[] r1 = f1.get(2, TimeUnit.SECONDS);
            byte[] r2 = f2.get(2, TimeUnit.SECONDS);
            assertEquals(1, calls.get());
            assertEquals((byte) q1[0], r1[0]);
            assertEquals((byte) q2[0], r2[0]);
            assertEquals("140.82.121.4", DnsWire.extractIPv4(r2, r2.length).get(0));
        } finally {
            pool.shutdownNow();
            client.close();
        }
    }

    @Test
    public void dohClient_servesStaleWhileRefreshingInBackground() throws Exception {
        byte[] q = DnsWire.buildQuery("github.com", 1);
        byte[] staleResp = answerResponse(q, "1.2.3.4", 60, 0);
        byte[] freshResp = answerResponse(q, "5.6.7.8", 60, 0);
        AtomicInteger calls = new AtomicInteger();
        CountDownLatch refreshed = new CountDownLatch(1);
        DohClient client = new DohClient(DohProvider.ALI, query -> {
            calls.incrementAndGet();
            refreshed.countDown();
            return freshResp;
        });
        client.seedCacheForTest(q, staleResp, System.currentTimeMillis() - 1000L);
        byte[] first = client.resolve(q);
        assertEquals("1.2.3.4", DnsWire.extractIPv4(first, first.length).get(0));
        assertTrue(refreshed.await(2, TimeUnit.SECONDS));
        long deadline = System.currentTimeMillis() + 1500L;
        List<String> ips = Collections.emptyList();
        while (System.currentTimeMillis() < deadline) {
            byte[] again = client.resolve(q);
            ips = DnsWire.extractIPv4(again, again.length);
            if (!ips.isEmpty() && "5.6.7.8".equals(ips.get(0))) {
                break;
            }
            Thread.sleep(20);
        }
        assertEquals("5.6.7.8", ips.get(0));
        assertEquals(1, calls.get());
        client.close();
    }
}
