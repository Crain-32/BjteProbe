package dev.crain.bjteprobe.query.eval;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.core.Completeness;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.schema.Rows;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;

/**
 * A statement's problems, and a relation's, are distinct on their location and message, at their worst severity, and
 * sorted. This test checks the three places that keep them, {@link Result.Table}, {@link Result.Truth} and {@link Rows},
 * against a brute-force reference.
 */
class DistinctSortedTest {
    /**
     * The naive alternative, which differs where two diagnostics share a line at different severities: sort every copy,
     * then drop adjacent repeats.
     */
    private static List<Diagnostic> sortedDistinct(List<Diagnostic> diagnostics) {
        return diagnostics.stream().sorted().distinct().toList();
    }

    /**
     * The reference, by brute force: for each diagnostic met, in order, skip it if one met earlier shares its location
     * and message; else keep the worst of all that do (highest severity, then the first code in order, then the first
     * met), in the place the location and message were first met. Then sort, stably.
     */
    private static List<Diagnostic> expected(List<Diagnostic> diagnostics) {
        List<Diagnostic> out = new ArrayList<>();
        for (int i = 0; i < diagnostics.size(); i++) {
            Diagnostic d = diagnostics.get(i);
            boolean seen = false;
            for (int j = 0; j < i; j++) {
                seen |= sameLine(diagnostics.get(j), d);
            }
            if (seen) {
                continue;
            }
            Diagnostic worst = d;
            for (Diagnostic other : diagnostics) {
                if (sameLine(other, d) && (other.severity().ordinal() > worst.severity().ordinal()
                        || other.severity() == worst.severity() && other.code().compareTo(worst.code()) < 0)) {
                    worst = other;
                }
            }
            out.add(worst);
        }
        out.sort(null);
        return out;
    }

    private static boolean sameLine(Diagnostic a, Diagnostic b) {
        return a.at().equals(b.at()) && a.message().equals(b.message());
    }

    private static List<Diagnostic> table(List<Diagnostic> diagnostics) {
        return new Result.Table("q", List.of("x"), List.of(), List.of(), Completeness.COMPLETE, diagnostics, Map.of()).diagnostics();
    }

    private static List<Diagnostic> truth(List<Diagnostic> diagnostics) {
        return new Result.Truth("q", Fact.of(Tri.TRUE), Completeness.COMPLETE, diagnostics, Map.of()).diagnostics();
    }

    private static List<Diagnostic> rows(List<Diagnostic> diagnostics) {
        return new Rows<Object>(List.of(), Completeness.COMPLETE, diagnostics, List.of()).diagnostics();
    }

    private static List<String> rendered(List<Diagnostic> diagnostics) {
        return diagnostics.stream().map(Diagnostic::render).toList();
    }

    /** Every way in gives the reference's list; the renderings pin the severity and code of each line. */
    private static List<Diagnostic> checked(List<Diagnostic> diagnostics) {
        List<Diagnostic> expected = expected(diagnostics);
        for (List<Diagnostic> actual : List.of(Rows.distinctSorted(diagnostics), table(diagnostics), truth(diagnostics), rows(diagnostics))) {
            assertThat(actual).containsExactlyElementsOf(expected);
            assertThat(rendered(actual)).containsExactlyElementsOf(rendered(expected));
        }
        return expected;
    }

    private static final Location HANDED = Location.code("app.SecurityConfig", "filterChain(L;)L;", 41, 12);
    private static final Location OTHER = Location.code("app.WebConfig", "customizer()L;", 0, -1);
    private static final Location RESOURCE = Location.resource("classes:main", "a.properties", 3);
    private static final Location LOOKALIKE = Location.code("classes:main!/a.properties:3", "", 0, -1);
    private static final Location DASH = Location.type("-");
    private static final String TO_SERVER = "handed to HttpSecurity#oauth2ResourceServer";

    private static final Diagnostic W = Diagnostic.warning("TRACE_HANDED", TO_SERVER, HANDED);
    private static final Diagnostic E = Diagnostic.error("TRACE_HANDED", TO_SERVER, HANDED);
    private static final Diagnostic I = Diagnostic.info("TRACE_HANDED", TO_SERVER, HANDED);

    private static final List<Diagnostic> POOL = List.of(
            W,
            Diagnostic.warning("TRACE_HANDED", TO_SERVER, OTHER),
            Diagnostic.warning("TRACE_HANDED", "handed to OAuth2ResourceServerConfigurer#jwt", HANDED),
            I,
            E,
            Diagnostic.warning("TRACE_READ_PAST", "read past", HANDED),
            Diagnostic.warning("TRACE_READ_PAST", TO_SERVER, HANDED),
            Diagnostic.warning("A_FIRST", TO_SERVER, HANDED),
            Diagnostic.warning("UNKNOWN_PROPERTY", "a.b", RESOURCE),
            Diagnostic.warning("UNKNOWN_PROPERTY", "a.b", LOOKALIKE),
            Diagnostic.info("UNKNOWN_PROPERTY", "a.b", LOOKALIKE),
            Diagnostic.info("NO_BOOT", "no Spring Boot jar", Location.NOWHERE),
            Diagnostic.info("NO_BOOT", "no Spring Boot jar", DASH),
            Diagnostic.warning("NO_BOOT", "no Spring Boot jar", Location.NOWHERE));

    @Test
    void warningErrorWarningIsOneErrorLine() {
        List<Diagnostic> collected = List.of(W, E, W);
        // Sorting every copy and dropping adjacent repeats would keep three lines.
        assertThat(rendered(sortedDistinct(collected))).containsExactly(
                "WARNING TRACE_HANDED: " + TO_SERVER + " @ app.SecurityConfig#filterChain(L;)L;:41@12",
                "ERROR TRACE_HANDED: " + TO_SERVER + " @ app.SecurityConfig#filterChain(L;)L;:41@12",
                "WARNING TRACE_HANDED: " + TO_SERVER + " @ app.SecurityConfig#filterChain(L;)L;:41@12");
        assertThat(checked(collected)).containsExactly(E);
        assertThat(rendered(table(collected))).containsExactly(
                "ERROR TRACE_HANDED: " + TO_SERVER + " @ app.SecurityConfig#filterChain(L;)L;:41@12");
    }

    @Test
    void theWorstSeverityShowsWhateverTheOrderMet() {
        for (List<Diagnostic> collected : List.of(List.of(I, W), List.of(W, I), List.of(I, E, W), List.of(W, I, E), List.of(E, I))) {
            Diagnostic worst = collected.contains(E) ? E : W;
            assertThat(checked(collected)).containsExactly(worst);
        }
    }

    @Test
    void differentCodesAtOneLocationWithOneMessageAreOneLine() {
        Diagnostic readPast = POOL.get(6);   // WARNING TRACE_READ_PAST, same location and message as W
        Diagnostic first = POOL.get(7);      // WARNING A_FIRST, the same again
        // The worst severity's code shows.
        assertThat(checked(List.of(readPast, E, first))).containsExactly(E);
        assertThat(checked(List.of(I, readPast))).containsExactly(readPast);
        // On a severity tie, the code first in order shows, whatever the order met.
        assertThat(checked(List.of(W, readPast))).containsExactly(W);
        assertThat(checked(List.of(readPast, W))).containsExactly(W);
        assertThat(checked(List.of(readPast, W, first))).containsExactly(first);
    }

    @Test
    void readsOfTraceRepeatedKeepOneOfEachInOrder() {
        // A statement that reads `trace` per chain and endpoint: each read appends the same warnings again.
        List<Diagnostic> once = List.of(POOL.get(2), POOL.get(0), POOL.get(1), POOL.get(5));
        List<Diagnostic> collected = new ArrayList<>();
        for (int read = 0; read < 500; read++) {
            collected.addAll(once);
        }
        assertThat(checked(collected)).containsExactly(POOL.get(0), POOL.get(2), POOL.get(1), POOL.get(5));
        assertThat(sortedDistinct(collected)).containsExactlyElementsOf(checked(collected));   // no tie: the naive list too
    }

    @Test
    void theOrderIsCodeThenLocationThenMessage() {
        List<Diagnostic> collected = List.of(POOL.get(13), POOL.get(5), POOL.get(1), POOL.get(8), POOL.get(2), E, POOL.get(11));
        assertThat(checked(collected)).containsExactly(
                POOL.get(13),   // NO_BOOT, a WARNING over the INFO at the same place
                E, POOL.get(2), // TRACE_HANDED @ app.SecurityConfig..., two messages
                POOL.get(1),    // TRACE_HANDED @ app.WebConfig...
                POOL.get(5),    // TRACE_READ_PAST
                POOL.get(8));   // UNKNOWN_PROPERTY
    }

    @Test
    void locationsThatOnlyRenderAlikeStayTwoLinesInTheOrderMet() {
        // A resource and a class named like its rendering: two places, so two lines, tied in the sort.
        Diagnostic resource = POOL.get(8);
        Diagnostic lookalike = POOL.get(9);
        assertThat(checked(List.of(lookalike, resource, POOL.get(10), lookalike))).containsExactly(lookalike, resource);
        assertThat(checked(List.of(resource, POOL.get(10), lookalike))).containsExactly(resource, lookalike);
        // Nowhere and a type named `-`: the same, and the WARNING wins at Nowhere.
        assertThat(checked(List.of(POOL.get(12), POOL.get(11), POOL.get(13)))).containsExactly(POOL.get(12), POOL.get(13));
    }

    @Test
    void emptyAndSingle() {
        assertThat(checked(List.of())).isEmpty();
        assertThat(checked(List.of(I))).containsExactly(I);
        assertThat(checked(Collections.nCopies(7, I))).containsExactly(I);
    }

    /** The pool's diagnostics no two of which share a location and message, nor render alike. */
    private static final List<Diagnostic> UNSHARED = List.of(POOL.get(0), POOL.get(1), POOL.get(2), POOL.get(5), POOL.get(8), POOL.get(11));

    @Test
    void randomListsWithSharedLines() {
        random(POOL, 18, false);
    }

    @Test
    void randomListsWithoutSharedLinesAreJustSortedAndDistinct() {
        random(UNSHARED, 19, true);
    }

    private static void random(List<Diagnostic> pool, long seed, boolean unshared) {
        Random random = new Random(seed);
        for (int list = 0; list < 2_000; list++) {
            int size = random.nextInt(60);
            List<Diagnostic> collected = new ArrayList<>(size);
            for (int i = 0; i < size; i++) {
                // Fresh copies as often as shared instances: equal, not identical, as each read of `trace` makes them.
                Diagnostic picked = pool.get(random.nextInt(pool.size()));
                collected.add(random.nextBoolean() ? picked : new Diagnostic(picked.code(), picked.severity(), picked.message(), picked.at()));
            }
            List<Diagnostic> expected = checked(collected);
            if (unshared) {
                // Where no two share a line, which is every scan the goldens hold, the naive list is the same.
                assertThat(expected).containsExactlyElementsOf(sortedDistinct(collected));
            }
        }
    }
}
