package dev.crain.bjteprobe.spring.vocabulary;

import static dev.crain.bjteprobe.spring.platform.SpringComponents.JACKSON2;
import static dev.crain.bjteprobe.spring.platform.SpringComponents.JACKSON3;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.always;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.type;

import dev.crain.bjteprobe.core.Symbol;
import dev.crain.bjteprobe.core.Symbol.TypeSym;
import java.util.List;

/**
 * Jackson 2 ({@code com.fasterxml.jackson.databind}) and Jackson 3 ({@code tools.jackson.databind}). Both use the
 * annotations in {@code com.fasterxml.jackson.annotation}; databind's own annotations moved with databind. A Boot 4
 * classpath can have both.
 */
public final class Jackson {
    public static final TypeSym OBJECT_MAPPER = databind("ObjectMapper", "ObjectMapper", "ObjectMapper");
    public static final TypeSym JSON_MAPPER = databind("JsonMapper", "json.JsonMapper", "json.JsonMapper");
    public static final TypeSym VALUE_SERIALIZER = databind("ValueSerializer", "JsonSerializer", "ValueSerializer");
    public static final TypeSym VALUE_DESERIALIZER = databind("ValueDeserializer", "JsonDeserializer", "ValueDeserializer");
    public static final TypeSym JSON_SERIALIZE = databind("JsonSerialize", "annotation.JsonSerialize", "annotation.JsonSerialize");
    public static final TypeSym JSON_DESERIALIZE = databind("JsonDeserialize", "annotation.JsonDeserialize", "annotation.JsonDeserialize");
    public static final TypeSym JSON_NAMING = databind("JsonNaming", "annotation.JsonNaming", "annotation.JsonNaming");

    public static final TypeSym JSON_PROPERTY = annotation("JsonProperty");
    public static final TypeSym JSON_IGNORE = annotation("JsonIgnore");
    public static final TypeSym JSON_CREATOR = annotation("JsonCreator");
    public static final TypeSym JSON_VALUE = annotation("JsonValue");
    public static final TypeSym JSON_VIEW = annotation("JsonView");
    public static final TypeSym JSON_UNWRAPPED = annotation("JsonUnwrapped");

    private Jackson() {
    }

    public static List<Symbol> symbols() {
        return List.of(OBJECT_MAPPER, JSON_MAPPER, VALUE_SERIALIZER, VALUE_DESERIALIZER, JSON_SERIALIZE, JSON_DESERIALIZE, JSON_NAMING,
                JSON_PROPERTY, JSON_IGNORE, JSON_CREATOR, JSON_VALUE, JSON_VIEW, JSON_UNWRAPPED);
    }

    private static TypeSym databind(String id, String jackson2, String jackson3) {
        return type("jackson." + id,
                always("com.fasterxml.jackson.databind." + jackson2, JACKSON2),
                always("tools.jackson.databind." + jackson3, JACKSON3));
    }

    private static TypeSym annotation(String name) {
        String binaryName = "com.fasterxml.jackson.annotation." + name;
        return type("jackson." + name, always(binaryName, JACKSON2), always(binaryName, JACKSON3));
    }
}
