import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.UntrackedTask
import java.io.File
import java.util.Properties
import java.util.zip.ZipFile

/**
 * Prints what the library adds to a release app that uses data channels only, to one that uses everything but encryption, and to one that uses that too. Fails if
 * that's more than [sizes] says, or if one has scripts in it that it can't use.
 */
@UntrackedTask(because = "the sizes should be printed each time")
abstract class SizeTask : DefaultTask() {
    /** The folder with the APK of the app that doesn't use the library */
    @get:InputDirectory
    abstract val without: DirectoryProperty

    /** The folder with the APK of the app that uses data channels only */
    @get:InputDirectory
    abstract val data: DirectoryProperty

    /** The folder with the APK of the app that uses everything */
    @get:InputDirectory
    abstract val everything: DirectoryProperty

    /** The folder with the APK of the app that uses data channels through tiny-webrtc-compat */
    @get:InputDirectory
    abstract val compat: DirectoryProperty

    /** The folder with the APK of the app that also encrypts audio and video */
    @get:InputDirectory
    abstract val encrypted: DirectoryProperty

    /** The folder with the page's scripts */
    @get:InputDirectory
    abstract val scripts: DirectoryProperty

    /** The file with the size of each, in KB (1000 bytes) */
    @get:Internal
    abstract val sizes: RegularFileProperty

    /** Whether to write the sizes to [sizes] instead of failing */
    @get:Input
    abstract val update: Property<Boolean>

    /** Measures, prints and compares */
    @TaskAction
    fun measure() {
        val apps = mapOf("data" to apk(data), "everything" to apk(everything), "encrypted" to apk(encrypted), "compat" to apk(compat))
        val now = apps.mapValues { (_, app) -> (app.length() - apk(without).length()) / 1000.0 }
        val file = sizes.get().asFile
        if (update.get()) {
            val header = file.readLines().filter { it.startsWith("#") }
            file.writeText((header + now.map { (name, size) -> "$name=${size.text()}" }).joinToString("\n", postfix = "\n"))
        }
        val known = Properties().apply { file.reader().use(::load) }
        val problems = mutableListOf<String>()
        for ((name, size) in now) {
            val before = checkNotNull(known.getProperty(name)?.toDoubleOrNull()) { "${file.name} has no size for $name" }
            logger.lifecycle("The library adds ${size.text()} KB to an app that uses ${USES[name]}; ${file.name} says ${before.text()} KB")
            if (size > before + MARGIN_KB) {
                problems +=
                    "It got ${(size - before).text()} KB larger for an app that uses ${USES[name]}. If that's worth it, run " +
                    "`./gradlew :size:updateSize`, and say in the pull request what it's for."
            }
            if (size < before - MARGIN_KB) logger.lifecycle("That's smaller: `./gradlew :size:updateSize` keeps it that way.")
        }

        val media = listOf("media.js", "audio.js", "video.js").flatMap(::functions)
        val inData = media.filter(code(apps.getValue("data"))::contains)
        if (inData.isNotEmpty()) {
            problems +=
                "An app that uses data channels only has code for audio or video in it: ${inData.joinToString()}"
        }
        val encryption = listOf("cryptor.js", "encryption.js").flatMap(::functions)
        val inEverything = encryption.filter { it in code(apps.getValue("everything")) || it in code(apps.getValue("data")) }
        if (inEverything.isNotEmpty()) {
            problems += "An app that doesn't encrypt has code for that in it: ${inEverything.joinToString()}"
        }
        // what the simple API's scripts call the same doesn't count
        val simple = listOf("peer.js", "media.js", "audio.js", "video.js", "pictures.js", "sound.js", "encryption.js").flatMap(::functions)
        val engine = listOf("factory.js", "tracks.js", "cameras.js", "lines.js", "connection.js").flatMap(::functions) - simple.toSet()
        for (name in listOf("data", "everything", "encrypted")) {
            val inIt = engine.filter(code(apps.getValue(name))::contains)
            if (inIt.isNotEmpty()) problems += "An app that uses ${USES[name]} has code of the engine in it: ${inIt.joinToString()}"
        }
        val lost = engine.filterNot(code(apps.getValue("compat"))::contains)
        if (lost.isNotEmpty()) {
            problems +=
                "An app with tiny-webrtc-compat doesn't have these of the engine's functions: ${lost.joinToString()}"
        }
        // if these weren't found, the checks above would never find anything either
        val missing = (
            functions(
                "channels.js",
            ) + functions("peer.js") + media + encryption
            ).filterNot(code(apps.getValue("encrypted"))::contains)
        if (missing.isNotEmpty()) {
            problems +=
                "An app that encrypts doesn't have these of the page's functions: ${missing.joinToString()}"
        }
        check(problems.isEmpty()) { problems.joinToString("\n") }
    }

    /** The APK in [folder] */
    private fun apk(folder: DirectoryProperty): File = folder.get().asFile.listFiles { it: File -> it.extension == "apk" }!!.single()

    /** The start of each function of the page's script [name], as it's in the app */
    private fun functions(name: String): List<String> =
        Regex("""^function \w+\(""", RegexOption.MULTILINE).findAll(scripts.file(name).get().asFile.readText()).map { it.value }.toList()

    /** All the code in [apk], with its texts, as one text */
    private fun code(apk: File): String = ZipFile(apk).use { zip ->
        zip.entries().asSequence().filter { it.name.endsWith(".dex") }.joinToString("\n") {
            zip.getInputStream(it).readBytes().toString(Charsets.ISO_8859_1)
        }
    }

    /** This number of KB with one decimal */
    private fun Double.text(): String = String.format(java.util.Locale.ROOT, "%.1f", this)

    private companion object {
        /** How much more it can be without anyone deciding so, in KB */
        const val MARGIN_KB = 2.0

        /** What the apps use, by their names in [sizes] */
        val USES = mapOf(
            "data" to "data channels only",
            "everything" to "everything but encryption",
            "encrypted" to "encryption too",
            "compat" to "data channels only, through tiny-webrtc-compat",
        )
    }
}
