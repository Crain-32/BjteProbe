package dev.crain.bjteprobe.spring.environment;

import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.StableId;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.Builtins;
import dev.crain.bjteprobe.query.schema.EntityType;
import dev.crain.bjteprobe.query.schema.Prim;

/**
 * A row of the {@code property} relation: a property as one configuration document writes it. Every document's
 * entries are rows, whichever profiles activate the document; whether an entry is the one that wins is the
 * {@code effective} function's question.
 *
 * <p>{@code name} is the key's canonical name ({@link PropertyName}), as Boot's relaxed binding compares keys: a YAML
 * file's {@code fixture.retry.maxAttempts} and a properties file's {@code fixture.retry.max-attempts} have one name, and
 * {@code k.name == p.name} joins a placeholder's key ({@code i.placeholders}) to both.
 *
 * @param key   as written ({@code fixture.retry.maxAttempts})
 * @param value as written, placeholders included
 */
public record Property(StableId id, String key, String value, ConfigDocument document, Location source) {
    public static final EntityType<Property> TYPE = EntityType.of("Property", Property.class, property -> property.key() + "=" + property.value());
    public static final Attr<Property, String> ID = TYPE.attr("id", Prim.STRING, property -> property.id().value());
    public static final Attr<Property, String> KEY = TYPE.attr("key", Prim.STRING, Property::key);
    public static final Attr<Property, String> VALUE = TYPE.attr("value", Prim.STRING, Property::value);
    public static final Attr<Property, ConfigDocument> DOCUMENT = TYPE.attr("document", ConfigDocument.TYPE, Property::document);
    public static final Attr<Property, Location> SOURCE = TYPE.attr("source", Builtins.LOCATION, Property::source);
    public static final Attr<Property, PropertyName> NAME = TYPE.attr("name", PropertyName.TYPE, property -> PropertyName.of(property.key()));

    public String canonicalKey() {
        return PropertyKey.canonical(key);
    }
}
