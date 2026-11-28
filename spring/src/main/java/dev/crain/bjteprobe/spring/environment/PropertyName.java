package dev.crain.bjteprobe.spring.environment;

import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.EntityType;
import dev.crain.bjteprobe.query.schema.Prim;

/**
 * A property's name in the property-name key space, as Boot's relaxed binding compares names: each dot-separated
 * element ignoring case, dashes and underscores, indices as written ({@link PropertyKey#canonical}).
 * {@code fixture.retry.max-attempts}, {@code fixture.retry.maxAttempts} and {@code fixture.retry.max_attempts} are one
 * name, so the alias needs nothing but {@code ==} (see {@code docs/domains.md}, "Property names"):
 *
 * <pre>
 * with domain spring {
 *     from injection i, i.placeholders k, property p
 *     where k.name == p.name
 *     select i, k.text, p.key, p.document.file
 * }
 * </pre>
 *
 * The value holds only the canonical form, so record equality is the relaxed comparison. The environment-variable form
 * ({@code FIXTURE_RETRY_MAXATTEMPTS}) isn't a name here: no file writes it.
 */
public record PropertyName(String canonical) {
    public static final EntityType<PropertyName> TYPE = EntityType.of("PropertyName", PropertyName.class, PropertyName::canonical);
    /** The canonical form: lower case, without dashes or underscores ({@code fixture.retry.maxattempts}). */
    public static final Attr<PropertyName, String> CANONICAL = TYPE.attr("canonical", Prim.STRING, PropertyName::canonical);

    /** The name a key written in any relaxed form has. */
    public static PropertyName of(String key) {
        return new PropertyName(PropertyKey.canonical(key));
    }
}
