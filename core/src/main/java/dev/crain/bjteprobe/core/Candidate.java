package dev.crain.bjteprobe.core;

/**
 * One concrete spelling of a {@link Symbol}, and the versions of {@code component} it is expected in:
 * {@code jakarta.servlet.Filter} for servlet-api {@code [5.0,)}. The range is used to predict a spelling when the
 * classpath can't tell, to infer versions from what code references, and to check the tables against real jars.
 *
 * <p>A symbol may list one name more than once for a component, each time with another range, for a spelling that was
 * dropped and brought back (Framework honours {@code javax.inject.Named} before 6.0 and again from 6.1): the name is
 * expected in the union of those ranges.
 */
public record Candidate(String name, Component component, VersionRange expected) {
    public String render() {
        return name + " (" + component + " " + expected + ")";
    }
}
