package dev.crain.bjteprobe.servlet;

import dev.crain.bjteprobe.query.schema.Schema;
import dev.crain.bjteprobe.query.schema.SchemaProvider;

/**
 * Registers the {@code servlet} domain, so a query may bring it in ({@code with domain servlet}) and another domain may
 * include it ({@code schema.domain("spring").includes("servlet")}). It registers no name: its only rules are
 * {@link ServletLiveCode}'s, for {@code ignoreDeadCode}.
 */
public final class ServletSchema implements SchemaProvider {
    /** The domain's path. */
    public static final String DOMAIN = "servlet";

    @Override
    public void contribute(Schema.Builder schema) {
        schema.domain(DOMAIN);
    }
}
