package dev.crain.bjteprobe.spring.spel;

import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.EntityType;
import dev.crain.bjteprobe.query.schema.FactAccess;
import dev.crain.bjteprobe.query.schema.Prim;
import dev.crain.bjteprobe.query.syntax.Problem;
import dev.crain.bjteprobe.query.syntax.SourceText;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * SpEL that an annotation attribute holds, such as {@code @PreAuthorize("hasRole('ADMIN')")}: the text as written,
 * and how Spring reads it, which depends on the annotation. A query reads one as {@code a.value} once its where
 * clause narrows {@code a} to such an annotation. Its {@code text} is what is written; {@code problems} and
 * {@code malformed} are what Spring's parser says of it, under the scanned Framework's {@code spelSyntax} rules; and
 * {@code evaluate(a.value)} is its value, a function, since it depends on the configuration.
 *
 * <p>Parsing is static only where the text is what Spring parses. Spring resolves {@code ${...}} placeholders in
 * {@code @Value} and {@code @ConditionalOnExpression} first, so a text holding one parses as its resolution does:
 * its {@code problems} are undetermined (printed {@code UNKNOWN}), and {@code evaluate} reports a malformed result,
 * under the statement's assumptions.
 *
 * @param reading how Spring reads the text
 */
public record Spel(String text, Reading reading) {
    /** How an annotation's SpEL is read. */
    public enum Reading {
        /**
         * One expression, parsed as written, with no placeholders or template: Security's {@code @PreAuthorize} and
         * {@code @PostAuthorize}. Their attribute registries pass {@code value()} straight to
         * {@code ExpressionParser.parseExpression(String)} (javap of spring-security-core 5.7.11, 6.5.11 and 7.2.0).
         * Not modelled: an {@code AnnotationTemplateExpressionDefaults} bean (passed to the registries' annotation
         * scanners in 6.5.11 and 7.2.0) lets a composed annotation fill {@code {name}} templates in the expression.
         */
        EXPRESSION,
        /**
         * {@code @ConditionalOnExpression}: placeholders resolved, then read as a template, wrapped in {@code #{...}}
         * unless it starts with <code>#{</code> ({@link SpelFacts#condition}).
         */
        CONDITION,
        /** {@code @Value}: placeholders resolved, then read as a template. */
        TEMPLATE
    }

    public static final EntityType<Spel> TYPE = EntityType.of("Spel", Spel.class, spel -> Prim.STRING.render(spel.text()));
    /** The text as written: after {@code @AliasFor} merging, before placeholders. */
    public static final Attr<Spel, String> TEXT = TYPE.attr("text", Prim.STRING, Spel::text);
    /** {@code EXPRESSION}, {@code CONDITION} or {@code TEMPLATE}. */
    public static final Attr<Spel, String> READING = TYPE.attr("reading", Prim.STRING, spel -> spel.reading().name());
    /**
     * What Spring's parser reports, one problem after another: {@code error MALFORMED_SPEL at 15: ...}, an empty
     * string when it parses cleanly. Undetermined when placeholders decide the text Spring parses, or when the ways
     * the scanned Framework may parse it disagree (its version is unknown).
     */
    public static final Attr<Spel, String> PROBLEMS = TYPE.lookup("problems", Prim.STRING,
            (spel, facts) -> spel.problems(facts).map(problems -> String.join("; ", problems.rendered())).orElse(null));
    /** Whether Spring rejects the text: TRUE or FALSE when {@code problems} is determined, UNKNOWN otherwise. */
    public static final Attr<Spel, Tri> MALFORMED = TYPE.lookup("malformed", Prim.BOOL,
            (spel, facts) -> spel.problems(facts).map(problems -> Tri.of(problems.malformed())).orElse(Tri.UNKNOWN));

    /** Problems Spring's parser reports for a text, rendered with columns in the text as written. */
    public record Problems(List<Problem> problems, List<String> rendered) {
        public Problems {
            problems = List.copyOf(problems);
            rendered = List.copyOf(rendered);
        }

        public boolean malformed() {
            return problems.stream().anyMatch(Problem::isError);
        }
    }

    /**
     * What Spring's parser reports for the text, the same under every way the scanned Framework may parse it; empty
     * when placeholders decide the text Spring parses, or when those ways disagree.
     */
    public Optional<Problems> problems(FactAccess facts) {
        if (reading != Reading.EXPRESSION && text.contains("${")) {
            return Optional.empty();
        }
        Set<List<String>> distinct = new LinkedHashSet<>();
        Problems first = null;
        for (SpelSyntax.Reading way : SpelSyntax.readings(facts)) {
            Problems problems = parse(way.syntax());
            distinct.add(problems.rendered());
            first = first == null ? problems : first;
        }
        return distinct.size() == 1 ? Optional.of(first) : Optional.empty();
    }

    /** What Spring's parser reports for the text as written, under {@code syntax}. */
    public Problems parse(SpelSyntax syntax) {
        return switch (reading) {
            case EXPRESSION -> problems(SpelParser.parse("SpEL", text, syntax).problems(), 0);
            case CONDITION -> {
                boolean wrapped = !text.startsWith("#{");
                yield problems(SpelTemplate.parse("SpEL", wrapped ? "#{" + text + "}" : text, syntax).problems(), wrapped ? 2 : 0);
            }
            case TEMPLATE -> problems(SpelTemplate.parse("SpEL", text, syntax).problems(), 0);
        };
    }

    /** {@code error MALFORMED_SPEL at 15: message}, the column counted in the text as written ({@code shift} undoes a wrapping). */
    private Problems problems(List<Problem> problems, int shift) {
        SourceText source = new SourceText("SpEL", text);
        List<String> rendered = problems.stream().map(problem -> {
            String head = problem.severity().name().toLowerCase(Locale.ROOT) + " " + problem.code();
            if (problem.span().isNone()) {
                return head + ": " + problem.message();
            }
            int offset = Math.clamp(problem.span().start() - shift, 0, text.length());
            int line = source.line(offset);
            int column = source.column(offset);
            return head + " at " + (line > 1 ? line + ":" + column : String.valueOf(column)) + ": " + problem.message();
        }).toList();
        return new Problems(problems, rendered);
    }
}
