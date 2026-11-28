package dev.crain.bjteprobe.validation;

import dev.crain.bjteprobe.query.schema.Schema;
import dev.crain.bjteprobe.query.schema.SchemaProvider;

/**
 * Registers the {@code validation} domain, so a query may bring it in ({@code with domain validation}) and another
 * domain may include it ({@code schema.domain("spring").includes("validation")}). It registers no name: its only rules
 * are {@link ValidationLiveCode}'s, for {@code ignoreDeadCode}.
 */
public final class ValidationSchema implements SchemaProvider {
    /** The domain's path. */
    public static final String DOMAIN = "validation";

    @Override
    public void contribute(Schema.Builder schema) {
        schema.domain(DOMAIN);
    }
}
