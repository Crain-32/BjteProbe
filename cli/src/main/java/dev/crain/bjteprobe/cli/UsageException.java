package dev.crain.bjteprobe.cli;

/** A usage or I/O mistake: a bad flag, a missing source, an unwritable output file. bprobe prints it and exits 2. */
public final class UsageException extends RuntimeException {
    /** A mistake, as {@code message} says it. */
    public UsageException(String message) {
        super(message, null, false, false);
    }

    /** A mistake, as {@code message} says it, caused by {@code cause}. */
    public UsageException(String message, Throwable cause) {
        super(message, cause, false, false);
    }
}
