package dev.crain.bjteprobe.jackson;

import dev.crain.bjteprobe.core.Candidate;
import dev.crain.bjteprobe.core.Component;
import dev.crain.bjteprobe.core.Symbol;
import dev.crain.bjteprobe.core.Symbol.TypeSym;
import dev.crain.bjteprobe.core.VersionRange;
import java.util.Arrays;
import java.util.List;

/**
 * What the {@code jackson} domain reads, by vocabulary symbol. Jackson 2 ({@code com.fasterxml.jackson.databind}) and
 * Jackson 3 ({@code tools.jackson.databind}) share the annotations of {@code com.fasterxml.jackson.annotation};
 * databind's own annotations, the mappers and {@code TypeReference} are in each version's databind and core packages.
 * Every spelling is a candidate in
 * every version: the classpath decides, and an annotation's name is the same wherever it appears. Boot's Jackson
 * components ({@code @JsonComponent}, {@code @JacksonComponent} from Boot 4.0) are Boot's spelling of a Jackson
 * registration, read here for their nested classes.
 */
public final class JacksonVocabulary {
    /** The components of Jackson 2 and 3, and of Boot; every candidate's range is all versions. */
    static final Component JACKSON2 = new Component("jackson2");
    static final Component JACKSON3 = new Component("jackson3");
    static final Component SPRING_BOOT = new Component("spring-boot");

    /** The annotations Jackson reads on a property's methods: a method one marks Jackson calls ({@code @JsonCreator} factories too). */
    public static final List<TypeSym> MEMBER_ANNOTATIONS = List.of(annotation("JsonCreator"), annotation("JsonProperty"), annotation("JsonSetter"),
            annotation("JsonGetter"), annotation("JsonAnySetter"), annotation("JsonAnyGetter"), annotation("JsonValue"), annotation("JsonKey"),
            annotation("JsonUnwrapped"), annotation("JsonManagedReference"), annotation("JsonBackReference"));
    /**
     * The annotations whose class values Jackson makes: serializers, deserializers, converters, builders, subtypes,
     * resolvers, instantiators, naming strategies.
     */
    public static final List<TypeSym> CLASS_ANNOTATIONS = List.of(databind("JsonSerialize", "annotation.JsonSerialize"),
            databind("JsonDeserialize", "annotation.JsonDeserialize"), databind("JsonNaming", "annotation.JsonNaming"),
            databind("JsonPOJOBuilder", "annotation.JsonPOJOBuilder"), databind("JsonTypeResolver", "annotation.JsonTypeResolver"),
            databind("JsonTypeIdResolver", "annotation.JsonTypeIdResolver"), databind("JsonValueInstantiator", "annotation.JsonValueInstantiator"),
            databind("JsonAppend", "annotation.JsonAppend"), annotation("JsonSubTypes"), annotation("JsonIdentityInfo"), annotation("JsonTypeInfo"));
    /** The mappers whose calls take the class they read or write ({@code mapper.readValue(json, Dto.class)}). */
    public static final List<TypeSym> MAPPERS = List.of(databind("ObjectMapper", "ObjectMapper"), databind("ObjectReader", "ObjectReader"),
            databind("ObjectWriter", "ObjectWriter"), databind("JsonMapper", "json.JsonMapper"));
    /** {@code new TypeReference<List<Dto>>() { }}: the type its subclass's signature gives. */
    public static final TypeSym TYPE_REFERENCE = type("jackson.TypeReference", candidate("com.fasterxml.jackson.core.type.TypeReference", JACKSON2),
            candidate("tools.jackson.core.type.TypeReference", JACKSON3));
    /** Boot's Jackson component: its nested serializers and deserializers Boot's module makes. */
    public static final TypeSym JSON_COMPONENT = type("jackson.JsonComponent", candidate("org.springframework.boot.jackson.JsonComponent", SPRING_BOOT),
            candidate("org.springframework.boot.jackson.JacksonComponent", SPRING_BOOT));

    private JacksonVocabulary() {
    }

    /** Every symbol this class declares. */
    public static List<Symbol> symbols() {
        List<Symbol> all = new java.util.ArrayList<>();
        all.addAll(MEMBER_ANNOTATIONS);
        all.addAll(CLASS_ANNOTATIONS);
        all.addAll(MAPPERS);
        all.add(TYPE_REFERENCE);
        all.add(JSON_COMPONENT);
        return List.copyOf(all);
    }

    private static TypeSym annotation(String name) {
        String binary = "com.fasterxml.jackson.annotation." + name;
        return type("jackson." + name, candidate(binary, JACKSON2), candidate(binary, JACKSON3));
    }

    private static TypeSym databind(String id, String suffix) {
        return type("jackson." + id, candidate("com.fasterxml.jackson.databind." + suffix, JACKSON2), candidate("tools.jackson.databind." + suffix, JACKSON3));
    }

    private static Candidate candidate(String name, Component component) {
        return new Candidate(name, component, VersionRange.ALL);
    }

    private static TypeSym type(String id, Candidate... candidates) {
        return new TypeSym(id, Arrays.asList(candidates));
    }
}
