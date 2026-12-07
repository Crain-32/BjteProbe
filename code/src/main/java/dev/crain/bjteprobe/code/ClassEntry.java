package dev.crain.bjteprobe.code;

import dev.crain.bjteprobe.code.input.Origin;
import java.util.Optional;

/**
 * A class on the classpath, listed without reading it: its name, whose code it is, the source it is read from (the
 * first on the classpath that has it), and that source's artifact name when its {@code pom.properties} or its file
 * name gives one ({@code spring-web} for {@code spring-web-6.2.1.jar}).
 */
public record ClassEntry(TypeName name, Origin origin, String source, Optional<String> artifact) implements Comparable<ClassEntry> {
    @Override
    public int compareTo(ClassEntry other) {
        return name.compareTo(other.name);
    }
}
