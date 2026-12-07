package dev.crain.bjteprobe.core;

/**
 * Something on a scanned classpath whose version matters: {@code spring-framework}, {@code spring-boot},
 * {@code jackson3}. The ids of well-known components are defined next to the rules that detect them.
 */
public record Component(String id) implements Comparable<Component> {
    @Override
    public int compareTo(Component other) {
        return id.compareTo(other.id);
    }

    @Override
    public String toString() {
        return id;
    }
}
