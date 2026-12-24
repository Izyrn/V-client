package com.vyran.mod;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;

import java.net.InetAddress;
import java.net.URI;
import java.net.URLEncoder;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.spi.InetAddressResolver;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;

/**
 * DNS-over-HTTPS for the game process. Wraps the JVM's built-in resolver so every hostname lookup
 * (including Netty's server connections) falls back to secure DNS when the network's filter blocks it.
 */
final class DohDns {
    private record Cached(InetAddress address, long expiresAt) {}

    private static final Map<String, Cached> CACHE = new ConcurrentHashMap<>();
    private static final AtomicLong backoffUntil = new AtomicLong();
    private static final long BACKOFF_MS = 30_000;

    private static final String[] DOH = {
            "https://cloudflare-dns.com/dns-query",
            "https://dns.google/resolve",
            "https://dns.quad9.net:5053/dns-query"};
    private static final Set<String> DOH_HOSTS = Set.of(
            "cloudflare-dns.com", "dns.google", "dns.quad9.net");
    private static volatile int preferred;
    private static volatile HttpClient http;

    private DohDns() {}

    static boolean isDohHost(String h) {
        return h != null && DOH_HOSTS.contains(h.toLowerCase(Locale.ROOT));
    }

    static boolean isBlockPage(InetAddress a) {
        byte[] b = a.getAddress();
        return b.length == 4 && (b[0] & 0xFF) == 146 && (b[1] & 0xFF) == 112;
    }

    static List<InetAddress> bootstrap(String host) {
        int[][] ips = switch (host.toLowerCase(Locale.ROOT)) {
            case "cloudflare-dns.com" -> new int[][]{{1, 1, 1, 1}, {1, 0, 0, 1}};
            case "dns.google"         -> new int[][]{{8, 8, 8, 8}, {8, 8, 4, 4}};
            case "dns.quad9.net"      -> new int[][]{{9, 9, 9, 9}, {149, 112, 112, 112}};
            default -> new int[0][];
        };
        List<InetAddress> out = new ArrayList<>();
        for (int[] ip : ips) {
            try {
                out.add(InetAddress.getByAddress(host,
                        new byte[]{(byte) ip[0], (byte) ip[1], (byte) ip[2], (byte) ip[3]}));
            } catch (UnknownHostException ignored) {}
        }
        return out;
    }

    static InetAddress lookup(String host) {
        if (host == null || host.isBlank() || isDohHost(host) || host.matches("[0-9.]+")
                || host.contains(":") || "localhost".equals(host) || host.endsWith(".local"))
            return null;
        if (System.currentTimeMillis() < backoffUntil.get()) return null;
        Cached c = CACHE.get(host);
        if (c != null && c.expiresAt() > System.currentTimeMillis()) return c.address();

        if (http == null) {
            synchronized (DohDns.class) {
                if (http == null) http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
            }
        }
        String enc = URLEncoder.encode(host, StandardCharsets.UTF_8);
        for (int i = 0; i < DOH.length; i++) {
            int idx = (preferred + i) % DOH.length;
            try {
                HttpRequest req = HttpRequest.newBuilder(URI.create(DOH[idx] + "?type=A&name=" + enc))
                        .timeout(Duration.ofSeconds(3)).header("Accept", "application/dns-json").GET().build();
                HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
                if (resp.statusCode() != 200) continue;
                preferred = idx;
                var answers = JsonParser.parseString(resp.body())
                        .getAsJsonObject().getAsJsonArray("Answer");
                if (answers == null) return null;
                for (JsonElement ans : answers) {
                    if (ans.getAsJsonObject().get("type").getAsInt() != 1) continue;
                    String ip = ans.getAsJsonObject().get("data").getAsString();
                    InetAddress addr = InetAddress.getByAddress(host, InetAddress.getByName(ip).getAddress());
                    long ttl = Math.max(30, Math.min(ans.getAsJsonObject().get("TTL").getAsLong(), 600));
                    CACHE.put(host, new Cached(addr, System.currentTimeMillis() + ttl * 1000));
                    return addr;
                }
                return null;
            } catch (Exception e) { /* next server */ }
        }
        backoffUntil.set(System.currentTimeMillis() + BACKOFF_MS);
        return null;
    }

    /**
     * Replaces the JVM's cached InetAddress resolver with a wrapper that falls back to DoH
     * when system DNS fails or returns a DNS-filter block page (Cisco Umbrella / OpenDNS).
     */
    @SuppressWarnings("removal")
    static void install() {
        try {
            // Force the JVM to initialize its resolver so we can read it.
            try { InetAddress.getByName("localhost"); } catch (Exception ignored) {}

            java.lang.reflect.Field uf = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
            uf.setAccessible(true);
            sun.misc.Unsafe unsafe = (sun.misc.Unsafe) uf.get(null);

            Class<?> riface = Class.forName("java.net.spi.InetAddressResolver");
            java.lang.reflect.Field rf = null;
            for (java.lang.reflect.Field f : InetAddress.class.getDeclaredFields())
                if (java.lang.reflect.Modifier.isStatic(f.getModifiers()) && riface.isAssignableFrom(f.getType()))
                    { rf = f; break; }
            if (rf == null) return;

            long off = unsafe.staticFieldOffset(rf);
            InetAddressResolver orig = (InetAddressResolver) unsafe.getObject(InetAddress.class, off);
            if (orig == null) return;

            InetAddressResolver wrapper = new InetAddressResolver() {
                @Override
                public Stream<InetAddress> lookupByName(String host, LookupPolicy policy) throws UnknownHostException {
                    if (isDohHost(host)) return bootstrap(host).stream();
                    UnknownHostException fail;
                    try {
                        List<InetAddress> res = orig.lookupByName(host, policy).toList();
                        if (res.stream().noneMatch(DohDns::isBlockPage)) return res.stream();
                        fail = new UnknownHostException(host + " blocked by DNS filter");
                    } catch (UnknownHostException e) { fail = e; }
                    InetAddress addr = lookup(host);
                    if (addr != null) return Stream.of(addr);
                    throw fail;
                }

                @Override
                public String lookupByAddress(byte[] addr) throws UnknownHostException {
                    return orig.lookupByAddress(addr);
                }
            };
            unsafe.putObjectVolatile(InetAddress.class, off, wrapper);
        } catch (Exception ignored) {}
    }
}
