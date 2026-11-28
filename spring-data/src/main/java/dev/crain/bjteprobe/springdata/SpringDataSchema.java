package dev.crain.bjteprobe.springdata;

import dev.crain.bjteprobe.query.schema.Schema;
import dev.crain.bjteprobe.query.schema.SchemaProvider;

/**
 * Registers the {@code springData} domain, so a query may bring it in ({@code with domain springData}) and another
 * domain may include it ({@code schema.domain("spring").includes("springData")}). It registers no name: its only rules
 * are {@link SpringDataLiveCode}'s, for {@code ignoreDeadCode}.
 */
public final class SpringDataSchema implements SchemaProvider {
    /** The domain's path. */
    public static final String DOMAIN = "springData";

    @Override
    public void contribute(Schema.Builder schema) {
        schema.domain(DOMAIN);
    }
}
