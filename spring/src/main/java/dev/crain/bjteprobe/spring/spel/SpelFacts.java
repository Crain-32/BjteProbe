package dev.crain.bjteprobe.spring.spel;

import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.schema.FactAccess;
import dev.crain.bjteprobe.query.schema.Fn1;
import dev.crain.bjteprobe.query.schema.Prim;
import dev.crain.bjteprobe.query.schema.RelationDef;
import dev.crain.bjteprobe.query.schema.UnionType;
import dev.crain.bjteprobe.query.syntax.Problem;
import dev.crain.bjteprobe.spring.environment.ConfigView;
import dev.crain.bjteprobe.spring.spel.SpelEvaluator.Fails;
import dev.crain.bjteprobe.spring.spel.SpelEvaluator.Known;
import dev.crain.bjteprobe.spring.spel.SpelEvaluator.Outcome;
import dev.crain.bjteprobe.spring.spel.SpelEvaluator.Unknown;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/**
 * SpEL as Spring evaluates it at startup, labelled through the property facts: {@code ${...}} placeholders are
 * resolved first by {@link ConfigView}, under the statement's assumptions, then the {@code #{...}} template is
 * read from the result and evaluated. So an evaluation follows the config-files rule: a value that reads a
 * property the files don't set is UNKNOWN unless {@code config closed} or a default written in the placeholder
 * decides it ({@code ${app.x:5}}), and one a profile could change waits for the profiles.
 *
 * <ul>
 *   <li>The text still holds a placeholder nothing resolves (or a circular one): UNKNOWN, since the runtime would
 *       supply the text Spring parses.</li>
 *   <li>Malformed SpEL: UNKNOWN, with the parse problem; Spring fails to start.</li>
 *   <li>An expression the evaluator can't decide ({@link SpelEvaluator}): UNKNOWN, with why.</li>
 *   <li>Otherwise the value, with the labels of the placeholders it read.</li>
 * </ul>
 *
 * <p>SpEL is parsed with the scanned Framework's rules ({@code spelSyntax}). When the version is unknown, each
 * possible rule set is tried, and a value they disagree on is UNKNOWN with each reading as evidence.
 */
public final class SpelFacts {
    /** How this Framework parses SpEL, where versions differ: one row per version context. */
    public static final RelationDef<SpelSyntax> SPEL_SYNTAX = RelationDef.of("spelSyntax", SpelSyntax.TYPE);

    /** What {@code evaluate} takes: text as {@code @Value} reads it, or SpEL an annotation attribute holds ({@code a.value}). */
    public static final UnionType TEXT_OR_SPEL = (UnionType) UnionType.of(Prim.STRING, Spel.TYPE);

    /**
     * {@code evaluate("#{${app.retries:1} * 2}")}: what {@code @Value} injects for the text, written as a string
     * (a list joined with commas, null as the empty string), or {@link Fact#undetermined() no value} when only the
     * running application could work it out. The evidence cites where the text was read: {@code evaluate(i.value)}
     * the {@code @Value}. Given an annotation's SpEL ({@code evaluate(a.value)}), it reads it as that annotation does
     * ({@link Spel.Reading}): {@code @PreAuthorize}'s as one expression, {@code @ConditionalOnExpression}'s wrapped in
     * {@code #{...}}, {@code @Value}'s as above; the evidence cites where the annotation is written.
     */
    public static final Fn1<Object, String> EVALUATE = Fn1.located("evaluate", Prim.STRING, "text", TEXT_OR_SPEL, (text, origin, context) -> {
        ConfigView view = ConfigView.of(context, context.assumptions());
        Evaluated evaluated = text instanceof Spel spel ? value(context, view, spel, origin) : value(context, view, (String) text, origin);
        Fact<Object> value = evaluated.value();
        return evaluated.determined() ? value.withValue(SpelEvaluator.string(value.value())) : value.undetermined();
    });

    private SpelFacts() {
    }

    /**
     * A value and the text Spring evaluated after resolving placeholders. {@code determined} is false when there is no
     * value to give, only why ({@link Fact#undetermined()}); a SpEL {@code null} is a determined value.
     */
    public record Evaluated(Fact<Object> value, String resolved, boolean determined) {
    }

    /**
     * {@code text} as {@code @Value} reads it: placeholders resolved, then the template parsed with the scanned
     * Framework's rules and evaluated. {@code at} is where the text is written, which the evidence cites.
     */
    public static Evaluated value(FactAccess facts, ConfigView view, String text, Location at) {
        Fact<String> resolved = view.resolve(text, at);
        if (!view.environment().resolve(text).complete()) {
            // The resolution says why (an unset key, a cycle) and is UNKNOWN already.
            return new Evaluated(resolved.undetermined(), resolved.value(), false);
        }
        return eachReading(facts, resolved, syntax -> template(resolved, syntax, at), at);
    }

    /**
     * SpEL an annotation attribute holds, read as its annotation says ({@link Spel.Reading}): a {@code @Value} template
     * as above, a {@code @ConditionalOnExpression} wrapped in {@code #{...}} first, and Security's expressions parsed
     * as written, with no placeholders.
     */
    public static Evaluated value(FactAccess facts, ConfigView view, Spel spel, Location at) {
        return switch (spel.reading()) {
            case TEMPLATE -> value(facts, view, spel.text(), at);
            case CONDITION -> value(facts, view, wrap(spel.text()), at);
            case EXPRESSION -> {
                Fact<String> text = Fact.of(spel.text());
                yield eachReading(facts, text, syntax -> expression(text, syntax, at), at);
            }
        };
    }

    /**
     * {@code @ConditionalOnExpression}'s text as Boot reads it: wrapped in {@code #{...}} unless it starts with
     * <code>#{</code>.
     */
    static String wrap(String expression) {
        return expression.startsWith("#{") ? expression : "#{" + expression + "}";
    }

    /**
     * The text read under each way the scanned Framework may parse SpEL ({@code read}): their value when they agree,
     * otherwise UNKNOWN with each reading as evidence.
     */
    private static Evaluated eachReading(FactAccess facts, Fact<String> resolved, Function<SpelSyntax, Evaluated> read, Location at) {
        List<SpelSyntax.Reading> readings = SpelSyntax.readings(facts);
        List<Evaluated> values = readings.stream().map(reading -> read.apply(reading.syntax())).toList();
        Evaluated first = values.getFirst();
        boolean agree = values.stream().allMatch(each -> each.determined() == first.determined()
                && Objects.equals(each.value().value(), first.value().value()) && each.value().truth() == first.value().truth()
                && each.value().evidence().equals(first.value().evidence()));
        if (agree) {
            return first;
        }
        List<String> each = new ArrayList<>();
        for (int i = 0; i < readings.size(); i++) {
            each.add(describe(values.get(i)) + " under " + readings.get(i).requires());
        }
        return new Evaluated(resolved.undetermined().because(new Evidence(resolved.value()
                + " reads differently with each version's SpEL rules: " + String.join("; ", each), at)), resolved.value(), false);
    }

    /** The resolved text, parsed under {@code syntax} as a template and evaluated. */
    private static Evaluated template(Fact<String> resolved, SpelSyntax syntax, Location at) {
        SpelTemplate.Parsed template = SpelTemplate.parse("SpEL", resolved.value(), syntax);
        if (template.malformed()) {
            String problem = template.problems().stream().filter(Problem::isError).findFirst().orElseThrow().message();
            return new Evaluated(resolved.undetermined().because(new Evidence(resolved.value() + " is malformed SpEL, so Spring fails to"
                    + " start: " + problem, at)), resolved.value(), false);
        }
        return outcome(resolved, SpelEvaluator.evaluate(template), at);
    }

    /** The text, parsed under {@code syntax} as one expression and evaluated. */
    private static Evaluated expression(Fact<String> text, SpelSyntax syntax, Location at) {
        SpelParser.Parsed parsed = SpelParser.parse("SpEL", text.value(), syntax);
        if (parsed.malformed()) {
            String problem = parsed.problems().stream().filter(Problem::isError).findFirst().orElseThrow().message();
            return new Evaluated(text.undetermined().because(new Evidence(text.value() + " is malformed SpEL, so Spring rejects it: " + problem, at)),
                    text.value(), false);
        }
        return outcome(text, SpelEvaluator.evaluate(parsed.root().orElseThrow()), at);
    }

    private static Evaluated outcome(Fact<String> resolved, Outcome outcome, Location at) {
        return switch (outcome) {
            case Known(Object known) -> new Evaluated(resolved.withValue(known), resolved.value(), true);
            case Unknown(String why, var ignored) -> new Evaluated(resolved.undetermined().because(new Evidence(why, at)), resolved.value(), false);
            case Fails(String why, var ignored) -> new Evaluated(resolved.undetermined()
                    .because(new Evidence("Spring fails to evaluate " + resolved.value() + ": " + why, at)), resolved.value(), false);
        };
    }

    /** What one reading gives, for evidence: its value, or why it has none. */
    private static String describe(Evaluated evaluated) {
        Fact<Object> value = evaluated.value();
        if (evaluated.determined()) {
            return "evaluates to " + SpelEvaluator.string(value.value()) + (value.truth() == Tri.TRUE ? "" : " (" + value.truth() + ")");
        }
        return value.evidence().getLast().fact();
    }

    /**
     * Whether {@code @ConditionalOnExpression(expression)} holds, as Boot's {@code OnExpressionCondition} decides:
     * the expression is wrapped in {@code #{...}} unless it starts with <code>#{</code>, placeholders are resolved, and
     * the result must be a Boolean, null counting as false (javap of 2.7.18, 3.5.16 and 4.2.0: the same in each).
     * As for every condition, the value is UNKNOWN when the configuration can't decide it.
     */
    public static Fact<Tri> condition(FactAccess facts, ConfigView view, String expression, String written, Location at) {
        Evaluated evaluated = value(facts, view, wrap(expression), at);
        Fact<Object> value = evaluated.value();
        if (value.truth() != Tri.TRUE) {
            return new Fact<>(Tri.UNKNOWN, Tri.TRUE, value.completeness(), value.evidence().stream().map(reason -> new Evidence(reason.fact(), at))
                    .toList(), value.assumptions());
        }
        String evaluates = written + " evaluates " + evaluated.resolved() + " to ";
        return switch (value.value()) {
            case null -> value.withValue(Tri.FALSE).because(new Evidence(evaluates + "null, which Boot reads as false", at));
            case Boolean bool -> value.withValue(Tri.of(bool)).because(new Evidence(evaluates + bool, at));
            default -> value.withValue(Tri.UNKNOWN).because(new Evidence(evaluates + SpelEvaluator.string(value.value())
                    + ", which is not a Boolean, so Boot fails to start", at));
        };
    }
}
