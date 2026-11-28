package dev.crain.bjteprobe.testkit;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Golden files: expected output kept in {@code src/test/resources/golden} of the module under test.
 * {@code ./gradlew test -PupdateGolden} rewrites them from the actual output; review the diff before committing.
 */
public final class Golden {
    private Golden() {
    }

    /** Compares {@code actual} with the golden file at {@code relativePath}, e.g. {@code "platform/boot-2.7.txt"}. */
    public static void assertMatches(String relativePath, String actual) {
        String normalized = normalize(actual);
        Path file = directory().resolve(relativePath);
        if (Boolean.getBoolean("bjteprobe.updateGolden")) {
            write(file, normalized);
            return;
        }
        if (!Files.exists(file)) {
            throw new AssertionError("No golden file " + file + ". Run ./gradlew test -PupdateGolden to create it, then review it.");
        }
        String expected;
        try {
            expected = normalize(Files.readString(file));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        assertThat(normalized)
                .as("golden file %s (./gradlew test -PupdateGolden rewrites it)", relativePath)
                .isEqualTo(expected);
    }

    private static Path directory() {
        String dir = System.getProperty("bjteprobe.goldenDir");
        if (dir == null) {
            throw new IllegalStateException("-Dbjteprobe.goldenDir is not set; run tests through Gradle.");
        }
        return Path.of(dir);
    }

    private static String normalize(String text) {
        String unix = text.replace("\r\n", "\n");
        return unix.endsWith("\n") ? unix : unix + "\n";
    }

    private static void write(Path file, String text) {
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, text);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
