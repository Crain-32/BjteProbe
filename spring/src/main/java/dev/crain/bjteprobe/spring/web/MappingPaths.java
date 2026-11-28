package dev.crain.bjteprobe.spring.web;

import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.dataflow.Val;
import dev.crain.bjteprobe.query.schema.FunctionContext;
import dev.crain.bjteprobe.spring.environment.ConfigView;
import dev.crain.bjteprobe.spring.web.PathDialect.Kind;
import dev.crain.bjteprobe.spring.web.RequestPattern.Hole;
import dev.crain.bjteprobe.spring.web.RequestPattern.Part;
import dev.crain.bjteprobe.spring.web.RequestPattern.Text;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * A handler mapping's paths as Spring builds them: a condition's patterns ({@code PatternsRequestCondition} for
 * {@code AntPathMatcher}, {@code PathPatternsRequestCondition} for {@code PathPatternParser}), combined class with method
 * as {@code AntPathMatcher.combine} and {@code PathPattern.combine} do, by version ({@link Rules}), and their text as
 * {@link RequestPattern} parts, a placeholder ({@code ${api.base}}) being a hole that {@code resolvePlaceholders}
 * fills at query time.
 */
final class MappingPaths {
    /** What a hole standing for a placeholder starts with: its text as written, {@code ${api.base}}. */
    static final String PLACEHOLDER = "${";

    /**
     * How this Framework combines mappings, which changed in patch releases (spring-framework's history, checked with
     * {@code git log -S} and the tags that contain each change).
     *
     * @param rootWhenBothEmpty    a class mapping with no path combined with a method mapping with none maps {@code ""}
     *                             and {@code "/"}: 6.0.5 (312db36849, MVC and WebFlux); before, {@code ""} alone
     * @param rootWhenEmpty        a mapping with no path after combining, a class mapping or not, maps {@code ""} and
     *                             {@code "/"}: 6.0.10 (bbab4faf7a), MVC and WebFlux (javap of both
     *                             {@code getMappingForMethod}: in 6.0.10, 6.2.8, 7.0.0; not in 6.0.9)
     * @param pathPatternCatchAll  {@code PathPattern.combine} drops a first pattern's trailing {@code /**} before
     *                             appending the second: 6.2.8 (4a46d957f3); before, it appended after it
     */
    record Rules(boolean rootWhenBothEmpty, boolean rootWhenEmpty, boolean pathPatternCatchAll) {
    }

    /**
     * A condition's patterns: none written (Spring's empty path mapping, which matches {@code ""}), or the patterns,
     * each with a leading slash ({@code initFullPathPattern}).
     */
    record Patterns(List<String> values, boolean empty) {
        static final Patterns EMPTY = new Patterns(List.of(""), true);
        static final Patterns ROOT = new Patterns(List.of("", "/"), false);

        /** As written on a mapping: no pattern with text is the empty mapping. */
        static Patterns of(List<String> written) {
            if (written.stream().noneMatch(pattern -> !pattern.isBlank())) {
                return EMPTY;
            }
            Set<String> values = new LinkedHashSet<>();
            for (String pattern : written) {
                // Spring resolves placeholders first: one that starts the pattern gets its slash from its value, once
                // resolvePlaceholders knows it.
                values.add(!pattern.isEmpty() && !pattern.startsWith("/") && !pattern.startsWith(PLACEHOLDER) ? "/" + pattern : pattern);
            }
            return new Patterns(List.copyOf(values), false);
        }
    }

    private MappingPaths() {
    }

    /**
     * {@code type.combine(method)} for the patterns: every pair combined, or the one that has patterns, or (both empty)
     * the empty mapping, which is {@code ""} and {@code "/"} where the rules say so.
     */
    static Patterns combine(Patterns type, Patterns method, PathDialect dialect, Rules rules) {
        if (type.empty() && method.empty()) {
            return rules.rootWhenBothEmpty() ? Patterns.ROOT : Patterns.EMPTY;
        }
        if (method.empty()) {
            return type;
        }
        if (type.empty()) {
            return method;
        }
        Set<String> combined = new LinkedHashSet<>();
        for (String first : type.values()) {
            for (String second : method.values()) {
                combined.add(combine(first, second, dialect, rules));
            }
        }
        return new Patterns(List.copyOf(combined), false);
    }

    /**
     * Two patterns as {@code AntPathMatcher.combine} (Ant) or {@code PathPattern.combine} (PathPattern) join them: the
     * second when the first, with no variable, matches it as a path ({@code /*} and {@code /hotel}); after a first
     * ending {@code /*}, the second instead of the star; a file extension merged; otherwise the two joined by one slash.
     * A pair Spring refuses (two different extensions) is joined, which Spring would fail on at startup.
     */
    static String combine(String first, String second, PathDialect dialect, Rules rules) {
        if (first.isEmpty() || second.isEmpty()) {
            return first.isEmpty() ? second : first;
        }
        boolean variables = first.indexOf('{') >= 0;
        if (!first.equals(second) && !variables && PathExpr.parse(first, dialect).member(second) == Tri.TRUE) {
            return second;
        }
        if (first.endsWith("/*")) {
            String prefix = first.substring(0, first.length() - 2);
            return concat(prefix.isEmpty() && dialect.kind() == Kind.PATH_PATTERN && rules.pathPatternCatchAll() ? "/" : prefix, second);
        }
        if (first.endsWith("/**") && dialect.kind() == Kind.PATH_PATTERN && rules.pathPatternCatchAll()) {
            return concat(first.substring(0, first.length() - 3), second);
        }
        int starDot = first.indexOf("*.");
        if (variables || starDot == -1 || first.endsWith("/**")) {
            return concat(first, second);
        }
        String firstExtension = first.substring(starDot + 1);
        int dot = second.indexOf('.');
        String file = dot == -1 ? second : second.substring(0, dot);
        String secondExtension = dot == -1 ? "" : second.substring(dot);
        boolean firstAny = firstExtension.equals(".*") || firstExtension.isEmpty();
        boolean secondAny = secondExtension.equals(".*") || secondExtension.isEmpty();
        if (!firstAny && !secondAny) {
            return concat(first, second);
        }
        return file + (firstAny ? secondExtension : firstExtension);
    }

    /** The two joined with one slash between them, as both matchers' {@code concat} does. */
    static String concat(String first, String second) {
        if (first.isEmpty()) {
            return second;
        }
        if (second.isEmpty()) {
            return first;
        }
        boolean ends = first.endsWith("/");
        boolean starts = second.startsWith("/");
        if (ends && starts) {
            return first + second.substring(1);
        }
        return ends || starts ? first + second : first + "/" + second;
    }

    /**
     * A pattern's text as parts: each placeholder ({@code ${a}}, nested ones and a default included, to its matching
     * brace) a hole whose {@code why} is the placeholder as written, the rest text.
     */
    static List<Part> parts(String text, Location where) {
        List<Part> parts = new ArrayList<>();
        StringBuilder plain = new StringBuilder();
        int i = 0;
        while (i < text.length()) {
            int start = text.indexOf(PLACEHOLDER, i);
            if (start < 0) {
                plain.append(text, i, text.length());
                break;
            }
            int end = closing(text, start + PLACEHOLDER.length());
            if (end < 0) {
                plain.append(text, i, text.length());
                break;
            }
            plain.append(text, i, start);
            if (!plain.isEmpty()) {
                parts.add(new Text(plain.toString()));
                plain.setLength(0);
            }
            parts.add(Hole.of(text.substring(start, end + 1), where));
            i = end + 1;
        }
        if (!plain.isEmpty()) {
            parts.add(new Text(plain.toString()));
        }
        return parts;
    }

    /** A dataflow value as parts: a constant's text (its placeholders holes), a concatenation's pieces, else one hole. */
    static List<Part> parts(Val value, Location where) {
        List<Part> parts = new ArrayList<>();
        switch (value) {
            case Val.Const constant when constant.value() instanceof String text -> parts.addAll(parts(text, where));
            case Val.Concat concat -> {
                for (Val.Concat.Part part : concat.parts()) {
                    switch (part) {
                        case Val.Concat.Text text -> parts.addAll(parts(text.text(), where));
                        case Val.Concat.Value inner -> parts.addAll(parts(inner.value(), where));
                    }
                }
            }
            default -> parts.add(new Hole(value.render(), where, Optional.of(value)));
        }
        return parts;
    }

    /**
     * {@code resolvePlaceholders(r)}: the pattern with each placeholder hole filled by what the config resolves it to
     * under the statement's assumptions ({@code ConfigView.resolve}, as {@code resolve(text)} does), as Spring's
     * {@code resolveEmbeddedValuesInPatterns} does before it parses a mapping, a leading slash added where the value
     * starts the path without one. A placeholder the config doesn't decide (a key only the runtime sets, or one a
     * profile document may change while the profiles aren't assumed) stays a hole, which matches any text, so the answer
     * stays sound; the evidence says why. The pattern's other holes stay.
     */
    static Fact<RequestPattern> resolvePlaceholders(RequestPattern pattern, FunctionContext context) {
        List<Hole> placeholders = pattern.holes().stream().filter(MappingPaths::placeholder).toList();
        if (placeholders.isEmpty()) {
            return Fact.of(pattern);
        }
        ConfigView config = ConfigView.of(context, context.assumptions());
        Map<String, Fact<String>> resolved = new LinkedHashMap<>();
        for (Hole hole : placeholders) {
            resolved.computeIfAbsent(hole.why(), text -> config.resolve(text, hole.where()));
        }
        Fact<RequestPattern> answer = Fact.of(pattern);
        for (Map.Entry<String, Fact<String>> entry : resolved.entrySet()) {
            Fact<String> value = entry.getValue();
            if (value.truth() == Tri.TRUE && value.value() != null) {
                answer = answer.and(value).because(new Evidence(entry.getKey() + " resolves to \"" + value.value() + "\"", Location.NOWHERE));
            } else {
                for (Evidence why : value.evidence()) {
                    answer = answer.because(why);
                }
                answer = answer.because(new Evidence(entry.getKey() + " stays a hole: the config doesn't decide it", Location.NOWHERE));
            }
        }
        RequestPattern filled = pattern.fillHoles((hole, first) -> {
            Fact<String> value = placeholder(hole) ? resolved.get(hole.why()) : null;
            if (value == null || value.truth() != Tri.TRUE || value.value() == null) {
                return List.of(hole);
            }
            String text = first && !value.value().startsWith("/") ? "/" + value.value() : value.value();
            return text.isEmpty() ? List.of() : List.of(new Text(text));
        });
        return answer.withValue(filled);
    }

    /** Whether a hole stands for a placeholder, which {@code resolvePlaceholders} may fill: its text, not a value. */
    static boolean placeholder(Hole hole) {
        return hole.value().isEmpty() && hole.why().startsWith(PLACEHOLDER) && hole.why().endsWith("}");
    }

    /** The text of parts as {@code patterns} shows it: a placeholder as written, any other hole as {@code <?>}. */
    static String text(List<? extends Part> parts) {
        StringBuilder out = new StringBuilder();
        for (Part part : parts) {
            switch (part) {
                case Text text -> out.append(text.text());
                case Hole hole -> out.append(placeholder(hole) ? hole.why() : "<?>");
            }
        }
        return out.toString();
    }

    /** Whether the parts are all text, placeholders included: what can be combined as text. */
    static boolean textual(List<? extends Part> parts) {
        return parts.stream().allMatch(part -> part instanceof Text || part instanceof Hole hole && placeholder(hole));
    }

    /** The index of the brace closing one opened before {@code from}, counting nested placeholders; -1 for none. */
    private static int closing(String text, int from) {
        int depth = 1;
        for (int i = from; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '{') {
                depth++;
            } else if (c == '}' && --depth == 0) {
                return i;
            }
        }
        return -1;
    }

    /**
     * The prefix a DispatcherServlet mapped at {@code path} puts before what it handles, as Boot's
     * {@code DispatcherServletPath.getPrefix} reads {@code spring.mvc.servlet.path}: up to any {@code *}, without a
     * trailing slash; {@code /} is none.
     */
    static String servletPrefix(String path) {
        String prefix = path.trim();
        int star = prefix.indexOf('*');
        if (star >= 0) {
            prefix = prefix.substring(0, star);
        }
        while (prefix.endsWith("/")) {
            prefix = prefix.substring(0, prefix.length() - 1);
        }
        return prefix;
    }
}
