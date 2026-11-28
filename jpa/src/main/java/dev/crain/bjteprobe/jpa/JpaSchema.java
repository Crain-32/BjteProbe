package dev.crain.bjteprobe.jpa;

import dev.crain.bjteprobe.query.schema.Schema;
import dev.crain.bjteprobe.query.schema.SchemaProvider;

/**
 * Registers the {@code jpa} domain, so a query may bring it in ({@code with domain jpa}) and another domain may include
 * it ({@code schema.domain("spring").includes("jpa")}). It registers no name: its only rules are {@link JpaLiveCode}'s,
 * for {@code ignoreDeadCode}.
 */
public final class JpaSchema implements SchemaProvider {
    /** The domain's path. */
    public static final String DOMAIN = "jpa";

    @Override
    public void contribute(Schema.Builder schema) {
        schema.domain(DOMAIN);
    }
}
