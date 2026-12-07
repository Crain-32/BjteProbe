package dev.crain.bjteprobe.query.schema;

import java.util.List;

/**
 * Which variants of an entity type a Java DSL source ranges over, its rows typed {@code U}: one {@link Variant} (a
 * grammar's trace steps), or a union of variants typed by a {@link Family} they share
 * ({@link Family#union}). {@code RelationDef.of(variants)} binds a variable to them, which prints as the where
 * conjunct that narrows it in text: {@code s.grammar == "httpSecurity"}, or an {@code or} of them.
 *
 * @param <U> the rows, as Java sees them: {@code TraceStep<SecurityEffect>}
 */
public interface Variants<U> {
    /** The entity type whose rows these are. */
    EntityType<?> base();

    /** The variants, in the order the source names them; at least one. */
    List<Variant<?>> members();
}
