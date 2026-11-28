package dev.crain.bjteprobe.spring.environment;

import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.EntityType;
import dev.crain.bjteprobe.query.schema.FactAccess;
import dev.crain.bjteprobe.query.schema.MultiAttr;
import dev.crain.bjteprobe.query.schema.Prim;
import dev.crain.bjteprobe.query.schema.Rows;
import dev.crain.bjteprobe.spring.beans.Injection;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * A key one of an injection's {@code @Value} placeholders reads: a row of {@code i.placeholders}, a navigation the
 * {@code spring.environment} domain gives {@code injection}'s rows. Every placeholder counts, nested ones and those in
 * defaults included: {@code #{${fixture.retry.max-attempts:1} * 2}} reads {@code fixture.retry.max-attempts}, and
 * {@code ${a:${b}}} reads {@code a} and {@code b}. The text is parsed with this Framework's placeholder rules
 * ({@code placeholderSyntax}).
 *
 * @param text the key as written
 * @param name its canonical name, to join with {@code property.name}; no value where the key holds a placeholder itself
 *             ({@code ${app.${env}.url}}), whose name only resolving it says
 */
public record PlaceholderKey(String text, PropertyName name) {
    public static final EntityType<PlaceholderKey> TYPE = EntityType.of("PlaceholderKey", PlaceholderKey.class, PlaceholderKey::text);
    public static final Attr<PlaceholderKey, String> TEXT = TYPE.attr("text", Prim.STRING, PlaceholderKey::text);
    public static final Attr<PlaceholderKey, PropertyName> NAME = TYPE.attr("name", PropertyName.TYPE, PlaceholderKey::name);

    /** {@code i.placeholders}: the keys an injection's {@code @Value} reads, in the order they are written; none without one. */
    public static final MultiAttr<Injection, PlaceholderKey> PLACEHOLDERS = Injection.TYPE.many("placeholders", TYPE, PlaceholderKey::of);

    private static Rows<PlaceholderKey> of(Injection injection, FactAccess facts) {
        if (injection.value().isEmpty()) {
            return MultiAttr.complete(List.of());
        }
        Placeholders.Parsed parsed = Placeholders.parse(injection.source().render(), injection.value().get(), syntax(facts));
        List<Fact<PlaceholderKey>> keys = new ArrayList<>();
        keys(parsed, parsed.template(), keys);
        return MultiAttr.complete(keys);
    }

    private static void keys(Placeholders.Parsed parsed, Placeholders.Template template, List<Fact<PlaceholderKey>> out) {
        for (Placeholders.Part part : template.parts()) {
            if (part instanceof Placeholders.Placeholder placeholder) {
                List<Placeholders.Part> key = placeholder.key().parts();
                PropertyName name = key.stream().allMatch(Placeholders.Text.class::isInstance)
                        ? PropertyName.of(key.stream().map(each -> ((Placeholders.Text) each).text()).reduce("", String::concat)) : null;
                out.add(Fact.of(new PlaceholderKey(parsed.text(placeholder.key()), name)));
                keys(parsed, placeholder.key(), out);
                placeholder.fallback().ifPresent(fallback -> keys(parsed, fallback, out));
            }
        }
    }

    /** This Framework's rules, as {@code ConfigView} picks them: the TRUE row, else the first that may hold, else the newest. */
    private static PlaceholderSyntax syntax(FactAccess facts) {
        List<Fact<PlaceholderSyntax>> possible = facts.rows(ConfigFacts.PLACEHOLDER_SYNTAX).stream().filter(row -> row.truth() != Tri.FALSE).toList();
        Optional<Fact<PlaceholderSyntax>> decided = possible.stream().filter(row -> row.truth() == Tri.TRUE).findFirst();
        return decided.or(() -> possible.stream().findFirst()).map(Fact::value).orElse(PlaceholderSyntax.LATEST);
    }
}
