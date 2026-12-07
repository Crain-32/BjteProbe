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

    /**
     * Whether Spring looks {@code name} up relaxed: Boot's {@code ConfigurationPropertyName} accepts it, each
     * dot-separated element lower-case letters, digits and dashes (not leading), indices as written. Any other name
     * (camel case, underscores, upper case, spaces) is looked up only as written, in each property source.
     */
    public static boolean isCanonicalForm(String name) {
        if (name.isEmpty()) {
            return false;
        }
        int elementStart = 0;
        boolean inIndex = false;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (inIndex) {
                inIndex = c != ']';
                if (!inIndex) {
                    elementStart = i + 1;
                }
                continue;
            }
            if (c == '[') {
                inIndex = true;
            } else if (c == '.') {
                if (i == 0 || i == name.length() - 1 || name.charAt(i - 1) == '.') {
                    return false;
                }
                elementStart = i + 1;
            } else if (!(c >= 'a' && c <= 'z' || c >= '0' && c <= '9' || c == '-' && i != elementStart)) {
                return false;
            }
        }
        return !inIndex;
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
