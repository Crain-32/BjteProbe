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
import dev.crain.bjteprobe.code.AnnotationValue;
import dev.crain.bjteprobe.code.TypeInfo;
import dev.crain.bjteprobe.code.annotations.Annotated;
import dev.crain.bjteprobe.code.annotations.Merged;
import dev.crain.bjteprobe.code.annotations.MergedAnnotations;
import dev.crain.bjteprobe.code.annotations.MergedAnnotations.Search;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.spring.annotations.SpringAnnotations;
import dev.crain.bjteprobe.spring.vocabulary.SpringFramework;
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

    /**
     * The files the application's {@code @PropertySource} annotations name, lowest precedence first: Spring adds each
     * below the config files. A location this can't read (a placeholder, {@code file:}, a custom {@code factory}) is
     * the warning {@code PROPERTY_SOURCE_UNREAD}; a file the classpath doesn't have adds nothing.
     */
    private static List<ConfigDocument> propertySources(Extraction extraction, CodeIndex index) {
        java.util.Set<String> names = new java.util.HashSet<>(extraction.scan().vocabulary().resolve(SpringFramework.PROPERTY_SOURCE).names());
        if (names.isEmpty()) {
            return List.of();
        }
        MergedAnnotations annotations = SpringAnnotations.of(extraction);
        List<ConfigDocument> documents = new java.util.ArrayList<>();
        for (TypeInfo type : index.applicationTypes()) {
            for (Merged merged : annotations.all(new Annotated.OnType(type.name()), Search.DIRECT)) {
                if (merged.distance() != 0 || !names.contains(merged.type().binaryName())) {
                    continue;
                }
                Location at = Location.type(type.name().binaryName());
                java.nio.charset.Charset charset = java.nio.charset.StandardCharsets.ISO_8859_1;
                if (merged.values().get("encoding") instanceof AnnotationValue.Str(String encoding) && !encoding.isBlank()) {
                    try {
                        charset = java.nio.charset.Charset.forName(encoding);
                    } catch (IllegalArgumentException unknown) {
                        extraction.diagnose(Diagnostic.warning("PROPERTY_SOURCE_UNREAD", "@PropertySource on " + type.name().binaryName()
                                + " names the encoding " + encoding + ", which isn't read here", at));
                        continue;
                    }
                }
                // The attribute's default is the factory interface itself; a class written there is a factory of its own.
                if (merged.values().get("factory") instanceof AnnotationValue.ClassLit(dev.crain.bjteprobe.code.JvmType.Reference(
                        dev.crain.bjteprobe.code.TypeName factory)) && index.type(factory).filter(info -> !info.isInterface()).isPresent()) {
                    extraction.diagnose(Diagnostic.warning("PROPERTY_SOURCE_UNREAD", "@PropertySource on " + type.name().binaryName()
                            + " reads its files with its own factory, which isn't followed here", at));
                    continue;
                }
                for (String location : strings(merged.values().get("value"))) {
                    String path = location.startsWith("classpath:") ? location.substring("classpath:".length()) : location;
                    path = path.startsWith("/") ? path.substring(1) : path;
                    if (path.contains("${") || path.contains(":") || path.contains("*")) {
                        extraction.diagnose(Diagnostic.warning("PROPERTY_SOURCE_UNREAD", "@PropertySource(\"" + location + "\") on "
                                + type.name().binaryName() + " isn't read: only a classpath file without placeholders is", at));
                        continue;
                    }
                    ConfigFiles.propertySource(extraction.scan(), index, path, charset, type.name().binaryName(), 1000 + documents.size())
                            .ifPresent(documents::add);
                }
            }
        }
        // Spring adds each one below the ones before, so the first processed wins over the later ones.
        return List.copyOf(documents.reversed());
    }

    private static List<String> strings(AnnotationValue value) {
        if (value instanceof AnnotationValue.Str(String text)) {
            return List.of(text);
        }
        if (value instanceof AnnotationValue.Arr array) {
            return array.values().stream().filter(AnnotationValue.Str.class::isInstance).map(item -> ((AnnotationValue.Str) item).value()).toList();
        }
        return List.of();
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
        List<ConfigDocument> documents = new java.util.ArrayList<>(propertySources(extraction, index));
        documents.addAll(ConfigFiles.read(extraction.scan(), index, honoured));
        for (ConfigDocument read : documents) {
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
