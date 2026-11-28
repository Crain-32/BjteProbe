// bprobe, the command-line tool: one-shot runs of text queries over scans of built applications (docs/cli.md).
// The executable is one file, build/bprobe: a shell header in front of a runnable jar (./gradlew :cli:bprobe).
import java.util.zip.ZipFile
import javax.inject.Inject

plugins {
    id("bjteprobe.java-conventions")
    id("bjteprobe.fixture-consumer")
}

dependencies {
    implementation(project(":spring"))
    implementation(project(":code-classfile"))
    implementation(project(":query"))
    implementation(libs.lanterna)
    testImplementation(project(":testkit"))
    testImplementation(libs.gson)
}

val mainClassName = "dev.crain.bjteprobe.cli.Main"

// Unpacks the runtime jars at execution, without holding the project (configuration cache).
interface InjectedArchives {
    @get:Inject val archives: ArchiveOperations
}

tasks.processResources {
    val version = project.version.toString()
    inputs.property("version", version)
    filesMatching("**/version.properties") {
        expand("version" to version)
    }
}

/**
 * Concatenates every `META-INF/services/<interface>` file on a classpath, in classpath order, into one file per
 * interface under `output/META-INF/services`: a fat jar must list every module's providers, which a first-wins copy
 * would drop. Comments and blank lines are dropped, and a provider listed twice is kept once.
 *
 * The executable's task types live here, in the one build file that uses them. Each holds only its own properties (no
 * script or project reference), so the configuration cache can store it.
 */
@CacheableTask
abstract class MergeServicesTask : DefaultTask() {
    @get:Classpath abstract val classpath: ConfigurableFileCollection
    @get:OutputDirectory abstract val output: DirectoryProperty

    @TaskAction
    fun merge() {
        val merged = sortedMapOf<String, LinkedHashSet<String>>()
        fun add(name: String, text: String) {
            val providers = merged.getOrPut(name) { LinkedHashSet() }
            text.lines().map { it.substringBefore('#').trim() }.filter { it.isNotEmpty() }.forEach { providers.add(it) }
        }
        for (entry in classpath.files) {
            if (entry.isDirectory) {
                File(entry, "META-INF/services").listFiles()?.filter { it.isFile }?.sortedBy { it.name }?.forEach { add(it.name, it.readText()) }
            } else if (entry.isFile) {
                ZipFile(entry).use { zip ->
                    zip.entries().asSequence()
                        .filter { !it.isDirectory && it.name.startsWith("META-INF/services/") && it.name.indexOf('/', "META-INF/services/".length) < 0 }
                        .sortedBy { it.name }
                        .forEach { add(it.name.removePrefix("META-INF/services/"), zip.getInputStream(it).use { input -> input.readBytes().decodeToString() }) }
                }
            }
        }
        val dir = output.get().asFile.resolve("META-INF/services")
        output.get().asFile.deleteRecursively()
        dir.mkdirs()
        merged.forEach { (name, providers) -> File(dir, name).writeText(providers.joinToString("\n", postfix = "\n")) }
    }
}

/**
 * One executable file: a shell header, then a runnable jar. A zip is read from its end, so the file is still a jar
 * (`java -jar file` works), and the header runs it (`./file`).
 */
@CacheableTask
abstract class ExecutableJarTask : DefaultTask() {
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val jar: RegularFileProperty
    @get:Input abstract val header: Property<String>
    @get:OutputFile abstract val output: RegularFileProperty

    @TaskAction
    fun write() {
        val file = output.get().asFile
        file.outputStream().use { out ->
            out.write(header.get().toByteArray())
            jar.get().asFile.inputStream().use { it.copyTo(out) }
        }
        file.setExecutable(true, false)
    }
}

// Every module's META-INF/services files, concatenated: the library domains and spring each register a SchemaProvider
// and a LiveCodeContributor, which a first-wins copy would drop.
val mergeServices = tasks.register<MergeServicesTask>("mergeServices") {
    classpath.from(sourceSets.main.map { it.runtimeClasspath })
    output = layout.buildDirectory.dir("merged-services")
}

/**
 * Trains an AOT cache for the executable: runs it once with `-XX:AOTCacheOutput` on a fixture's `.classpath`, with a
 * `bean`, a `handler` and a `targets(c)` statement, so the classes those load and link are in the cache. `java` is
 * called directly, not through the header: the header would add `-XX:AOTCache`, which is fatal beside
 * `-XX:AOTCacheOutput`. The cache records the executable's path (relative to where it was trained) and its size and
 * time, so it is not stored in Gradle's build cache. Moved together with the executable, times kept, it is still used;
 * beside a changed or different file it isn't (the header passes `-Xlog:aot=off`, so the JVM falls back silently).
 */
@DisableCachingByDefault(because = "the cache names the executable's absolute path and its time; it is only valid beside that file")
abstract class AotCacheTask : DefaultTask() {
    @get:InputFile @get:PathSensitive(PathSensitivity.ABSOLUTE) abstract val executable: RegularFileProperty
    @get:Nested abstract val launcher: Property<JavaLauncher>
    /** The fixtures' manifests; the training scan is the one named [fixture]. */
    @get:InputFiles @get:PathSensitive(PathSensitivity.NAME_ONLY) abstract val manifests: ConfigurableFileCollection
    @get:Input abstract val fixture: Property<String>
    @get:Input abstract val query: Property<String>
    @get:OutputFile abstract val output: RegularFileProperty
    @get:Inject abstract val exec: ExecOperations

    @TaskAction
    fun train() {
        val manifest = manifests.files.map { file -> file to file.readLines() }
            .firstOrNull { (_, lines) -> lines.contains("name=" + fixture.get()) }
            ?: throw GradleException("no fixture manifest named " + fixture.get() + " in " + manifests.files)
        // A .classpath file for its main source set: classes, resources, then each library in classpath order.
        val entries = manifest.second.filter { !it.startsWith("#") && it.contains('=') }.associate { it.substringBefore('=') to it.substringAfter('=') }
        val lines = mutableListOf<String>()
        entries["sourceSet.main.classes"]!!.split(',').filter { it.isNotEmpty() }.forEach { lines.add("classes=$it") }
        lines.add("resources=" + entries.getValue("sourceSet.main.resources"))
        entries.keys.filter { it.startsWith("sourceSet.main.library.") }.sorted().forEach { lines.add("lib=" + entries.getValue(it).substringAfter('\t')) }
        val work = temporaryDir
        val classpath = File(work, fixture.get() + ".classpath")
        classpath.writeText(lines.joinToString("\n", postfix = "\n"))
        val queryFile = File(work, "train.query")
        queryFile.writeText(query.get())
        val cache = output.get().asFile
        cache.delete()
        val log = File(work, "train.log")
        log.outputStream().use { out ->
            val result = exec.exec {
                executable = launcher.get().executablePath.asFile.absolutePath
                args("-XX:AOTCacheOutput=" + cache.absolutePath, "-jar", this@AotCacheTask.executable.get().asFile.absolutePath,
                    "--sources", classpath.absolutePath, "--query-file", queryFile.absolutePath)
                // The JVM trains through JAVA_TOOL_OPTIONS in a child process: the caller's options must not join in.
                environment.remove("JAVA_TOOL_OPTIONS")
                environment.remove("JDK_JAVA_OPTIONS")
                environment.remove("BPROBE_OPTS")
                // The JVM prints its training messages on standard output: they go to the log, with the query's output.
                standardOutput = out
                errorOutput = out
                isIgnoreExitValue = true
            }
            if (result.exitValue != 0 || !cache.isFile) {
                throw GradleException("training the AOT cache failed (exit " + result.exitValue + "); see " + log)
            }
        }
    }
}

// The runnable jar: this module and every runtime dependency, unpacked, with the merged services and no signatures.
val bprobeJar = tasks.register<Jar>("bprobeJar") {
    archiveFileName = "bprobe.jar"
    destinationDirectory = layout.buildDirectory.dir("bprobe-jar")
    manifest {
        attributes("Main-Class" to mainClassName, "Implementation-Title" to "bprobe", "Implementation-Version" to project.version)
    }
    from(mergeServices)
    // The libraries' license texts; THIRD-PARTY.md lists them.
    val thirdParty = isolated.rootProject.projectDirectory.dir("third-party")
    from(thirdParty.dir("lanterna")) { into("META-INF/licenses/lanterna") }
    from(thirdParty.dir("snakeyaml")) { into("META-INF/licenses/snakeyaml") }
    val runtime = configurations.runtimeClasspath
    val archives = objects.newInstance<InjectedArchives>().archives
    from(sourceSets.main.map { it.output }) {
        exclude("META-INF/services/**")
    }
    from(runtime.map { files -> files.map { if (it.isDirectory) it else archives.zipTree(it) } }) {
        exclude("META-INF/services/**", "META-INF/MANIFEST.MF", "META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA", "META-INF/*.EC",
            "META-INF/INDEX.LIST", "**/module-info.class")
    }
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}

// build/bprobe: `./cli/build/bprobe ...` runs it, and `java -jar cli/build/bprobe ...` too. The header uses the AOT
// cache beside the file, `$0.aot`, when there is one and no JVM option the user gives (in BPROBE_OPTS, or in
// JDK_JAVA_OPTIONS / JAVA_TOOL_OPTIONS / _JAVA_OPTIONS, which the JVM reads too) already chooses an AOT or CDS archive
// or class list, turns sharing off, or reads options from a file (@argfile, VMOptionsFile, Flags), which could.
// -Xlog:aot=off keeps a stale cache silent; the JVM then runs without it. It never sets -XX:AOTMode=on.
// Two exec lines rather than a variable, so a path with spaces stays one argument.
val bprobeHeader = """
    #!/bin/sh
    java="${'$'}{JAVA_HOME:+${'$'}JAVA_HOME/bin/}java"
    case " ${'$'}BPROBE_OPTS ${'$'}JDK_JAVA_OPTIONS ${'$'}JAVA_TOOL_OPTIONS ${'$'}_JAVA_OPTIONS " in
    *-XX:AOT* | *-XX:SharedArchiveFile* | *-XX:ArchiveClassesAtExit* | *-Xshare* | *-XX:-UseSharedSpaces* | \
    *-XX:DumpLoadedClassList* | *-XX:SharedClassListFile* | *-XX:VMOptionsFile* | *-XX:Flags=* | *@* ) ;;
    *) [ -f "${'$'}0.aot" ] && exec "${'$'}java" "-XX:AOTCache=${'$'}0.aot" -Xlog:aot=off ${'$'}BPROBE_OPTS -jar "${'$'}0" "${'$'}@" ;;
    esac
    exec "${'$'}java" ${'$'}BPROBE_OPTS -jar "${'$'}0" "${'$'}@"

""".trimIndent()

val bprobe = tasks.register<ExecutableJarTask>("bprobe") {
    description = "Builds the bprobe executable: a shell header in front of the runnable jar."
    group = "build"
    jar = bprobeJar.flatMap { it.archiveFile }
    header = bprobeHeader
    output = layout.buildDirectory.file("bprobe")
}

// build/bprobe.aot: the AOT cache the header uses. `assemble` (so `build`) makes it, and it is redone when the executable
// changes.
val bprobeAot = tasks.register<AotCacheTask>("bprobeAot") {
    description = "Trains build/bprobe.aot, the AOT cache the bprobe executable's header uses."
    group = "build"
    executable = bprobe.flatMap { it.output }
    launcher = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(25) }
    manifests.from(configurations.named("fixtureManifests"))
    fixture = "boot-4.2"
    query = """
        with domain spring {
        from bean b select b.name, b.type
        from handler h select h.method, h.patterns
        from method m, m.calls c select m, targets(c)
        }

    """.trimIndent()
    output = layout.buildDirectory.file("bprobe.aot")
}

tasks.assemble {
    dependsOn(bprobe, bprobeAot)
}

tasks.test {
    // The executable's tests run the built file as a process (with its AOT cache), and check its merged services.
    dependsOn(bprobe, bprobeAot)
    systemProperty("bprobe.executable", layout.buildDirectory.file("bprobe").get().asFile.path)
    systemProperty("bprobe.thirdParty", rootProject.layout.projectDirectory.file("THIRD-PARTY.md").asFile.path)
    inputs.file(rootProject.layout.projectDirectory.file("THIRD-PARTY.md")).withPropertyName("thirdParty").withPathSensitivity(PathSensitivity.NONE)
    systemProperty("bprobe.mergedServices", layout.buildDirectory.dir("merged-services").get().asFile.path)
    // GoldensTest and JsonlGoldensTest: spring's golden queries and their goldens, run through Main.
    val springTests = rootProject.layout.projectDirectory.dir("spring/src/test/resources")
    inputs.dir(springTests.dir("queries")).withPropertyName("springQueries").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.dir(springTests.dir("golden/queries")).withPropertyName("springGoldens").withPathSensitivity(PathSensitivity.RELATIVE)
    systemProperty("bprobe.springQueries", springTests.dir("queries").asFile.path)
    systemProperty("bprobe.springGoldens", springTests.dir("golden/queries").asFile.path)
}
