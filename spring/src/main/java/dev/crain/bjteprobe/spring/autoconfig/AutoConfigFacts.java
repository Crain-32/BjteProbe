package dev.crain.bjteprobe.spring.autoconfig;

import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.input.Origin;
import dev.crain.bjteprobe.core.Applicability;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.StableId;
import dev.crain.bjteprobe.core.VersionRange;
import dev.crain.bjteprobe.query.schema.Extraction;
import dev.crain.bjteprobe.query.schema.FactStrategy;
import dev.crain.bjteprobe.query.schema.RelationDef;
import dev.crain.bjteprobe.spring.autoconfig.Registration.Mechanism;
import java.util.List;

/**
 * Auto-configuration registrations. The paths of the two registration files, and the Boot versions that read them,
 * come from the vocabulary ({@code SpringBoot.AUTO_CONFIGURATION_REGISTRATION}), so that fact is written down once.
 */
public final class AutoConfigFacts {
    public static final RelationDef<Registration> REGISTRATION = RelationDef.of("registration", Registration.TYPE);

    /** Boot 2.7 and later: {@code META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports}. */
    public static final FactStrategy IMPORTS_FILE = FactStrategy.of("auto-config.imports-file",
            Applicability.inRange(RegistrationFiles.IMPORTS.component(), RegistrationFiles.IMPORTS.expected()), List.of(REGISTRATION),
            extraction -> RegistrationFiles.imports(extraction.scan().require(CodeIndex.class))
                    .forEach(entry -> add(extraction, entry, Mechanism.IMPORTS_FILE)));

    /** Before Boot 3.0: the {@code EnableAutoConfiguration} key of {@code META-INF/spring.factories}. */
    public static final FactStrategy SPRING_FACTORIES = FactStrategy.of("auto-config.spring-factories",
            Applicability.inRange(RegistrationFiles.FACTORIES.component(), RegistrationFiles.FACTORIES.expected()), List.of(REGISTRATION),
            extraction -> RegistrationFiles.factories(extraction.scan().require(CodeIndex.class))
                    .forEach(entry -> add(extraction, entry, Mechanism.SPRING_FACTORIES)));

    /**
     * Boot 3.0 and later don't read spring.factories for auto-configuration. A class the application registers only
     * there isn't an auto-configuration: it loads only if component scanning happens to find it, and then as an
     * ordinary configuration, without auto-configuration ordering. An {@code IGNORED_REGISTRATION} warning for each
     * of the application's entries says so, and nothing is registered.
     */
    public static final FactStrategy SPRING_FACTORIES_IGNORED = FactStrategy.of("auto-config.spring-factories-ignored",
            Applicability.inRange(RegistrationFiles.FACTORIES.component(),
                    VersionRange.atLeast(RegistrationFiles.FACTORIES.expected().upper().orElseThrow().toString())),
            List.of(REGISTRATION), extraction -> {
                for (RegistrationFiles.Entry entry : RegistrationFiles.factories(extraction.scan().require(CodeIndex.class))) {
                    if (entry.resource().origin() == Origin.APPLICATION) {
                        extraction.diagnose(Diagnostic.warning("IGNORED_REGISTRATION", entry.className()
                                + " is registered in spring.factories, which Spring Boot 3.0 and later don't read for auto-configuration; "
                                + "it loads only if component scanning finds it. List it in " + RegistrationFiles.IMPORTS.name() + " instead",
                                entry.resource().location()));
                    }
                }
            });

    private AutoConfigFacts() {
    }

    /**
     * {@link #onClasspath}'s names per scan: a scan's code index doesn't change, so its registration files are read
     * once. Weak, so a scan no one holds is dropped with its names; a scan is its own identity ({@code Scan.of} doesn't
     * override {@code equals}).
     */
    private static final java.util.Map<dev.crain.bjteprobe.core.Scan, java.util.SortedSet<String>> ON_CLASSPATH =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    /**
     * The binary names of the auto-configurations on {@code scan}'s classpath: every class either registration file
     * lists, the libraries' and the application's, whatever the Boot version (for the checker's
     * {@code UNKNOWN_AUTOCONFIGURATION}). Empty when the scan has no code index. Read once per scan, not on every
     * statement's check, which would re-read every jar's registration files each time.
     */
    public static java.util.SortedSet<String> onClasspath(dev.crain.bjteprobe.core.Scan scan) {
        java.util.SortedSet<String> known = ON_CLASSPATH.get(scan);
        if (known != null) {
            return known;
        }
        java.util.SortedSet<String> read = read(scan);
        java.util.SortedSet<String> raced = ON_CLASSPATH.putIfAbsent(scan, read);
        return raced != null ? raced : read;
    }

    private static java.util.SortedSet<String> read(dev.crain.bjteprobe.core.Scan scan) {
        java.util.SortedSet<String> names = new java.util.TreeSet<>();
        scan.facet(CodeIndex.class).ifPresent(index -> {
            RegistrationFiles.imports(index).forEach(entry -> names.add(entry.className()));
            RegistrationFiles.factories(index).forEach(entry -> names.add(entry.className()));
        });
        return java.util.Collections.unmodifiableSortedSet(names);
    }

    private static void add(Extraction extraction, RegistrationFiles.Entry entry, Mechanism mechanism) {
        extraction.add(REGISTRATION, Fact.of(new Registration(
                StableId.of(extraction.scan(), "registration", mechanism.name(), entry.resource().location().render(), entry.className()),
                entry.className(), mechanism, entry.resource().origin(), entry.resource().location())));
    }
}
