package dev.crain.bjteprobe.spring.environment;

import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.schema.Fn1;
import dev.crain.bjteprobe.query.schema.Prim;
import dev.crain.bjteprobe.query.schema.RelationDef;
import java.util.Optional;

/** The configuration facts, and the functions that read the configuration under a statement's assumptions. */
public final class ConfigFacts {
    /** The keys that make a document profile-specific, honoured or rejected by this Boot version. */
    public static final RelationDef<ActivationKey> ACTIVATION_KEY = RelationDef.of("activationKey", ActivationKey.TYPE);
    /** Every document of the application's configuration files, in Boot's precedence order, lowest first. */
    public static final RelationDef<ConfigDocument> CONFIG_DOCUMENT = RelationDef.of("configDocument", ConfigDocument.TYPE);
    /** Every entry of every document, in document order, then by key. */
    public static final RelationDef<Property> PROPERTY = RelationDef.of("property", Property.TYPE);
    /** How this Framework parses {@code ${...}} placeholders, where versions differ: one row per version context. */
    public static final RelationDef<PlaceholderSyntax> PLACEHOLDER_SYNTAX = RelationDef.of("placeholderSyntax", PlaceholderSyntax.TYPE);
    /** How this Framework reads profile expressions, where versions differ: one row per version context. */
    public static final RelationDef<ProfileExpressionSyntax> PROFILE_EXPRESSION_SYNTAX = RelationDef.of("profileExpressionSyntax",
            ProfileExpressionSyntax.TYPE);

    /**
     * {@code propertyValue("app.x")}: the value, placeholders resolved, as {@link ConfigView} decides it. A property
     * {@code config closed} says is missing has no value, so its row is dropped; one the runtime decides has a value
     * the spring domain can't determine ({@link Fact#undetermined()}), unless the files give one under their own
     * profiles.
     */
    public static final Fn1<String, String> PROPERTY_VALUE = Fn1.of("propertyValue", Prim.STRING, "key", Prim.STRING, (key, context) -> {
        Fact<Optional<String>> value = ConfigView.of(context, context.assumptions()).value(key);
        if (value.value() != null && value.value().isPresent()) {
            return value.withValue(value.value().get());
        }
        return value.truth() == Tri.TRUE ? value.withValue("").withTruth(Tri.FALSE) : value.undetermined();
    });

    /**
     * {@code resolve("${app.url}/users")}: placeholders resolved as {@link ConfigView} decides them. A default decides
     * a key no file sets. The evidence cites where the text was read: {@code resolve(i.value)} the {@code @Value}.
     */
    public static final Fn1<String, String> RESOLVE = Fn1.located("resolve", Prim.STRING, "text", Prim.STRING,
            (text, origin, context) -> ConfigView.of(context, context.assumptions()).resolve(text, origin));

    /** {@code effective(p)}: whether this entry is the one that wins for its key under the active profiles. */
    public static final Fn1<Property, Tri> EFFECTIVE = Fn1.of("effective", Prim.BOOL, "property", Property.TYPE,
            (property, context) -> ConfigView.of(context, context.assumptions()).effective(property));

    private ConfigFacts() {
    }
}
