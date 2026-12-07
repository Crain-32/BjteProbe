package dev.crain.bjteprobe.code.input;

import java.util.List;
import java.util.Optional;
import java.util.SortedMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What an archive says about itself: its file name, its manifest's main attributes and named sections, and any
 * {@code pom.properties} it carries. Some jars carry no {@code pom.properties}; their manifests name and version
 * them. Some jars describe the APIs they embed in per-package sections: a jar that embeds an API may have
 * {@code Name: com/acme/api/} with that API's specification version.
 */
public record ArtifactInfo(String fileName, SortedMap<String, String> manifest,
        SortedMap<String, SortedMap<String, String>> manifestSections, List<PomCoordinates> poms) {
    private static final Pattern NAME_VERSION = Pattern.compile("(.+?)-(\\d[^-]*(?:-[A-Za-z0-9.]+)?)\\.(?:jar|war)");

    public ArtifactInfo {
        manifest = java.util.Collections.unmodifiableSortedMap(new java.util.TreeMap<>(manifest));
        manifestSections = java.util.Collections.unmodifiableSortedMap(new java.util.TreeMap<>(manifestSections));
        poms = poms.stream().sorted().toList();
    }

    public Optional<String> manifest(String attribute) {
        return Optional.ofNullable(manifest.get(attribute));
    }

    /** An attribute of the manifest section {@code section}, such as {@code com/acme/api/}. */
    public Optional<String> manifest(String section, String attribute) {
        return Optional.ofNullable(manifestSections.get(section)).map(attributes -> attributes.get(attribute));
    }

    /** {@code acme-lib-1.4.2.jar} → {@code acme-lib}; empty when the name has no version. */
    public Optional<String> nameFromFile() {
        Matcher matcher = NAME_VERSION.matcher(fileName);
        return matcher.matches() ? Optional.of(matcher.group(1)) : Optional.empty();
    }

    /** {@code acme-lib-1.4.2.jar} → {@code 1.4.2}; empty when the name has no version. */
    public Optional<String> versionFromFile() {
        Matcher matcher = NAME_VERSION.matcher(fileName);
        return matcher.matches() ? Optional.of(matcher.group(2)) : Optional.empty();
    }

    /** The {@code pom.properties} for this artifact when there is exactly one, or one that matches the file name. */
    public Optional<PomCoordinates> pom() {
        if (poms.size() == 1) {
            return Optional.of(poms.getFirst());
        }
        Optional<String> name = nameFromFile();
        return poms.stream().filter(pom -> name.isPresent() && pom.artifactId().equals(name.get())).findFirst();
    }
}
