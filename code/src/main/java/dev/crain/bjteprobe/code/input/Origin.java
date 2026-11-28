package dev.crain.bjteprobe.code.input;

/** Whose code a class is. {@code MISSING} is for types that are referenced but on no source. */
public enum Origin {
    APPLICATION, LIBRARY, JDK, MISSING
}
