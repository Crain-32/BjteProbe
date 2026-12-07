package dev.crain.bjteprobe.code.input;

import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Platform;
import dev.crain.bjteprobe.core.Tri;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.function.Function;

/**
 * The installed {@link PlatformDetector}s, found once with {@link ServiceLoader}, and how their answers combine.
 *
 * <p>How they combine:
 * <ul>
 *   <li><b>Several detectors:</b> they are asked in order of {@link PlatformDetector#priority()} (highest first), then
 *       class name, and the first that recognises the input decides its platform. The platform says, as an
 *       {@code info} diagnostic {@code PLATFORM_DETECTORS}, which other detectors also recognised it and were set
 *       aside. Deterministic whatever the class path's order, and a second domain can't silently change a scan.</li>
 *   <li><b>None installed, or none recognises the input:</b> a bare platform: no components; a class is present when
 *       the input or the JDK has it, absent when the libraries are complete, else present when application code
 *       refers to it ({@link TypeReferences}) and UNKNOWN otherwise; libraries complete as the
 *       input says; the input's diagnostics plus a warning {@code NO_PLATFORM}. Queries still run, and every answer
 *       that needs a component's version is UNKNOWN or FALSE exactly as the input's completeness says, rather than
 *       the scan failing to load.</li>
 * </ul>
 */
public final class PlatformDetectors {
    private static volatile List<PlatformDetector> installed;

    private PlatformDetectors() {
    }

    /** Every detector on the class path, in the order {@link #detect} asks them; loaded once, thread-safely. */
    public static List<PlatformDetector> installed() {
        List<PlatformDetector> found = installed;
        if (found == null) {
            synchronized (PlatformDetectors.class) {
                found = installed;
                if (found == null) {
                    List<PlatformDetector> loaded = new ArrayList<>();
                    ServiceLoader.load(PlatformDetector.class, PlatformDetector.class.getClassLoader()).forEach(loaded::add);
                    found = ordered(loaded);
                    installed = found;
                }
            }
        }
        return found;
    }

    /** The platform of {@code input}, as the installed detectors find it. */
    public static Platform detect(Input input, TypeReferences references) {
        return detect(installed(), input, references);
    }

    /** The platform of {@code input}, as {@code detectors} find it (in any order: they are ordered here). */
    public static Platform detect(List<PlatformDetector> detectors, Input input, TypeReferences references) {
        Platform chosen = null;
        PlatformDetector winner = null;
        List<String> setAside = new ArrayList<>();
        for (PlatformDetector detector : ordered(detectors)) {
            Optional<Platform> platform = detector.detect(input, references);
            if (platform.isEmpty()) {
                continue;
            }
            if (chosen == null) {
                chosen = platform.get();
                winner = detector;
            } else {
                setAside.add(detector.getClass().getName());
            }
        }
        if (chosen == null) {
            return bare(input, references, detectors.isEmpty()
                    ? "No platform detector is installed, so no component or version was detected"
                    : "No platform detector recognised this input, so no component or version was detected");
        }
        if (setAside.isEmpty()) {
            return chosen;
        }
        List<Diagnostic> diagnostics = new ArrayList<>(chosen.diagnostics());
        diagnostics.add(Diagnostic.info("PLATFORM_DETECTORS", winner.getClass().getName() + " detected the platform; "
                + String.join(", ", setAside) + " also recognised the input and were set aside", Location.NOWHERE));
        return new Platform(chosen.components().values(), chosen::classPresent, chosen.librariesComplete(), diagnostics);
    }

    private static List<PlatformDetector> ordered(List<PlatformDetector> detectors) {
        return detectors.stream().sorted(Comparator.comparingInt(PlatformDetector::priority).reversed()
                .thenComparing(detector -> detector.getClass().getName())).toList();
    }

    /** No components; class presence from the input and the JDK; the input's completeness and diagnostics. */
    static Platform bare(Input input, TypeReferences references, String why) {
        List<Diagnostic> diagnostics = new ArrayList<>(input.diagnostics());
        diagnostics.add(Diagnostic.warning("NO_PLATFORM", why, Location.NOWHERE));
        Set<String> present = new HashSet<>();
        input.sources().forEach(source -> present.addAll(source.classNames()));
        Set<String> referenced = references.referencedTypes();
        boolean complete = input.librariesComplete();
        ClassLoader jdk = ClassLoader.getPlatformClassLoader();
        Function<String, Tri> presence = binaryName -> {
            String internalName = binaryName.replace('.', '/');
            if (present.contains(internalName) || jdk.getResource(internalName + ".class") != null) {
                return Tri.TRUE;
            }
            if (complete) {
                return Tri.FALSE;
            }
            // Application code compiled against it, so it was on the compile classpath.
            return referenced.contains(binaryName) ? Tri.TRUE : Tri.UNKNOWN;
        };
        return new Platform(List.of(), presence, complete, diagnostics);
    }
}
