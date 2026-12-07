package dev.crain.bjteprobe.spring.environment;

import dev.crain.bjteprobe.core.StableId;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.EntityType;
import dev.crain.bjteprobe.query.schema.Prim;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * A row of the {@code configDocument} relation: one document of a configuration file (a YAML file can hold several,
 * separated by {@code ---}; a properties file too, separated by {@code #---}).
 *
 * @param file       the resource path, such as {@code application-staging.properties}
 * @param profile    the profile in the file name, for profile-specific files
 * @param activation the profile expressions that activate this document, if any; any one of them suffices
 * @param cloudPlatform the cloud platform the document is activated on ({@code spring.config.activate.on-cloud-platform}),
 *                   if any; it applies only there, as well as under its profiles
 * @param propertySource the class whose {@code @PropertySource} names this file, for a file read that way: it
 *                   applies below every config file, once Spring processes that class
 * @param rejected   TRUE when this Boot version refuses the document (an activation key it no longer reads), so it
 *                   never applies; UNKNOWN when that depends on a version the scan can't tell
 * @param entries    by canonical key; not an attribute, the {@code property} relation has them
 */
public record ConfigDocument(StableId id, String file, int index, Optional<String> profile, List<String> activation,
        Optional<String> cloudPlatform, Optional<String> propertySource, Tri rejected, SortedMap<String, PropertyEntry> entries) {
    public static final EntityType<ConfigDocument> TYPE = EntityType.of("ConfigDocument", ConfigDocument.class, ConfigDocument::render);
    public static final Attr<ConfigDocument, String> ID = TYPE.attr("id", Prim.STRING, document -> document.id().value());
    public static final Attr<ConfigDocument, String> FILE = TYPE.attr("file", Prim.STRING, ConfigDocument::file);
    public static final Attr<ConfigDocument, Long> INDEX = TYPE.attr("index", Prim.INT, document -> (long) document.index());
    public static final Attr<ConfigDocument, String> PROFILE = TYPE.attr("profile", Prim.STRING, document -> document.profile().orElse(""));
    public static final Attr<ConfigDocument, String> ON_PROFILE = TYPE.attr("onProfile", Prim.STRING, document -> String.join(", ", document.activation()));
    public static final Attr<ConfigDocument, String> ON_CLOUD_PLATFORM = TYPE.attr("onCloudPlatform", Prim.STRING,
            document -> document.cloudPlatform().orElse(""));
    public static final Attr<ConfigDocument, String> PROPERTY_SOURCE = TYPE.attr("propertySource", Prim.STRING,
            document -> document.propertySource().orElse(""));
    public static final Attr<ConfigDocument, Tri> REJECTED = TYPE.attr("rejected", Prim.BOOL, ConfigDocument::rejected);
    public static final Attr<ConfigDocument, Long> ENTRIES = TYPE.attr("entries", Prim.INT, document -> (long) document.entries().size());

    public ConfigDocument {
        activation = List.copyOf(activation);
        entries = Collections.unmodifiableSortedMap(new TreeMap<>(entries));
    }

    public ConfigDocument withRejected(Tri value) {
        return new ConfigDocument(id, file, index, profile, activation, cloudPlatform, propertySource, value, entries);
    }

    /** Applies only when some profiles are active: a profile-specific file, or a document with an activation key. */
    public boolean profileSpecific() {
        return profile.isPresent() || !activation.isEmpty();
    }

    public String render() {
        return file + "#" + index + (activation.isEmpty() ? "" : " on " + activation)
                + cloudPlatform.map(platform -> " on cloud platform " + platform).orElse("")
                + propertySource.map(owner -> " (@PropertySource on " + owner + ")").orElse("") + switch (rejected) {
            case TRUE -> " (rejected)";
            case UNKNOWN -> " (maybe rejected)";
            case FALSE -> "";
        };
    }
}
