package bjteprobe

import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.attributes.Usage
import org.gradle.api.file.FileCollection
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.testing.Test
import org.gradle.process.CommandLineArgumentProvider
import java.io.File

/**
 * Gives a module's tests every fixture in the matrix: the `bjteprobe.fixtures` system
 * property lists the fixtures' manifest files, and the fixtures are compiled before the tests run.
 */
class FixtureConsumerPlugin : Plugin<Project> {
    override fun apply(project: Project) {
        val manifests = project.configurations.resolvable("fixtureManifests") {
            attributes.attribute(Usage.USAGE_ATTRIBUTE, project.objects.named(Usage::class.java, FIXTURE_MANIFEST_USAGE))
        }
        val declared = project.configurations.dependencyScope("fixtures")
        manifests.configure { extendsFrom(declared.get()) }

        val fixturesDir = project.isolated.rootProject.projectDirectory.dir("fixtures").asFile
        fixturesDir.listFiles()
            ?.filter { File(it, "build.gradle.kts").exists() }
            ?.sortedBy { it.name }
            ?.forEach { project.dependencies.add("fixtures", project.dependencies.project(mapOf("path" to ":fixtures:${it.name}"))) }

        project.tasks.withType(Test::class.java).configureEach {
            jvmArgumentProviders.add(FixtureManifests(project.files(manifests)))
        }
    }
}

class FixtureManifests(
    @get:InputFiles @get:PathSensitive(PathSensitivity.NAME_ONLY) val manifests: FileCollection,
) : CommandLineArgumentProvider {
    override fun asArguments(): Iterable<String> =
        listOf("-Dbjteprobe.fixtures=" + manifests.files.sortedBy { it.path }.joinToString(File.pathSeparator) { it.absolutePath })
}
