package dev.crain.bjteprobe.spring.autoconfig;

import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.ResourceRef;
import dev.crain.bjteprobe.core.Candidate;
import dev.crain.bjteprobe.spring.vocabulary.SpringBoot;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

/**
 * Reads the two registration files. Their paths and the Boot versions that read them come from the vocabulary
 * ({@link SpringBoot#AUTO_CONFIGURATION_REGISTRATION}), so that fact is written down once.
 */
final class RegistrationFiles {
    static final Candidate FACTORIES = candidate("META-INF/spring.factories#");
    static final Candidate IMPORTS = candidate("META-INF/spring/");

    private RegistrationFiles() {
    }

    record Entry(String className, ResourceRef resource) {
    }

    /** Class names under the EnableAutoConfiguration key of every spring.factories. */
    static List<Entry> factories(CodeIndex index) {
        String[] pathAndKey = FACTORIES.name().split("#");
        List<Entry> entries = new ArrayList<>();
        for (ResourceRef resource : index.resources(pathAndKey[0])) {
            Properties properties = new Properties();
            try {
                properties.load(new ByteArrayInputStream(index.read(resource).orElse(new byte[0])));
            } catch (IOException | IllegalArgumentException malformed) {
                continue;
            }
            String value = properties.getProperty(pathAndKey[1], "");
            for (String className : value.split(",")) {
                if (!className.isBlank()) {
                    entries.add(new Entry(className.strip(), resource));
                }
            }
        }
        return entries;
    }

    /** Class names in every AutoConfiguration.imports: one per line, {@code #} starts a comment. */
    static List<Entry> imports(CodeIndex index) {
        List<Entry> entries = new ArrayList<>();
        for (ResourceRef resource : index.resources(IMPORTS.name())) {
            String text = new String(index.read(resource).orElse(new byte[0]), StandardCharsets.UTF_8);
            for (String line : text.split("\\R")) {
                int comment = line.indexOf('#');
                String className = (comment < 0 ? line : line.substring(0, comment)).strip();
                if (!className.isEmpty()) {
                    entries.add(new Entry(className, resource));
                }
            }
        }
        return entries;
    }

    private static Candidate candidate(String prefix) {
        return SpringBoot.AUTO_CONFIGURATION_REGISTRATION.candidates().stream()
                .filter(candidate -> candidate.name().startsWith(prefix))
                .findFirst()
                .orElseThrow();
    }
}
