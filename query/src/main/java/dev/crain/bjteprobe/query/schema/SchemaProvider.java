package dev.crain.bjteprobe.query.schema;

/**
 * Adds relations, functions, assumptions, settings and symbols to the schema. Implementations are found with
 * {@link java.util.ServiceLoader}: list them in {@code META-INF/services/dev.crain.bjteprobe.query.schema.SchemaProvider}.
 */
public interface SchemaProvider {
    void contribute(Schema.Builder schema);
}
