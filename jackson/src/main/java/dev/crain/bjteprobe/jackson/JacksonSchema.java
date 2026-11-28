package dev.crain.bjteprobe.jackson;

import dev.crain.bjteprobe.query.schema.Schema;
import dev.crain.bjteprobe.query.schema.SchemaProvider;

/**
 * Registers the {@code jackson} domain, so a query may bring it in ({@code with domain jackson}) and another domain may
 * include it ({@code schema.domain("spring").includes("jackson")}). It registers no name: its only rules are
 * {@link JacksonLiveCode}'s, for {@code ignoreDeadCode}.
 */
public final class JacksonSchema implements SchemaProvider {
    /** The domain's path. */
    public static final String DOMAIN = "jackson";

    @Override
    public void contribute(Schema.Builder schema) {
        schema.domain(DOMAIN);
    }
}
