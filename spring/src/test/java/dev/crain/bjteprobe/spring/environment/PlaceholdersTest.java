package dev.crain.bjteprobe.spring.environment;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.StableId;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.syntax.Problem;
import dev.crain.bjteprobe.query.syntax.Span;
import dev.crain.bjteprobe.spring.environment.Placeholders.Part;
import dev.crain.bjteprobe.spring.environment.Placeholders.Placeholder;
import dev.crain.bjteprobe.spring.environment.Placeholders.Template;
import dev.crain.bjteprobe.spring.environment.Placeholders.Text;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class PlaceholdersTest {
    private static final PlaceholderSyntax HELPER = PlaceholderSyntax.PROPERTY_PLACEHOLDER_HELPER;
    private static final PlaceholderSyntax PARSER = PlaceholderSyntax.PLACEHOLDER_PARSER;

    /** The parse, written back with each placeholder's span: {@code ${a:${b}@4..8}@0..9}. */
    private static String shape(Template template) {
        return template.parts().stream().map(PlaceholdersTest::shape).collect(Collectors.joining());
    }

    private static String shape(Part part) {
        return switch (part) {
            case Text text -> "\"" + text.text() + "\"";
            case Placeholder placeholder -> "${" + shape(placeholder.key()) + placeholder.fallback().map(fallback -> ":" + shape(fallback)).orElse("")
                    + "}@" + placeholder.span().start() + ".." + placeholder.span().end();
        };
    }

    private static String shape(String text, PlaceholderSyntax syntax) {
        return shape(Placeholders.parse("t", text, syntax).template());
    }

    private static Environment environment(String... keysAndValues) {
        return environment(PlaceholderSyntax.LATEST, keysAndValues);
    }

    private static Environment environment(PlaceholderSyntax syntax, String... keysAndValues) {
        Map<String, String> properties = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            properties.put(keysAndValues[i], keysAndValues[i + 1]);
        }
        SortedMap<String, PropertyEntry> entries = new TreeMap<>();
        properties.forEach((key, value) -> entries.put(PropertyKey.canonical(key), new PropertyEntry(key, value, Location.NOWHERE)));
        ConfigDocument document = new ConfigDocument(new StableId("test"), "application.properties", 0, Optional.empty(), List.of(), Optional.empty(), Optional.empty(), Tri.FALSE, entries);
        return Environment.of(List.of(document), List.of(), syntax);
    }

    @Test
    void keysAndDefaultsNestWithTheirSpans() {
        Placeholders.Parsed parsed = Placeholders.parse("t", "${a:${b:c}}");
        assertThat(parsed.problems()).isEmpty();
        Template b = new Template(List.of(new Text("b", new Span(6, 7))), new Span(6, 7));
        Template c = new Template(List.of(new Text("c", new Span(8, 9))), new Span(8, 9));
        Placeholder inner = new Placeholder(b, Optional.of(c), new Span(4, 10));
        Template a = new Template(List.of(new Text("a", new Span(2, 3))), new Span(2, 3));
        Placeholder outer = new Placeholder(a, Optional.of(new Template(List.of(inner), new Span(4, 10))), new Span(0, 11));
        assertThat(parsed.template()).isEqualTo(new Template(List.of(outer), new Span(0, 11)));
        assertThat(parsed.text(outer.fallback().orElseThrow())).isEqualTo("${b:c}");
    }

    @Test
    void theFirstColonOutsideNestedPlaceholdersEndsTheKey() {
        for (PlaceholderSyntax syntax : List.of(HELPER, PARSER)) {
            assertThat(shape("${${a:b}:c:d}", syntax)).isEqualTo("${${\"a\":\"b\"}@2..8:\"c:d\"}@0..13");
            assertThat(shape("${}", syntax)).isEqualTo("${}@0..3");
            assertThat(shape("${:x}", syntax)).isEqualTo("${:\"x\"}@0..5");
            // Bare braces don't hide the separator.
            assertThat(shape("${{a:b}}", syntax)).isEqualTo("${\"{a\":\"b}\"}@0..8");
        }
    }

    /** Every supported Framework counts a bare '{' towards the closing brace (simplePrefix, 5.3 to 7.0). */
    @Test
    void bareBracesCountTowardsTheClosingBrace() {
        for (PlaceholderSyntax syntax : List.of(HELPER, PARSER)) {
            assertThat(shape("a}b:c{d$e", syntax)).isEqualTo("\"a}b:c{d$e\"");
            assertThat(shape("${a:{b}}", syntax)).isEqualTo("${\"a\":\"{b}\"}@0..8");
            assertThat(shape("${a:{${b}}}x", syntax)).isEqualTo("${\"a\":\"{\"${\"b\"}@5..9\"}\"}@0..11\"x\"");
        }
        assertThat(environment("b", "2").resolve("${a:{b}}-${a:{${b}}}").value()).isEqualTo("{b}-{2}");
    }

    /** Framework 5.3 to 6.1: PropertyPlaceholderHelper stops at an unclosed '${' and keeps the rest as written. */
    @Test
    void beforeFramework62AnUnclosedPlaceholderKeepsTheRestOfTheText() {
        Placeholders.Parsed parsed = Placeholders.parse("t", "x ${a} ${b", HELPER);
        assertThat(shape(parsed.template())).isEqualTo("\"x \"${\"a\"}@2..6\" ${b\"");
        assertThat(parsed.problems()).extracting(problem -> problem.render(parsed.source())).containsExactly("""
                t:1:8: warning UNCLOSED_PLACEHOLDER: '${' has no closing '}', so the rest of the text is kept as written
                  x ${a} ${b
                         ^^""");

        // The outermost unclosed placeholder decides, even when the ones inside it are closed.
        Placeholders.Parsed outer = Placeholders.parse("t", "${a:${b} c", HELPER);
        assertThat(shape(outer.template())).isEqualTo("\"${a:${b} c\"");
        assertThat(outer.problems()).singleElement().satisfies(problem -> assertThat(problem.span()).isEqualTo(new Span(0, 2)));
        assertThat(environment(HELPER, "b", "1").resolve("${a ${b} ${b}").value()).isEqualTo("${a ${b} ${b}");
    }

    /** Framework 6.2 and later: PlaceholderParser keeps only the '${' as text and reads on. */
    @Test
    void fromFramework62AnUnclosedPlaceholderKeepsOnlyItsPrefix() {
        Placeholders.Parsed parsed = Placeholders.parse("t", "${a:${b} c", PARSER);
        assertThat(shape(parsed.template())).isEqualTo("\"${a:\"${\"b\"}@4..8\" c\"");
        assertThat(parsed.problems()).extracting(problem -> problem.render(parsed.source())).containsExactly("""
                t:1:1: warning UNCLOSED_PLACEHOLDER: '${' has no closing '}', so it is kept as written
                  ${a:${b} c
                  ^^""");
        assertThat(parsed.problems()).allMatch(problem -> !problem.isError());
        assertThat(environment(PARSER, "b", "1").resolve("${a ${b} ${b}").value()).isEqualTo("${a 1 1");
    }

    /** Framework 6.2 added the escape character: \${...} is text, and \: in a key is a colon. */
    @Test
    void fromFramework62ABackslashEscapesAPlaceholderOrASeparator() {
        assertThat(shape("a\\${b}c", PARSER)).isEqualTo("\"a${b}c\"");
        // An escaped placeholder's contents are still read, and a colon inside it separates.
        assertThat(shape("${a\\${b:c}}", PARSER)).isEqualTo("${\"a${b\":\"c}\"}@0..11");
        assertThat(shape("x\\${${b}}", PARSER)).isEqualTo("\"x${\"${\"b\"}@4..8\"}\"");
        assertThat(shape("${a\\:b:c\\:d}", PARSER)).isEqualTo("${\"a:b\":\"c\\:d\"}@0..12");
        // A backslash before an unclosed '${' stays.
        assertThat(shape("\\${a", PARSER)).isEqualTo("\"\\${a\"");

        Environment parser = environment(PARSER, "a:b", "colon", "b", "1");
        assertThat(parser.resolve("\\${b}=${b}").value()).isEqualTo("${b}=1");
        assertThat(parser.resolve("${a\\:b:none}").value()).isEqualTo("colon");

        // Before 6.2 a backslash is plain text.
        assertThat(shape("a\\${b}c", HELPER)).isEqualTo("\"a\\\"${\"b\"}@2..6\"c\"");
        assertThat(environment(HELPER, "b", "1").resolve("\\${b}").value()).isEqualTo("\\1");
    }

    @Test
    void resolvesNestedKeysDefaultsAndValues() {
        Environment environment = environment("a", "1", "b", "${a}", "name", "a");
        assertThat(environment.resolve("${a:${b:c}}").value()).isEqualTo("1");
        Environment.Resolution viaDefault = environment.resolve("${missing:${b}}");
        assertThat(viaDefault.value()).isEqualTo("1");
        assertThat(viaDefault.consulted()).containsExactly("missing", "b", "a");
        assertThat(viaDefault.defaulted()).containsExactly("missing");
        assertThat(environment.resolve("${missing:x:y}").value()).isEqualTo("x:y");
        assertThat(environment.resolve("${${name}}-${name}").value()).isEqualTo("1-a");
        Environment.Resolution unset = environment.resolve("<${nope}>");
        assertThat(unset.value()).isEqualTo("<${nope}>");
        assertThat(unset.unresolved()).containsExactly("nope");
        assertThat(unset.defaulted()).isEmpty();
    }

    /** Spring refuses a circular reference; so does resolution, which keeps the text as written and names the keys. */
    @Test
    void aCircularReferenceIsReportedAndLeftUnresolved() {
        Environment environment = environment("echo", "${echo}-${echo}", "ping", "${pong}", "pong", "x${ping}", "self", "${missing:${self}}");
        Environment.Resolution echo = environment.get("echo").orElseThrow();
        assertThat(echo.value()).isEqualTo("${echo}-${echo}");
        assertThat(echo.complete()).isFalse();
        assertThat(echo.cycles()).containsExactly("echo -> echo");
        assertThat(echo.problems()).containsExactly("""
                echo:1:1: error CIRCULAR_PLACEHOLDER: Circular placeholder reference echo -> echo, which Spring refuses
                  ${echo}-${echo}
                  ^^^^^^^""");

        Environment.Resolution ping = environment.resolve("<${ping}>");
        assertThat(ping.value()).isEqualTo("<${ping}>");
        assertThat(ping.cycles()).containsExactly("ping -> pong -> ping");
        assertThat(ping.unresolved()).containsExactly("ping");
        assertThat(environment.get("self").orElseThrow().cycles()).containsExactly("self -> self");

        // Reading a key twice is not a cycle.
        assertThat(environment("a", "${b}${b}", "b", "1").get("a").orElseThrow().value()).isEqualTo("11");
    }

    /** Each key resolves once per resolution, and a value that would grow past the limit stops: no exponential blow-up. */
    @Test
    void repetitionCannotGrowWithoutBound() {
        List<String> chain = new java.util.ArrayList<>();
        for (int i = 0; i < 30; i++) {
            chain.add("k" + i);
            chain.add("${k" + (i + 1) + "}${k" + (i + 1) + "}");
        }
        chain.add("k30");
        chain.add("x");
        Environment environment = environment(chain.toArray(String[]::new));
        Environment.Resolution small = org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(Duration.ofSeconds(5),
                () -> environment.get("k20").orElseThrow());
        assertThat(small.value()).hasSize(1 << 10).matches(value -> value.chars().allMatch(c -> c == 'x'));
        Environment.Resolution huge = org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(Duration.ofSeconds(5),
                () -> environment.get("k0").orElseThrow());
        assertThat(huge.value()).isEqualTo("${k1}${k1}");
        assertThat(huge.complete()).isFalse();
        assertThat(huge.problems()).singleElement().asString().contains("PLACEHOLDER_TOO_LONG");
    }

    @Test
    void longChainsAndDeepNestingStopWithAProblem() {
        List<String> chain = new java.util.ArrayList<>();
        for (int i = 0; i < 40; i++) {
            chain.add("c" + i);
            chain.add("${c" + (i + 1) + "}");
        }
        Environment.Resolution deep = environment(chain.toArray(String[]::new)).get("c0").orElseThrow();
        assertThat(deep.complete()).isFalse();
        assertThat(deep.problems()).singleElement().asString().contains("PLACEHOLDER_TOO_DEEP");

        String nested = "${".repeat(200) + "}".repeat(200);
        Placeholders.Parsed parsed = Placeholders.parse("t", nested);
        assertThat(parsed.problems()).extracting(Problem::code).containsExactly("PLACEHOLDER_TOO_DEEP");
    }

    @Test
    void malformedTextIsKeptAndReportedWhereItWasWritten() {
        Environment environment = environment("bad", "${unclosed", "a", "1");
        Environment.Resolution resolution = environment.resolve("x ${bad} ${a}");
        assertThat(resolution.value()).isEqualTo("x ${unclosed 1");
        assertThat(resolution.complete()).isTrue();
        assertThat(resolution.problems()).containsExactly("""
                bad:1:1: warning UNCLOSED_PLACEHOLDER: '${' has no closing '}', so it is kept as written
                  ${unclosed
                  ^^""");

        Environment.Resolution direct = environment.resolve("${a} ${a");
        assertThat(direct.value()).isEqualTo("1 ${a");
        assertThat(direct.problems()).singleElement().asString().startsWith("text:1:6: warning UNCLOSED_PLACEHOLDER");
        assertThat(environment.get("bad").orElseThrow().problems()).singleElement().asString().startsWith("bad:1:1:");
    }
}
