package bjteprobe

import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.MapProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.TaskAction
import java.io.File
import java.security.MessageDigest

/**
 * Writes a fixture's manifest: one `key=value` per line, keys sorted, no timestamps.
 * Library entries are `coordinates<TAB>absolute path`, in runtime classpath order.
 * Each source set gets a content fingerprint of its compiled output, so tests that read
 * the manifest rerun when a fixture's code changes even though its paths do not.
 */
@CacheableTask
abstract class FixtureManifestTask : DefaultTask() {
    @get:Input abstract val fixtureName: Property<String>
    @get:Input abstract val bootVersion: Property<String>
    @get:Input abstract val sourceSetNames: ListProperty<String>
    @get:Input abstract val entries: MapProperty<String, String>
    @get:Classpath abstract val classDirectories: ConfigurableFileCollection
    @get:OutputFile abstract val output: RegularFileProperty

    @TaskAction
    fun write() {
        val lines = sortedMapOf<String, String>()
        lines["name"] = fixtureName.get()
        lines["bootVersion"] = bootVersion.get()
        lines["sourceSets"] = sourceSetNames.get().joinToString(",")
        lines.putAll(entries.get())
        for (name in sourceSetNames.get()) {
            val dirs = (lines["sourceSet.$name.classes"] ?: "").split(',').filter { it.isNotEmpty() } +
                listOfNotNull(lines["sourceSet.$name.resources"])
            lines["sourceSet.$name.fingerprint"] = fingerprint(dirs.map(::File))
        }
        val text = buildString {
            append("# BjteProbe fixture manifest, written by FixtureManifestTask\n")
            lines.forEach { (key, value) -> append(key).append('=').append(value).append('\n') }
        }
        output.get().asFile.writeText(text)
    }

    private fun fingerprint(roots: List<File>): String {
        val digest = MessageDigest.getInstance("SHA-256")
        roots.filter { it.isDirectory }.forEach { root ->
            root.walkTopDown().filter { it.isFile }.sortedBy { it.relativeTo(root).invariantSeparatorsPath }.forEach { file ->
                digest.update(file.relativeTo(root).invariantSeparatorsPath.toByteArray())
                digest.update(0)
                digest.update(file.readBytes())
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
