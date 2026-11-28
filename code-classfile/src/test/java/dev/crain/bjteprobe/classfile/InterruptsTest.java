package dev.crain.bjteprobe.classfile;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A statement is cancelled by interrupting its thread, and an interruptible channel (the {@code jrt:/} file system's)
 * closes on an interrupt. A read that sees one still returns the bytes, and leaves the interrupt set for the engine's
 * next check site, so the class doesn't read as missing.
 */
class InterruptsTest {
    @TempDir
    Path dir;

    @Test
    void aJdkClassReadsWhileInterrupted() throws IOException {
        Path string = FileSystems.getFileSystem(URI.create("jrt:/")).getPath("/modules/java.base/java/lang/String.class");
        byte[] expected = Files.readAllBytes(string);
        Thread.currentThread().interrupt();
        try {
            assertThat(Interrupts.readAllBytes(string)).isEqualTo(expected);
            assertThat(Thread.currentThread().isInterrupted()).as("the interrupt is kept for the next check site").isTrue();
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void aFileReadsWhileInterrupted() throws IOException {
        Path file = Files.writeString(dir.resolve("a.txt"), "hello");
        Thread.currentThread().interrupt();
        try {
            assertThat(Interrupts.readAllBytes(file)).isEqualTo("hello".getBytes());
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void theJdksClassesAreThereWhileInterrupted() {
        JdkClasses jdk = new JdkClasses();
        Thread.currentThread().interrupt();
        try {
            assertThat(jdk.read("java/util/ArrayList")).isPresent();
        } finally {
            Thread.interrupted();
        }
    }
}
