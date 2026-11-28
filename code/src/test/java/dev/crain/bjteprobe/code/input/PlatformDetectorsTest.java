package dev.crain.bjteprobe.code.input;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.core.Component;
import dev.crain.bjteprobe.core.Detected;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Platform;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.core.Version;
import java.util.List;
import java.util.Optional;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/**
 * How {@link PlatformDetectors} combines the installed detectors: the first that recognises the input by priority then
 * class name decides, and with none the platform is bare.
 */
class PlatformDetectorsTest {
    private static final Component ALPHA = new Component("alpha");

    /** An input of one application class, {@code app/Main}, whose libraries are complete or not. */
    private static Input input(boolean complete) {
        ClassSource classes = new ClassSource() {
            @Override
            public String name() {
                return "classes";
            }

            @Override
            public Origin origin() {
                return Origin.APPLICATION;
            }

            @Override
            public Optional<ArtifactInfo> artifact() {
                return Optional.empty();
            }

            @Override
            public SortedSet<String> classNames() {
                return new TreeSet<>(List.of("app/Main"));
            }

            @Override
            public Optional<byte[]> classBytes(String internalName) {
                return Optional.empty();
            }

            @Override
            public SortedSet<String> resources() {
                return new TreeSet<>();
            }

            @Override
            public Optional<byte[]> resource(String path) {
                return Optional.empty();
            }
        };
        return new Input() {
            @Override
            public List<ClassSource> sources() {
                return List.of(classes);
            }

            @Override
            public boolean librariesComplete() {
                return complete;
            }

            @Override
            public Optional<SortedMap<String, String>> launcherManifest() {
                return Optional.empty();
            }

            @Override
            public List<Diagnostic> diagnostics() {
                return List.of(Diagnostic.info("FROM_INPUT", "opened", Location.NOWHERE));
            }

            @Override
            public void close() {
            }
        };
    }

    private static final TypeReferences REFERENCES = new TypeReferences() {
        @Override
        public SortedSet<String> referencedTypes() {
            return new TreeSet<>(List.of("lib.Referenced"));
        }

        @Override
        public SortedMap<String, SortedSet<String>> referencingClasses() {
            return new TreeMap<>();
        }
    };

    /** A platform whose only component is alpha at {@code version}. */
    private static Platform platform(String version) {
        return new Platform(List.of(Detected.exactly(ALPHA, Version.parse(version), List.of())), name -> Tri.UNKNOWN, true, List.of());
    }

    static final class Declines implements PlatformDetector {
        @Override
        public Optional<Platform> detect(Input input, TypeReferences references) {
            return Optional.empty();
        }
    }

    static final class First implements PlatformDetector {
        @Override
        public Optional<Platform> detect(Input input, TypeReferences references) {
            return Optional.of(platform("1.0"));
        }
    }

    static final class Second implements PlatformDetector {
        @Override
        public Optional<Platform> detect(Input input, TypeReferences references) {
            return Optional.of(platform("2.0"));
        }
    }

    static final class Urgent implements PlatformDetector {
        @Override
        public Optional<Platform> detect(Input input, TypeReferences references) {
            return Optional.of(platform("3.0"));
        }

        @Override
        public int priority() {
            return 10;
        }
    }

    private static List<String> codes(Platform platform) {
        return platform.diagnostics().stream().map(Diagnostic::code).toList();
    }

    @Test
    void withNoneThePlatformIsBare() {
        for (boolean complete : List.of(true, false)) {
            Platform platform = PlatformDetectors.detect(List.of(), input(complete), REFERENCES);
            assertThat(platform.components()).isEmpty();
            assertThat(platform.librariesComplete()).isEqualTo(complete);
            assertThat(codes(platform)).containsExactly("FROM_INPUT", "NO_PLATFORM");
            assertThat(platform.diagnostics().getLast().message()).startsWith("No platform detector is installed");
            assertThat(platform.classPresent("app.Main")).isEqualTo(Tri.TRUE);
            assertThat(platform.classPresent("java.lang.String")).isEqualTo(Tri.TRUE);
            assertThat(platform.classPresent("lib.Referenced")).isEqualTo(complete ? Tri.FALSE : Tri.TRUE);
            assertThat(platform.classPresent("lib.Other")).isEqualTo(complete ? Tri.FALSE : Tri.UNKNOWN);
            assertThat(platform.in(ALPHA, dev.crain.bjteprobe.core.VersionRange.atLeast("1.0"))).isEqualTo(complete ? Tri.FALSE : Tri.UNKNOWN);
        }
    }

    @Test
    void whenNoneRecognisesTheInputThePlatformIsBareToo() {
        Platform platform = PlatformDetectors.detect(List.of(new Declines()), input(false), REFERENCES);
        assertThat(platform.components()).isEmpty();
        assertThat(platform.diagnostics().getLast().message()).startsWith("No platform detector recognised this input");
    }

    @Test
    void oneDetectorsPlatformIsTakenAsItIs() {
        Platform platform = PlatformDetectors.detect(List.of(new Declines(), new Second()), input(true), REFERENCES);
        assertThat(platform.version(ALPHA)).contains(Version.parse("2.0"));
        assertThat(platform.diagnostics()).isEmpty();
    }

    /** By priority, then class name, whatever order they are found in; the others are named in a diagnostic. */
    @Test
    void withSeveralTheFirstByPriorityThenClassNameDecides() {
        Platform byName = PlatformDetectors.detect(List.of(new Second(), new Declines(), new First()), input(true), REFERENCES);
        assertThat(byName.version(ALPHA)).contains(Version.parse("1.0"));
        assertThat(byName.diagnostics()).singleElement().satisfies(diagnostic -> {
            assertThat(diagnostic.code()).isEqualTo("PLATFORM_DETECTORS");
            assertThat(diagnostic.severity()).isEqualTo(Diagnostic.Severity.INFO);
            assertThat(diagnostic.message()).isEqualTo(First.class.getName() + " detected the platform; " + Second.class.getName()
                    + " also recognised the input and were set aside");
        });
        Platform byPriority = PlatformDetectors.detect(List.of(new First(), new Second(), new Urgent()), input(true), REFERENCES);
        assertThat(byPriority.version(ALPHA)).contains(Version.parse("3.0"));
        assertThat(byPriority.diagnostics().getFirst().message()).contains(First.class.getName() + ", " + Second.class.getName());
    }

    /** This module registers none; spring's is found where spring is on the class path (the cli's LoadedScanTest). */
    @Test
    void installedIsLoadedOnce() {
        assertThat(PlatformDetectors.installed()).isSameAs(PlatformDetectors.installed()).isEmpty();
    }
}
