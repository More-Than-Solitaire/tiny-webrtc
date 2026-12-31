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
 * Prints what the library adds to release apps that use different parts of it, such as data channels only, or audio and video too. Fails if that's more than [sizes]
 * says, or if one has scripts in it that it can't use.
 */
@UntrackedTask(because = "the sizes should be printed each time")
abstract class SizeTask : DefaultTask() {
    /** The folder with the APK of the app that doesn't use the library */
    @get:InputDirectory
    abstract val without: DirectoryProperty

    /** The folder with the APK of the app that uses data channels only */
    @get:InputDirectory
    abstract val data: DirectoryProperty

    /** The folder with the APK of the app that uses audio and video */
    @get:InputDirectory
    abstract val everything: DirectoryProperty

    /** The folder with the APK of the app that also uses what few calls need, such as codecs and limits */
    @get:InputDirectory
    abstract val chosen: DirectoryProperty

    /** The folder with the APK of the app that uses data channels through tiny-webrtc-compat */
    @get:InputDirectory
    abstract val compat: DirectoryProperty

    /** The folder with the APK of the app that films through tiny-webrtc-compat, without a `VideoProcessor` */
    @get:InputDirectory
    abstract val filmed: DirectoryProperty

    /** The folder with the APK of the app that also encrypts that through tiny-webrtc-compat */
    @get:InputDirectory
    abstract val sealed: DirectoryProperty

    /** The folder with the APK of the app that also encrypts audio and video */
    @get:InputDirectory
    abstract val encrypted: DirectoryProperty

    /** The folder with the APK of the app that uses the engine, with the microphone and the other side's video */
    @get:InputDirectory
    abstract val engine: DirectoryProperty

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
        val apps = mapOf(
            "data" to apk(data),
            "everything" to apk(everything),
            "chosen" to apk(chosen),
            "encrypted" to apk(encrypted),
            "engine" to apk(engine),
            "compat" to apk(compat),
            "filmed" to apk(filmed),
            "sealed" to apk(sealed),
        )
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

        for ((name, own) in SCRIPTS) {
            val code = code(apps.getValue(name))
            // two scripts that are never in the same page can call something the same
            val shared = own.flatMap(::functions).toSet()
            val all = scripts.get().asFile.list().orEmpty().filter { it.endsWith(".js") }.sorted()
            for (script in all) {
                val (found, missing) = functions(script).partition(code::contains)
                // one that another script has as well could be from there
                val foreign = found - shared - (all - script).flatMap(::functions).toSet()
                if (script !in own && foreign.isNotEmpty()) {
                    problems += "An app that uses ${USES[name]} has code of $script in it, which it can't use: ${foreign.joinToString()}"
                }
                // if these weren't found, the check above would never find anything either
                if (script in own && missing.isNotEmpty()) {
                    problems += "An app that uses ${USES[name]} doesn't have these functions of $script: ${missing.joinToString()}"
                }
            }
        }
        for (name in listOf("compat", "filmed", "sealed")) {
            val found = PIXELS.filter(code(apps.getValue(name))::contains)
            if (found.isNotEmpty()) {
                problems +=
                    "An app that uses ${USES[name]} has code for pixels, though it wants none: ${found.joinToString()}"
            }
        }
        check(problems.isEmpty()) { problems.joinToString("\n") }
    }

    /** The APK in [folder] */
    private fun apk(folder: DirectoryProperty): File = folder.get().asFile.listFiles { it: File -> it.extension == "apk" }!!.single()

    /** The start of each function of the page's script [name], as it's in the app, also of those within others */
    private fun functions(name: String): List<String> =
        Regex("""^ *(function \w+\(.*)""", RegexOption.MULTILINE).findAll(scripts.file(name).get().asFile.readText()).map {
            it.groupValues[1]
        }.toList()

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

        /**
         * What the log has of the classes that give an app pixels: Google's that film in its process, for a `VideoProcessor` or a `CapturerObserver` of its own, and `TrackPixels`, for an
         * app that calls `toI420()`, and the renderers that read pixels. Nobody else may have them.
         */
        val PIXELS = listOf("Camera1Session", "Camera2Session", "The web view drew no picture", "Initializing EglRenderer")

        /** What the apps use, by their names in [sizes] */
        val USES = mapOf(
            "data" to "data channels only",
            "everything" to "audio and video",
            "chosen" to "what few calls need too",
            "encrypted" to "audio and video, encrypted",
            "engine" to "the engine, with the microphone and a view",
            "compat" to "data channels only, through tiny-webrtc-compat",
            "filmed" to "audio, video and the camera, through tiny-webrtc-compat",
            "sealed" to "the same, encrypted with a FrameCryptor",
        )

        /** The page's scripts that each of them has; copies.js, shades.js, sharp.js, pulse.js and rule.js are only for iOS */
        val SCRIPTS = run {
            val data = setOf("channels.js", "peer.js")
            val media = data + setOf("media.js", "playing.js", "audio.js", "video.js")
            val engine =
                setOf("channels.js", "clocks.js", "senders.js", "factory.js", "playing.js", "tracks.js", "cameras.js", "lines.js") +
                    "connection.js"
            mapOf(
                "data" to data,
                "everything" to media,
                "chosen" to
                    media + setOf(
                        "outputs.js",
                        "sound.js",
                        "taps.js",
                        "samples.js",
                        "pictures.js",
                        "senders.js",
                        "limits.js",
                        "codecs.js",
                        "support.js",
                        "clocks.js",
                        "tones.js",
                        "layers.js",
                        "servers.js",
                    ),
                "encrypted" to media + setOf("cryptor.js", "covers.js", "encryption.js"),
                "engine" to engine,
                "compat" to engine,
                "filmed" to engine,
                "sealed" to engine + setOf("cryptor.js", "cryptors.js", "covers.js"),
            )
        }
    }
}
