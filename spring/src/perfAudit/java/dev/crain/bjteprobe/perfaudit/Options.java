package dev.crain.bjteprobe.perfaudit;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The entry points' {@code --name=value} options ({@code --name} alone is {@code true}). */
final class Options {
    private Options() {
    }

    static Map<String, String> parse(String[] args) {
        Map<String, String> options = new LinkedHashMap<>();
        for (String arg : args) {
            String[] parts = arg.replaceFirst("^--", "").split("=", 2);
            options.put(parts[0], parts.length > 1 ? parts[1] : "true");
        }
        return options;
    }

    /** A comma-separated option, or {@code fallback} (comma-separated too) when it isn't given. */
    static List<String> list(Map<String, String> options, String name, String fallback) {
        return Arrays.stream(options.getOrDefault(name, fallback).split(",")).map(String::strip).filter(s -> !s.isEmpty()).toList();
    }
}
