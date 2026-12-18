package com.gitpocket.app.dns;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;

/** IPv4 + UDP framing helpers for the TUN interface. */
public final class DnsPacket {
    private static final AtomicInteger PACKET_ID = new AtomicInteger(0x1200);

    public static final class UdpQuery {
        public final byte[] srcIp;
        public final byte[] dstIp;
        public final int srcPort;
        public final int dstPort;
        public final byte[] payload;

        UdpQuery(byte[] srcIp, byte[] dstIp, int srcPort, int dstPort, byte[] payload) {
            this.srcIp = srcIp;
            this.dstIp = dstIp;
            this.srcPort = srcPort;
            this.dstPort = dstPort;
            this.payload = payload;
        }
    }

    private DnsPacket() {
    }

    public static UdpQuery parseQuery(byte[] packet, int length) {
        if (packet == null || length < 28 || length > packet.length) {
            return null;
        }
        int version = (packet[0] & 0xF0) >>> 4;
        int ihl = (packet[0] & 0x0F) * 4;
        if (version != 4 || ihl < 20 || ihl + 8 > length) {
            return null;
        }
        int totalLength = DnsWire.u16(packet, 2);
        if (totalLength < ihl + 8 + 12) {
            return null;
        }
        if (totalLength > length) {
            totalLength = length;
        }
        if ((packet[9] & 0xFF) != 17) {
            return null; // not UDP
        }
        int fragment = DnsWire.u16(packet, 6);
        if ((fragment & 0x3FFF) != 0) {
            return null; // fragmented or non-last fragment: ignore
        }
        int udp = ihl;
        int srcPort = DnsWire.u16(packet, udp);
        int dstPort = DnsWire.u16(packet, udp + 2);
        int udpLength = DnsWire.u16(packet, udp + 4);
        if (dstPort != 53) {
            return null;
        }
        if (udpLength < 8 + 12 || udp + udpLength > totalLength) {
            return null;
        }
        int payloadLength = udpLength - 8;
        int payloadStart = udp + 8;
        byte[] srcIp = Arrays.copyOfRange(packet, 12, 16);
        byte[] dstIp = Arrays.copyOfRange(packet, 16, 20);
        byte[] payload = Arrays.copyOfRange(packet, payloadStart, payloadStart + payloadLength);
        return new UdpQuery(srcIp, dstIp, srcPort, dstPort, payload);
    }

    public static byte[] buildUdpResponse(UdpQuery query, byte[] dnsPayload) {
        if (query == null || dnsPayload == null) {
            return null;
        }
        int total = 20 + 8 + dnsPayload.length;
        byte[] packet = new byte[total];
        packet[0] = 0x45;
        packet[1] = 0;
        DnsWire.putU16(packet, 2, total);
        DnsWire.putU16(packet, 4, PACKET_ID.incrementAndGet() & 0xFFFF);
        DnsWire.putU16(packet, 6, 0x4000); // DF
        packet[8] = 64;
        packet[9] = 17;
        System.arraycopy(query.dstIp, 0, packet, 12, 4);
        System.arraycopy(query.srcIp, 0, packet, 16, 4);
        DnsWire.putU16(packet, 10, checksum(packet, 0, 20));

        int udp = 20;
        DnsWire.putU16(packet, udp, query.dstPort);
        DnsWire.putU16(packet, udp + 2, query.srcPort);
        DnsWire.putU16(packet, udp + 4, 8 + dnsPayload.length);
        DnsWire.putU16(packet, udp + 6, 0); // UDP checksum 0 is legal for IPv4
        System.arraycopy(dnsPayload, 0, packet, udp + 8, dnsPayload.length);
        return packet;
    }

    public static int checksum(byte[] data, int offset, int length) {
        long sum = 0;
        int end = offset + length;
        for (int i = offset; i + 1 < end; i += 2) {
            sum += ((data[i] & 0xFF) << 8) | (data[i + 1] & 0xFF);
        }
        if ((length & 1) != 0) {
            sum += (data[end - 1] & 0xFF) << 8;
        }
        while ((sum >>> 16) != 0) {
            sum = (sum & 0xFFFF) + (sum >>> 16);
        }
        return (int) (~sum & 0xFFFF);
    }
}