package dev.crain.bjteprobe.classfile;

import java.io.IOException;
import java.nio.channels.ClosedByInterruptException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Reading a file whatever the thread's interrupt says. A statement is cancelled by interrupting its thread, and
 * the engine's check sites answer that; but an interruptible channel (the {@code jrt:/} file system's, and on some
 * platforms the default one's) closes and throws when it sees the interrupt, and a read failing that way would make a
 * class or resource that is there look missing, and be remembered so. So a read that the interrupt stopped is read again
 * with the interrupt held back, and the interrupt is restored, for the next check site to answer.
 */
final class Interrupts {
    private Interrupts() {
    }

    static byte[] readAllBytes(Path file) throws IOException {
        try {
            return Files.readAllBytes(file);
        } catch (ClosedByInterruptException interrupted) {
            // The read cleared nothing: the interrupt is still set. Hold it back for the read, then restore it.
            Thread.interrupted();
            try {
                return Files.readAllBytes(file);
            } finally {
                Thread.currentThread().interrupt();
            }
        }
    }
}
