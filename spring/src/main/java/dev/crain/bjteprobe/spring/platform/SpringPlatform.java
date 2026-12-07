package dev.crain.bjteprobe.spring.platform;

import static dev.crain.bjteprobe.spring.platform.SpringComponents.JACKSON2;
import static dev.crain.bjteprobe.spring.platform.SpringComponents.JACKSON3;
import static dev.crain.bjteprobe.spring.platform.SpringComponents.REACTOR;
import static dev.crain.bjteprobe.spring.platform.SpringComponents.SERVLET_API;
import static dev.crain.bjteprobe.spring.platform.SpringComponents.SPRING_BOOT;
import static dev.crain.bjteprobe.spring.platform.SpringComponents.SPRING_FRAMEWORK;
import static dev.crain.bjteprobe.spring.platform.SpringComponents.SPRING_SECURITY;

import dev.crain.bjteprobe.code.input.ArtifactInfo;
import dev.crain.bjteprobe.code.input.ClassSource;
import dev.crain.bjteprobe.code.input.Input;
import dev.crain.bjteprobe.code.input.Origin;
import dev.crain.bjteprobe.code.input.PomCoordinates;
import dev.crain.bjteprobe.code.input.TypeReferences;
import dev.crain.bjteprobe.core.Candidate;
import dev.crain.bjteprobe.core.Component;
import dev.crain.bjteprobe.core.Detected;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Platform;
import dev.crain.bjteprobe.core.Symbol;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.core.Version;
import dev.crain.bjteprobe.core.VersionRange;
import dev.crain.bjteprobe.spring.vocabulary.SpringVocabulary;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * Works out which Spring generation a scanned service was built with.
 *
 * <ol>
 *   <li><b>Artifacts</b>: each library jar names and versions itself through {@code pom.properties}, its manifest or
 *       its file name. The primary artifact of a component (spring-core for the Framework) gives its exact version,
 *       and the rest of its family must agree.</li>
 *   <li><b>References</b>: the types application code was compiled against narrow the versions down even when no
 *       library was given ({@code jakarta.servlet.*} means Framework 6 or later). A vocabulary candidate narrows its
 *       component only when that component's own jars define the type. With libraries, a disagreement means the app
 *       was compiled against something other than what it runs with.</li>
 * </ol>
 */
public final class SpringPlatform {
    private static final Pattern ARTIFACT_ID = Pattern.compile("[a-z][a-z0-9.-]*");

    private static final Set<String> FRAMEWORK_FAMILY = Set.of("spring-aop", "spring-aspects", "spring-beans",
            "spring-context", "spring-context-indexer", "spring-context-support", "spring-core", "spring-expression",
            "spring-instrument", "spring-jcl", "spring-jdbc", "spring-jms", "spring-messaging", "spring-orm",
            "spring-oxm", "spring-r2dbc", "spring-test", "spring-tx", "spring-web", "spring-webflux", "spring-webmvc",
            "spring-websocket");

    /** The oauth2 authorization server and a few extensions are versioned on their own lines until Security 7. */
    private static final Set<String> SECURITY_FAMILY = Set.of("spring-security-access", "spring-security-acl",
            "spring-security-aspects", "spring-security-cas", "spring-security-config", "spring-security-core",
            "spring-security-crypto", "spring-security-data", "spring-security-ldap", "spring-security-messaging",
            "spring-security-oauth2-client", "spring-security-oauth2-core", "spring-security-oauth2-jose",
            "spring-security-oauth2-resource-server", "spring-security-rsocket", "spring-security-saml2-service-provider",
            "spring-security-test", "spring-security-web");

    /** Which artifact versions a component, and which other artifacts must share its version. */
    private record ArtifactRule(Component component, String artifact, Predicate<String> family) {
    }

    private static final List<ArtifactRule> ARTIFACT_RULES = List.of(
            new ArtifactRule(SPRING_FRAMEWORK, "spring-core", FRAMEWORK_FAMILY::contains),
            new ArtifactRule(SPRING_BOOT, "spring-boot", name -> name.startsWith("spring-boot")),
            new ArtifactRule(SPRING_SECURITY, "spring-security-core", SECURITY_FAMILY::contains),
            new ArtifactRule(JACKSON2, "com.fasterxml.jackson.core:jackson-databind", name -> false),
            new ArtifactRule(JACKSON3, "tools.jackson.core:jackson-databind", name -> false),
            new ArtifactRule(SERVLET_API, "jakarta.servlet-api", name -> false),
            new ArtifactRule(SERVLET_API, "javax.servlet-api", name -> false),
            new ArtifactRule(REACTOR, "reactor-core", name -> false));

    /**
     * What a referenced type says about a component's version. A rule ending in {@code .} matches a package and its
     * subpackages; otherwise it matches the type and its nested types.
     */
    private record ReferenceRule(String type, Component component, VersionRange range) {
        boolean matches(String referenced) {
            return type.endsWith(".")
                    ? referenced.startsWith(type)
                    : referenced.equals(type) || referenced.startsWith(type + "$");
        }
    }

    /**
     * Whole packages that changed namespace. Single types come from the vocabulary's candidates. These are claims
     * written by hand, about other jars' packages too: Framework 6 is built on {@code jakarta.servlet} and 5.3 on
     * {@code javax.servlet}. The validation rules mix "Spring honours this" with "this implies a version": Framework 6
     * reads {@code jakarta.validation} and 5.3 {@code javax.validation}, but code compiled against either Framework may
     * reference either package, so a reference narrows the Framework's version (or, with a Framework jar, warns
     * {@code COMPILED_AGAINST_OTHER_VERSION}) on what the Framework reads rather than on what the code was compiled
     * against. Unlike the vocabulary's rules below, these aren't limited to the component's own packages.
     */
    private static final List<ReferenceRule> PACKAGE_RULES = List.of(
            new ReferenceRule("jakarta.servlet.", SERVLET_API, VersionRange.atLeast("5.0")),
            new ReferenceRule("jakarta.servlet.", SPRING_FRAMEWORK, VersionRange.atLeast("6.0")),
            new ReferenceRule("jakarta.servlet.", SPRING_BOOT, VersionRange.atLeast("3.0")),
            new ReferenceRule("javax.servlet.", SERVLET_API, VersionRange.below("5.0")),
            new ReferenceRule("javax.servlet.", SPRING_FRAMEWORK, VersionRange.below("6.0")),
            new ReferenceRule("javax.servlet.", SPRING_BOOT, VersionRange.below("3.0")),
            new ReferenceRule("jakarta.validation.", SPRING_FRAMEWORK, VersionRange.atLeast("6.0")),
            new ReferenceRule("javax.validation.", SPRING_FRAMEWORK, VersionRange.below("6.0")),
            new ReferenceRule("org.springframework.boot.restclient.", SPRING_BOOT, VersionRange.atLeast("4.0")),
            new ReferenceRule("tools.jackson.databind.", JACKSON3, VersionRange.between("3.0", "4.0")),
            new ReferenceRule("com.fasterxml.jackson.databind.", JACKSON2, VersionRange.between("2.0", "3.0")));

    /**
     * The packages each component's own jars define, ending in {@code .}. Only a type in one of them narrows the
     * component's version: code compiled against it saw that component's jar. A vocabulary range for another jar's
     * type ({@code javax.inject.Inject} for the Framework) says which spellings Spring honours, not which Spring the
     * code was compiled against.
     *
     * <p>Framework's are the packages directly under {@code org/springframework/} in the {@code spring-*} modules'
     * {@code src/main/java} at 5.3.39, 6.2.19 and 7.0.0, together ({@code git ls-tree -r -d <tag>} in the
     * spring-framework repository).
     */
    private static final Map<Component, List<String>> OWNED_PACKAGES = Map.of(
            SPRING_FRAMEWORK, frameworkPackages("aop", "aot", "asm", "beans", "cache", "cglib", "context", "core", "dao", "ejb",
                    "expression", "format", "http", "instrument", "javapoet", "jca", "jdbc", "jms", "jmx", "jndi", "lang", "mail",
                    "messaging", "mock", "objenesis", "orm", "oxm", "r2dbc", "remoting", "resilience", "scheduling", "scripting",
                    "stereotype", "test", "transaction", "ui", "util", "validation", "web"),
            SPRING_BOOT, List.of("org.springframework.boot."),
            SPRING_SECURITY, List.of("org.springframework.security."),
            JACKSON2, List.of("com.fasterxml.jackson.core.", "com.fasterxml.jackson.databind."),
            JACKSON3, List.of("tools.jackson."),
            SERVLET_API, List.of("javax.servlet.", "jakarta.servlet."),
            REACTOR, List.of("reactor."));

    private static List<String> frameworkPackages(String... names) {
        return Arrays.stream(names).map(name -> "org.springframework." + name + ".").toList();
    }

    private static boolean owns(Component component, String binaryName) {
        return OWNED_PACKAGES.getOrDefault(component, List.of()).stream().anyMatch(binaryName::startsWith);
    }

    private static final List<ReferenceRule> REFERENCE_RULES = referenceRules();

    /**
     * A referenced type that a vocabulary candidate expects only in some versions narrows that component's version,
     * when the component's own jars define the type. A name a symbol lists more than once for a component is expected
     * in the union of those ranges, which one rule can't state, so it narrows nothing.
     */
    private static List<ReferenceRule> referenceRules() {
        List<ReferenceRule> rules = new ArrayList<>(PACKAGE_RULES);
        for (Symbol symbol : SpringVocabulary.symbols()) {
            if (symbol instanceof Symbol.TypeSym type) {
                for (Candidate candidate : type.candidates()) {
                    long ranges = type.candidates().stream()
                            .filter(other -> other.name().equals(candidate.name()) && other.component().equals(candidate.component()))
                            .count();
                    if (!candidate.expected().equals(VersionRange.ALL) && ranges == 1 && owns(candidate.component(), candidate.name())) {
                        rules.add(new ReferenceRule(candidate.name(), candidate.component(), candidate.expected()));
                    }
                }
            }
        }
        return List.copyOf(rules);
    }

    private SpringPlatform() {
    }

    public static Platform detect(Input input, TypeReferences references) {
        List<Diagnostic> diagnostics = new ArrayList<>(input.diagnostics());
        Map<Component, Detected> detected = new LinkedHashMap<>();
        fromArtifacts(input, detected, diagnostics);
        fromLauncher(input, detected, diagnostics);
        fromReferences(input, references, detected, diagnostics);
        return new Platform(detected.values(), classPresence(input, references), input.librariesComplete(), diagnostics);
    }

    /** An artifact's name and version, and where they were read. */
    private record Identity(String group, String name, Optional<Version> version, Evidence evidence, ClassSource source) {
        boolean is(String artifact) {
            int colon = artifact.indexOf(':');
            return colon < 0 ? name.equals(artifact) : (group + ":" + name).equals(artifact);
        }
    }

    private static Optional<Identity> identify(ClassSource source) {
        if (source.artifact().isEmpty()) {
            return Optional.empty();
        }
        ArtifactInfo artifact = source.artifact().get();
        Optional<PomCoordinates> pom = artifact.pom();
        if (pom.isPresent()) {
            PomCoordinates coordinates = pom.get();
            return Optional.of(new Identity(coordinates.groupId(), coordinates.artifactId(), Version.tryParse(coordinates.version()),
                    new Evidence(coordinates.coordinates() + " (pom.properties)", Location.resource(source.name(), coordinates.path())),
                    source));
        }
        Optional<String> title = artifact.manifest("Implementation-Title").filter(value -> ARTIFACT_ID.matcher(value).matches());
        Optional<String> manifestVersion = artifact.manifest("Implementation-Version");
        Optional<String> fileName = artifact.nameFromFile();
        if (fileName.isPresent()) {
            Optional<String> version = manifestVersion.or(artifact::versionFromFile);
            String from = manifestVersion.isPresent() ? "Implementation-Version" : "file name";
            Location at = manifestVersion.isPresent()
                    ? Location.resource(source.name(), "META-INF/MANIFEST.MF")
                    : Location.resource(source.name(), "");
            return Optional.of(new Identity("", fileName.get(), version.flatMap(Version::tryParse),
                    new Evidence(fileName.get() + " " + version.orElse("?") + " (" + from + ")", at), source));
        }
        if (title.isPresent()) {
            return Optional.of(new Identity("", title.get(), manifestVersion.flatMap(Version::tryParse),
                    new Evidence(title.get() + " " + manifestVersion.orElse("?") + " (Implementation-Title)",
                            Location.resource(source.name(), "META-INF/MANIFEST.MF")),
                    source));
        }
        return Optional.empty();
    }

    private static void fromArtifacts(Input input, Map<Component, Detected> detected, List<Diagnostic> diagnostics) {
        List<Identity> identities = new ArrayList<>();
        for (ClassSource source : input.sources(Origin.LIBRARY)) {
            identify(source).ifPresent(identities::add);
            servletSpecification(source).ifPresent(spec -> detected.putIfAbsent(SERVLET_API, spec));
        }
        for (ArtifactRule rule : ARTIFACT_RULES) {
            List<Identity> primaries = identities.stream().filter(identity -> identity.is(rule.artifact()) && identity.version().isPresent()).toList();
            if (primaries.isEmpty() || detected.containsKey(rule.component())) {
                continue;
            }
            Identity primary = primaries.getFirst();
            Version version = primary.version().get();
            detected.put(rule.component(), Detected.exactly(rule.component(), version, List.of(primary.evidence())));
            for (Identity other : primaries.subList(1, primaries.size())) {
                diagnostics.add(Diagnostic.warning("DUPLICATE_ARTIFACT",
                        rule.artifact() + " appears more than once; the first on the classpath (" + version + ") wins over " + other.version().get(),
                        other.evidence().at()));
            }
            for (Identity member : identities) {
                if (rule.family().test(member.name()) && member.version().isPresent() && !member.version().get().equals(version)) {
                    diagnostics.add(Diagnostic.warning("MIXED_VERSIONS",
                            member.name() + " " + member.version().get() + " differs from " + rule.artifact() + " " + version,
                            member.evidence().at()));
                }
            }
        }
    }

    /**
     * Servlet containers that embed the API name the specification in a per-package manifest section: Tomcat's
     * {@code tomcat-embed-core} has {@code Name: jakarta/servlet/} with {@code Specification-Version: 6.1}.
     */
    private static Optional<Detected> servletSpecification(ClassSource source) {
        if (source.artifact().isEmpty()) {
            return Optional.empty();
        }
        ArtifactInfo artifact = source.artifact().get();
        for (String section : List.of("jakarta/servlet/", "javax/servlet/")) {
            Optional<Version> version = artifact.manifest(section, "Specification-Version").flatMap(Version::tryParse);
            if (version.isPresent()) {
                return Optional.of(Detected.exactly(SERVLET_API, version.get(), List.of(new Evidence(
                        section + " Specification-Version " + version.get(), Location.resource(source.name(), "META-INF/MANIFEST.MF")))));
            }
        }
        return Optional.empty();
    }

    /** A Boot archive's manifest records the Boot version it was built with. */
    private static void fromLauncher(Input input, Map<Component, Detected> detected, List<Diagnostic> diagnostics) {
        Optional<String> recorded = input.launcherManifest().flatMap(manifest -> Optional.ofNullable(manifest.get("Spring-Boot-Version")));
        if (recorded.isEmpty()) {
            return;
        }
        Optional<Version> version = Version.tryParse(recorded.get());
        if (version.isEmpty()) {
            return;
        }
        Evidence evidence = new Evidence("Spring-Boot-Version " + version.get(), Location.resource("(archive)", "META-INF/MANIFEST.MF"));
        Detected boot = detected.get(SPRING_BOOT);
        if (boot == null) {
            detected.put(SPRING_BOOT, Detected.exactly(SPRING_BOOT, version.get(), List.of(evidence)));
        } else if (boot.version().isPresent() && !boot.version().get().equals(version.get())) {
            diagnostics.add(Diagnostic.warning("MIXED_VERSIONS",
                    "The archive says Spring Boot " + version.get() + " but its spring-boot jar is " + boot.version().get(), evidence.at()));
        } else {
            List<Evidence> evidences = new ArrayList<>(boot.evidence());
            evidences.add(evidence);
            detected.put(SPRING_BOOT, new Detected(SPRING_BOOT, boot.version(), boot.range(), evidences));
        }
    }

    private static void fromReferences(Input input, TypeReferences references, Map<Component, Detected> detected,
            List<Diagnostic> diagnostics) {
        Map<Component, VersionRange> inferred = new TreeMap<>();
        Map<Component, List<Evidence>> because = new TreeMap<>();
        Map<Component, Set<String>> conflicts = new TreeMap<>();
        for (var entry : references.referencingClasses().entrySet()) {
            String type = entry.getKey();
            for (ReferenceRule rule : REFERENCE_RULES) {
                if (!rule.matches(type)) {
                    continue;
                }
                Evidence evidence = new Evidence("references " + type, Location.type(entry.getValue().first()));
                Optional<VersionRange> narrowed = inferred.getOrDefault(rule.component(), VersionRange.ALL).intersect(rule.range());
                if (narrowed.isEmpty()) {
                    conflicts.computeIfAbsent(rule.component(), key -> new java.util.TreeSet<>()).add(rule.type());
                    continue;
                }
                inferred.put(rule.component(), narrowed.get());
                because.computeIfAbsent(rule.component(), key -> new ArrayList<>()).add(evidence);
            }
        }
        conflicts.forEach((component, types) -> diagnostics.add(Diagnostic.warning("CONFLICTING_REFERENCES",
                "Application code references types from different " + component + " generations: " + types, Location.NOWHERE)));
        inferred.forEach((component, range) -> {
            List<Evidence> evidence = firstPerType(because.get(component));
            Detected known = detected.get(component);
            if (known == null) {
                detected.put(component, Detected.within(component, range, evidence));
                diagnostics.add(Diagnostic.info("VERSION_INFERRED",
                        component + " " + range + ", inferred from the types application code references; no " + component + " jar was given",
                        Location.NOWHERE));
            } else if (known.version().isPresent() && !range.contains(known.version().get())) {
                diagnostics.add(Diagnostic.warning("COMPILED_AGAINST_OTHER_VERSION",
                        "Application code references " + component + " " + range + " types, but runs with " + known.version().get(),
                        evidence.getFirst().at()));
            }
        });
    }

    /** One piece of evidence per referenced type keeps output short. */
    private static List<Evidence> firstPerType(List<Evidence> evidence) {
        Map<String, Evidence> byFact = new TreeMap<>();
        evidence.forEach(item -> byFact.merge(item.fact(), item, (a, b) -> a.compareTo(b) <= 0 ? a : b));
        return List.copyOf(byFact.values());
    }

    private static java.util.function.Function<String, Tri> classPresence(Input input, TypeReferences references) {
        Set<String> present = new HashSet<>();
        input.sources().forEach(source -> present.addAll(source.classNames()));
        SortedSet<String> referenced = references.referencedTypes();
        ClassLoader platform = ClassLoader.getPlatformClassLoader();
        return binaryName -> {
            String internalName = binaryName.replace('.', '/');
            if (present.contains(internalName)) {
                return Tri.TRUE;
            }
            if (platform.getResource(internalName + ".class") != null) {
                return Tri.TRUE;
            }
            if (input.librariesComplete()) {
                return Tri.FALSE;
            }
            return referenced.contains(binaryName) ? Tri.TRUE : Tri.UNKNOWN;
        };
    }
}
