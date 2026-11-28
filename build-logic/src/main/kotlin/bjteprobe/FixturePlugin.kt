package bjteprobe

import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.component.ProjectComponentIdentifier
import org.gradle.api.attributes.Usage
import org.gradle.api.plugins.JavaLibraryPlugin
import org.gradle.api.plugins.JavaPluginExtension
import org.gradle.api.tasks.SourceSet
import org.gradle.api.tasks.compile.JavaCompile
import org.gradle.jvm.toolchain.JavaLanguageVersion
import org.gradle.jvm.toolchain.JavaToolchainService
import javax.inject.Inject

/** Usage attribute value shared by fixtures (producers) and engine test modules (consumers). */
const val FIXTURE_MANIFEST_USAGE = "bjteprobe-fixture-manifest"

/**
 * A fixture is a small Spring application compiled against one Spring Boot generation and never run.
 * It publishes `build/fixture/manifest.txt`, which tells the engine's tests where its classes,
 * resources and resolved libraries are, and which versions Gradle resolved.
 */
class FixturePlugin : Plugin<Project> {
    override fun apply(project: Project) {
        project.pluginManager.apply(JavaLibraryPlugin::class.java)
        val extension = project.extensions.create("fixture", FixtureExtension::class.java, project)

        val java = project.extensions.getByType(JavaPluginExtension::class.java)
        val toolchains = project.extensions.getByType(JavaToolchainService::class.java)
        java.toolchain.languageVersion.set(JavaLanguageVersion.of(25))

        val manifest = project.tasks.register("fixtureManifest", FixtureManifestTask::class.java) {
            fixtureName.set(project.name)
            bootVersion.set(extension.bootVersion)
            output.set(project.layout.buildDirectory.file("fixture/manifest.txt"))
        }

        // Each fixture declares its source sets, main included, with FixtureExtension.sourceSet.
        extension.onSourceSet { sourceSet, release, parameters ->
            project.tasks.named(sourceSet.compileJavaTaskName, JavaCompile::class.java) {
                javaCompiler.set(toolchains.compilerFor { languageVersion.set(JavaLanguageVersion.of(25)) })
                options.encoding = "UTF-8"
                options.release.set(release)
                // Old --release levels are deprecated in recent javac; that is the point of the fixture.
                options.compilerArgs.add("-Xlint:-options")
                if (parameters) options.compilerArgs.add("-parameters")
            }
            manifest.configure { describe(project, sourceSet, release, parameters) }
        }

        project.configurations.consumable("fixtureManifestElements") {
            attributes.attribute(Usage.USAGE_ATTRIBUTE, project.objects.named(Usage::class.java, FIXTURE_MANIFEST_USAGE))
            outgoing.artifact(manifest.flatMap { it.output })
        }
    }
}

private fun FixtureManifestTask.describe(project: Project, sourceSet: SourceSet, release: Int, parameters: Boolean) {
    val name = sourceSet.name
    sourceSetNames.add(name)
    entries.put("sourceSet.$name.release", release.toString())
    entries.put("sourceSet.$name.parameters", parameters.toString())
    entries.put("sourceSet.$name.classes", project.provider { sourceSet.output.classesDirs.files.joinToString(",") { it.absolutePath } })
    entries.put("sourceSet.$name.resources", project.provider { sourceSet.output.resourcesDir!!.absolutePath })
    classDirectories.from(sourceSet.output)

    val artifacts = project.configurations.named(sourceSet.runtimeClasspathConfigurationName)
        .flatMap { it.incoming.artifacts.resolvedArtifacts }
    entries.putAll(artifacts.map { resolved ->
        resolved.mapIndexed { index, artifact ->
            val coordinates = when (val id = artifact.id.componentIdentifier) {
                is ModuleComponentIdentifier -> "${id.group}:${id.module}:${id.version}"
                is ProjectComponentIdentifier -> "project:${id.projectPath}"
                else -> "local:${artifact.file.name}"
            }
            "sourceSet.$name.library.%03d".format(index) to "$coordinates\t${artifact.file.absolutePath}"
        }.toMap()
    })
}

/** `fixture { boot("2.7.18"); sourceSet("old", release = 8) }` */
abstract class FixtureExtension @Inject constructor(private val project: Project) {
    abstract val bootVersion: org.gradle.api.provider.Property<String>

    private val listeners = mutableListOf<(SourceSet, Int, Boolean) -> Unit>()
    private val declared = mutableMapOf<String, Pair<Int, Boolean>>()

    /** Imports the Spring Boot BOM (as a platform, not the Boot plugin) for every source set. */
    fun boot(version: String) {
        bootVersion.set(version)
        project.dependencies.add("implementation", project.dependencies.platform("org.springframework.boot:spring-boot-dependencies:$version"))
    }

    /**
     * Compiles [name] at `--release [release]`. Source sets other than main see main's dependencies
     * and main's classes, so a scenario can use shared fixture types. A [standalone] source set is an application
     * of its own: it sees neither, only the Boot BOM (so [boot] comes first) and the dependencies the fixture gives
     * its `<name>Implementation` configuration, so its classpath is its own (a WebFlux-only application, where Boot
     * deduces REACTIVE).
     */
    fun sourceSet(name: String, release: Int, parameters: Boolean = true, standalone: Boolean = false) {
        val sourceSets = project.extensions.getByType(JavaPluginExtension::class.java).sourceSets
        val sourceSet = sourceSets.maybeCreate(name)
        require(!declared.containsKey(name)) { "Fixture source set '$name' is declared twice" }
        if (standalone) {
            require(name != SourceSet.MAIN_SOURCE_SET_NAME) { "The main source set can't be standalone" }
            require(bootVersion.isPresent) { "Call boot(..) before declaring the standalone source set '$name'" }
            val bom = "org.springframework.boot:spring-boot-dependencies:${bootVersion.get()}"
            project.dependencies.add(sourceSet.implementationConfigurationName, project.dependencies.platform(bom))
        } else if (name != SourceSet.MAIN_SOURCE_SET_NAME) {
            val main = sourceSets.getByName(SourceSet.MAIN_SOURCE_SET_NAME)
            project.configurations.named(sourceSet.implementationConfigurationName) {
                extendsFrom(project.configurations.getByName(main.implementationConfigurationName))
            }
            project.configurations.named(sourceSet.runtimeOnlyConfigurationName) {
                extendsFrom(project.configurations.getByName(main.runtimeOnlyConfigurationName))
            }
            project.dependencies.add(sourceSet.implementationConfigurationName, main.output)
        }
        declared[name] = release to parameters
        listeners.forEach { it(sourceSet, release, parameters) }
    }

    internal fun onSourceSet(listener: (SourceSet, Int, Boolean) -> Unit) {
        listeners += listener
    }
}
