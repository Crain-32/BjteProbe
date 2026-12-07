package dev.crain.bjteprobe.spring.environment;

import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.core.Applicability;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.StableId;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.schema.Extraction;
import dev.crain.bjteprobe.query.schema.FactStrategy;
import dev.crain.bjteprobe.query.schema.RelationDef;
import dev.crain.bjteprobe.spring.environment.ActivationKey.Status;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Reads the application's configuration files (Boot's config data, 2.4 and later, which covers every supported
 * version) into documents and their properties, and reports what Boot will reject or ignore: a rejected activation
 * key, a property the libraries' metadata says is gone.
 */
public final class ConfigFilesStrategy implements FactStrategy {
    @Override
    public String id() {
        return "properties.config-files";
    }

    @Override
    public Applicability applicability() {
        return Applicability.ALWAYS;
    }

    @Override
    public List<RelationDef<?>> produces() {
        return List.of(ConfigFacts.CONFIG_DOCUMENT, ConfigFacts.PROPERTY);
    }

    @Override
    public void extract(Extraction extraction) {
        CodeIndex index = extraction.scan().require(CodeIndex.class);
        // A key any strategy might honour activates documents; one rejected for sure stops Boot, one maybe rejected might.
        TreeSet<String> honoured = new TreeSet<>();
        Map<String, Fact<ActivationKey>> rejected = new TreeMap<>();
        for (Fact<ActivationKey> key : extraction.rows(ConfigFacts.ACTIVATION_KEY)) {
            if (key.truth() == Tri.FALSE) {
                continue;
            }
            if (key.value().status() == Status.HONOURED) {
                honoured.add(key.value().key());
            } else {
                rejected.merge(key.value().key(), key, (a, b) -> a.truth() == Tri.TRUE ? a : b);
            }
        }
        if (honoured.isEmpty()) {
            honoured.add(ActivationKey.ON_PROFILE);
        }
        PropertyMetadata metadata = PropertyMetadata.read(index);
        for (ConfigDocument read : ConfigFiles.read(extraction.scan(), index, honoured)) {
            ConfigDocument document = read;
            for (Map.Entry<String, Fact<ActivationKey>> key : rejected.entrySet()) {
                PropertyEntry entry = document.entries().get(PropertyKey.canonical(key.getKey()));
                if (entry == null) {
                    continue;
                }
                boolean sure = key.getValue().truth() == Tri.TRUE;
                document = document.withRejected(sure ? Tri.TRUE : Tri.UNKNOWN);
                String message = key.getKey() + " in a configuration document stops this Spring Boot version from starting; use "
                        + ActivationKey.ON_PROFILE;
                extraction.diagnose(sure ? Diagnostic.error("REJECTED_ACTIVATION_KEY", message, entry.at())
                        : Diagnostic.warning("REJECTED_ACTIVATION_KEY", message + " (if " + key.getValue().assumptions().stream()
                                .map(assumption -> assumption.render()).toList() + ")", entry.at()));
            }
            extraction.add(ConfigFacts.CONFIG_DOCUMENT, Fact.of(document));
            for (PropertyEntry entry : document.entries().values()) {
                metadata.deprecation(entry.key()).ifPresent(deprecation -> extraction.diagnose(new Diagnostic(
                        deprecation.level().equals("error") ? "PROPERTY_REMOVED" : "PROPERTY_DEPRECATED",
                        deprecation.level().equals("error") ? Diagnostic.Severity.WARNING : Diagnostic.Severity.INFO,
                        entry.key() + (deprecation.level().equals("error") ? " is no longer read" : " is deprecated")
                                + deprecation.replacement().map(replacement -> "; use " + replacement).orElse("")
                                + deprecation.since().map(since -> " (since " + since + ")").orElse(""),
                        entry.at())));
                extraction.add(ConfigFacts.PROPERTY, Fact.of(new Property(
                        StableId.of(extraction.scan(), "property", document.file(), Integer.toString(document.index()), entry.key()),
                        entry.key(), entry.value(), document, entry.at())));
            }
        }
    }
}
