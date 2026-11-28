package dev.crain.bjteprobe.core;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * An identifier that is the same for the same thing on every scan: {@code kind:} followed by 16 hex digits of the
 * SHA-256 of the kind and key parts. Use it for anything a consumer stores or links across scans.
 */
public record StableId(String value) implements Comparable<StableId> {
    /** A fact's id: the same thing in the same scan always gets it; another scan's never does. */
    public static StableId of(Scan scan, String kind, String... key) {
        String[] scoped = new String[key.length + 1];
        scoped[0] = scan.name();
        System.arraycopy(key, 0, scoped, 1, key.length);
        return of(kind, scoped);
    }

    public static StableId of(String kind, String... key) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(kind.getBytes(StandardCharsets.UTF_8));
            for (String part : key) {
                digest.update((byte) 0);
                digest.update(part.getBytes(StandardCharsets.UTF_8));
            }
            return new StableId(kind + ":" + HexFormat.of().formatHex(digest.digest(), 0, 8));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is always present", impossible);
        }
    }

    @Override
    public int compareTo(StableId other) {
        return value.compareTo(other.value);
    }

    @Override
    public String toString() {
        return value;
    }
}
