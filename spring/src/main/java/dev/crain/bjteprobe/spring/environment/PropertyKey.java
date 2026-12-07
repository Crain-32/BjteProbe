package dev.crain.bjteprobe.spring.environment;

import java.util.Locale;

/**
 * Spring Boot's relaxed property names. {@code fixture.retry.maxAttempts}, {@code fixture.retry.max-attempts} and
 * {@code fixture.retry.max_attempts} are one property: each dot-separated element compares case-insensitively with
 * dashes and underscores removed. Indices such as {@code [0]} stay as written.
 */
public final class PropertyKey {
    private PropertyKey() {
    }

    public static String canonical(String key) {
        StringBuilder out = new StringBuilder(key.length());
        boolean inIndex = false;
        for (char c : key.toCharArray()) {
            if (c == '[') {
                inIndex = true;
            } else if (c == ']') {
                inIndex = false;
            }
            if (inIndex || c == '.' || c == '[' || c == ']') {
                out.append(c);
            } else if (Character.isLetterOrDigit(c)) {
                out.append(Character.toLowerCase(c));
            }
        }
        return out.toString().toLowerCase(Locale.ROOT);
    }
}
