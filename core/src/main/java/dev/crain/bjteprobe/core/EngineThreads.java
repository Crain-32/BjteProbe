package dev.crain.bjteprobe.core;

/**
 * Threads that evaluate statements, made by the front ends and the engine, with a Java stack of a known size rather
 * than the JVM's default ({@code -Xss}, 1 MiB on most platforms): deep enough that the engine's nesting bounds, such as
 * the 256 summaries a flow computes one inside another, fire long before it runs out. A caller's own thread needs no
 * such stack: where it runs out first, the search starts again with a bound it holds, and a statement that still runs
 * out is partial.
 */
public final class EngineThreads {
    /**
     * The stack each gets: 32 MiB, sixteen times the 2 MiB that 256 nested summaries under the largest domain were
     * measured to need. It is address space reserved, not memory used, until a statement goes that deep.
     */
    public static final long STACK_BYTES = 32L << 20;

    private EngineThreads() {
    }

    /** A new thread, not started, running {@code work}, named {@code name}, with a stack of {@link #STACK_BYTES}. */
    public static Thread thread(String name, Runnable work) {
        return new Thread(null, work, name, STACK_BYTES);
    }

    /** As {@link #thread}, a daemon. */
    public static Thread daemon(String name, Runnable work) {
        Thread thread = thread(name, work);
        thread.setDaemon(true);
        return thread;
    }
}
