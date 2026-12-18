package com.gitpocket.app.dns;

/** Curated DNS-over-HTTPS providers. Each one has fixed bootstrap IPs so DoH works even when system DNS is poisoned. */
public enum DohProvider {
    ALI("ali", "阿里 DNS", "dns.alidns.com", "https://dns.alidns.com/dns-query",
            new String[]{"223.5.5.5", "223.6.6.6"}, "国内节点 · 解析准确"),
    DNSPOD("dnspod", "DNSPod", "doh.pub", "https://doh.pub/dns-query",
            new String[]{"1.12.12.12", "120.53.53.53"}, "腾讯公共 DNS"),
    CLOUDFLARE("cloudflare", "Cloudflare", "cloudflare-dns.com", "https://cloudflare-dns.com/dns-query",
            new String[]{"1.1.1.1", "1.0.0.1"}, "海外隐私 DNS"),
    GOOGLE("google", "Google DNS", "dns.google", "https://dns.google/dns-query",
            new String[]{"8.8.8.8", "8.8.4.4"}, "Google 公共 DNS");

    public final String id;
    public final String displayName;
    public final String bootstrapHost;
    public final String url;
    public final String[] bootstrapIps;
    public final String description;

    DohProvider(String id, String displayName, String bootstrapHost, String url, String[] bootstrapIps, String description) {
        this.id = id;
        this.displayName = displayName;
        this.bootstrapHost = bootstrapHost;
        this.url = url;
        this.bootstrapIps = bootstrapIps;
        this.description = description;
    }

    public static DohProvider fromId(String id) {
        if (id != null) {
            for (DohProvider p : values()) {
                if (p.id.equals(id)) {
                    return p;
                }
            }
        }
        return ALI;
    }

    public static String[] displayNames() {
        DohProvider[] values = values();
        String[] names = new String[values.length];
        for (int i = 0; i < values.length; i++) {
            names[i] = values[i].displayName + " · " + values[i].description;
        }
        return names;
    }

    public static int indexOf(String id) {
        DohProvider[] values = values();
        for (int i = 0; i < values.length; i++) {
            if (values[i].id.equals(id)) {
                return i;
            }
        }
        return 0;
    }
}