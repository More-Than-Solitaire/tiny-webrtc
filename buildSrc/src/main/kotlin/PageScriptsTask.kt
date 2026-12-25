import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

/** Writes `PageScripts.kt`, which has each script as a constant without its comments, indentation and empty lines */
@CacheableTask
abstract class PageScriptsTask : DefaultTask() {
    /** The folder with the scripts, whose names are those of the constants */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val scripts: ConfigurableFileCollection

    /** Where the Kotlin file goes */
    @get:OutputDirectory
    abstract val output: DirectoryProperty

    /** Writes the file */
    @TaskAction
    fun write() {
        val constants =
            scripts.asFileTree.files.sortedBy { it.name }.joinToString("\n") { file ->
                val owner = checkNotNull(OWNERS[file.name]) { "PageScriptsTask doesn't know whose constants ${file.name} uses" }
                val script = file.readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("//") }
                script.forEach { line ->
                    // the first two would change what the script is in Kotlin, and the third would end up in every app
                    check(QUOTES !in line && !line.startsWith("|") && " // " !in line) { "Not possible in ${file.name}: $line" }
                }
                val text = script.joinToString("\n") { line -> CONSTANT.replace(line) { "\${$owner.${it.groupValues[1]}}" } }
                "    /** `${file.name}` */\n    const val ${file.nameWithoutExtension.uppercase()} = $QUOTES$text$QUOTES\n"
            }
        output.file("PageScripts.kt").get().asFile.writeText(
            "package org.morethansolitaire.tinywebrtc\n\n/** The page's scripts, from `src/commonMain/page` */\n" +
                "internal object PageScripts {\n$constants}\n",
        )
    }

    private companion object {
        /** The Kotlin object whose constants each script uses, as `$NAME` */
        val OWNERS = mapOf(
            "channels.js" to "PeerPage",
            "peer.js" to "PeerPage",
            "media.js" to "PeerPage",
            "audio.js" to "PeerPage",
            "sound.js" to "PeerPage",
            "cryptor.js" to "PeerPage",
            "encryption.js" to "PeerPage",
            "video.js" to "VideoScript",
            "pictures.js" to "VideoScript",
        )

        /** A Kotlin constant in a script */
        val CONSTANT = Regex("""\$([A-Z][A-Z_]*)""")

        /** What a Kotlin text of several lines is between */
        val QUOTES = "\"".repeat(3)
    }
}
