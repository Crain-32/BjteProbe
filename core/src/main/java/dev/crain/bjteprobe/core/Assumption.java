package dev.crain.bjteprobe.core;

/**
 * Something a result takes to be true about the world outside the scanned files: which flags are set, that
 * nothing overrides the configuration files at runtime, which version a component has. A query states its
 * assumptions ({@code assuming flags("prod"), config closed}); a fact lists the ones its truth relies on, so a
 * reader can see what the answer would need for it to hold.
 */
public interface Assumption extends Comparable<Assumption> {
    /**
     * As a query writes it: {@code flags("prod")}, {@code config closed}. Two assumptions that render alike are equal.
     */
    String render();

    @Override
    default int compareTo(Assumption other) {
        return render().compareTo(other.render());
    }
}
