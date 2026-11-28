package dev.crain.bjteprobe.spring.environment;

import dev.crain.bjteprobe.core.Location;

/** One property as written in a configuration file: its key as written, its raw value, where it is. */
public record PropertyEntry(String key, String value, Location at) {
}
