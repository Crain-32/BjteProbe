package dev.crain.bjteprobe.spring.environment;

import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.EntityType;
import dev.crain.bjteprobe.query.schema.Prim;

/**
 * A row of the {@code activationKey} relation: a key that makes a configuration document profile-specific, and
 * whether this Boot version honours it or refuses to start on it. Boot 2.4 introduced
 * {@code spring.config.activate.on-profile} and kept reading the old {@code spring.profiles} with a deprecation
 * warning; Boot 3.0 refuses to start when a document uses {@code spring.profiles}.
 */
public record ActivationKey(String key, Status status) {
    public static final String ON_PROFILE = "spring.config.activate.on-profile";
    public static final String LEGACY = "spring.profiles";
    /** The key that activates a document on one cloud platform only, read by every supported Boot. */
    public static final String ON_CLOUD_PLATFORM = "spring.config.activate.on-cloud-platform";

    /** Whether the Boot version reads the key, or refuses to start on a document that uses it. */
    public enum Status { HONOURED, REJECTED }

    public static final EntityType<ActivationKey> TYPE = EntityType.of("ActivationKey", ActivationKey.class,
            key -> key.key() + " " + key.status());
    public static final Attr<ActivationKey, String> KEY = TYPE.attr("key", Prim.STRING, ActivationKey::key);
    public static final Attr<ActivationKey, String> STATUS = TYPE.attr("status", Prim.STRING, key -> key.status().name());
}
