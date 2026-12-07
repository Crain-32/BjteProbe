// Everything the engine knows about Spring: platform detection, vocabulary, annotation semantics, beans,
// environment, method models and grammars, and the facts and functions queries read. Depends on the neutral code
// model and the query language only, never on a Spring jar.
plugins {
    id("bjteprobe.java-conventions")
    id("bjteprobe.fixture-consumer")
}

dependencies {
    api(project(":code"))
    api(project(":code-query"))
    api(project(":dataflow"))
    api(project(":query"))
    // The library domains spring includes (schema.domain("spring").includes(..)), each a module of its own.
    api(project(":jackson"))
    api(project(":servlet"))
    api(project(":validation"))
    api(project(":jpa"))
    api(project(":spring-data"))
    implementation(libs.snakeyaml)
    testImplementation(project(":code-classfile"))
    testImplementation(project(":testkit"))
}

// The performance harness (docs/performance.md): a source set of its own, which ./gradlew build compiles (check depends
// on it, so a change that breaks it fails the build) but never runs. ./gradlew :spring:perfAudit runs the benchmark and
// prints its tables; -PperfAudit.main=<class> picks another entry point and -PperfAudit.args="..." its options (see
// each class's usage). It measures the fixture matrix, and with -PperfAudit.corpus=<dir> an external corpus too: a
// directory of .classpath files in bprobe's format (classes=, resources= and lib= lines), one scan per file.
val perfAudit: SourceSet = sourceSets.create("perfAudit") {
    compileClasspath += sourceSets.main.get().output
    runtimeClasspath += sourceSets.main.get().output
}
configurations[perfAudit.implementationConfigurationName].extendsFrom(configurations.implementation.get())
configurations[perfAudit.runtimeOnlyConfigurationName].extendsFrom(configurations.runtimeOnly.get())
dependencies {
    perfAudit.implementationConfigurationName(project(":code-classfile"))
    perfAudit.implementationConfigurationName(project(":testkit"))
    // The cli's .classpath reader, for the corpus.
    perfAudit.implementationConfigurationName(project(":cli"))
}
tasks.named("check") {
    dependsOn(tasks.named(perfAudit.classesTaskName))
}

tasks.register<JavaExec>("perfAudit") {
    description = "Measures scans and queries (the performance harness); not part of build."
    group = "verification"
    classpath = perfAudit.runtimeClasspath
    // -PperfAudit.main=dev.crain.bjteprobe.perfaudit.<class> runs another entry point (FeatureShapes, QueryFiles, ...).
    mainClass = providers.gradleProperty("perfAudit.main").getOrElse("dev.crain.bjteprobe.perfaudit.PerfAudit")
    javaLauncher = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(25) }
    // Pinned so runs compare: a fixed heap (no resizing), G1, and the same flags for the cold-run child JVMs.
    jvmArgs("-Xms4g", "-Xmx4g", "-XX:+UseG1GC")
    // -PperfAudit.fixtures=<tree> reads another worktree's fixtures (its built manifests) instead of this one's, so
    // two engines can be compared on the same input when a change touches the fixtures (compare-trees.sh --fixtures-from).
    val fixturesFrom = providers.gradleProperty("perfAudit.fixtures")
    if (fixturesFrom.isPresent) {
        val manifests = fileTree(fixturesFrom.get() + "/fixtures") { include("*/build/fixture/manifest.txt") }
        jvmArgumentProviders.add(bjteprobe.FixtureManifests(manifests))
    } else {
        jvmArgumentProviders.add(bjteprobe.FixtureManifests(files(configurations["fixtureManifests"])))
    }
    // A relative corpus directory is relative to the repository's root, where ./gradlew runs.
    systemProperty("perfaudit.corpus", providers.gradleProperty("perfAudit.corpus").map { rootDir.resolve(it).path }.getOrElse(""))
    systemProperty("perfaudit.out", layout.buildDirectory.dir("perf-audit").get().asFile.path)
    args(providers.gradleProperty("perfAudit.args").getOrElse("").split(" ").filter { it.isNotBlank() })
    outputs.upToDateWhen { false }
}

// Every spring golden again, with the scan primed (Queries.prime, the call-site index a TUI builds in the
// background), first before the query file runs and then beside it on a thread of its own: the answers must be the
// goldens (QueryFile.prime). The classes are those that run a golden query file through QueryFile.run.
val goldenClasses = listOf(
    "AnnotationQueriesTest", "AutoConfigRegistrationsTest", "BeanModelTest", "CodeQueriesTest", "EndpointQueriesTest",
    "EnvironmentTest", "ExamplesTest", "FlowQueriesTest", "GrammarTest", "HandlersTest", "MatcherRequestsTest",
    "MethodSecurityTest", "PathMatchingTest", "ProxiesTest", "ReactiveSecurityTest", "SecurityAuthorityQueriesTest",
    "SecurityDefaultsTest", "SecurityQueriesTest", "ReachesTest", "RoutesTest", "StartupRefusedTest",
)
for ((taskName, mode) in listOf("primedGoldenTest" to "first", "primedBesideGoldenTest" to "beside")) {
    val primed = tasks.register<Test>(taskName) {
        description = "Runs the golden query files with each scan primed ($mode)."
        group = "verification"
        testClassesDirs = sourceSets.test.get().output.classesDirs
        classpath = sourceSets.test.get().runtimeClasspath
        systemProperty("bjteprobe.primeGoldens", mode)
        filter {
            goldenClasses.forEach { includeTestsMatching("*.$it") }
        }
    }
    tasks.named("check") {
        dependsOn(primed)
    }
}

// Cancellation: every spring golden again, each statement cancelled at a check site first (up to three times,
// each attempt carrying on from the state the one before left), then run uncancelled, with the scan primed beside: the
// uncancelled answers must be the goldens (QueryFile.cancelledFirst). CancellationTest's injected cases run here too.
val cancelledGolden = tasks.register<Test>("cancelledGoldenTest") {
    description = "Runs the golden query files with each statement cancelled first."
    group = "verification"
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    systemProperty("bjteprobe.cancellation.inject", "true")
    systemProperty("bjteprobe.cancelGoldens", "true")
    systemProperty("bjteprobe.primeGoldens", "beside")
    filter {
        goldenClasses.forEach { includeTestsMatching("*.$it") }
        includeTestsMatching("*.CancellationTest")
        includeTestsMatching("*.TimeoutTest")
    }
}
tasks.named("check") {
    dependsOn(cancelledGolden)
}
