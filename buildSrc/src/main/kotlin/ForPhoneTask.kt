import org.gradle.api.DefaultTask
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

/**
 * Takes the camera and the microphone out of the manifest of a test app that's for a real device, with `-PforPhone`. What an app doesn't declare, nobody can give it: not Gradle, not `adb install -g`, and no
 * test. GuardedRunner runs no other app there.
 */
abstract class ForPhoneTask : DefaultTask() {
    /** The manifest as it is for emulators */
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val manifest: RegularFileProperty

    /** The one without both */
    @get:OutputFile
    abstract val without: RegularFileProperty

    /** Writes it */
    @TaskAction
    fun remove() {
        val text = manifest.get().asFile.readText()
        val left = text.replace(Regex("""<uses-permission[^>]*android\.permission\.(CAMERA|RECORD_AUDIO)"[^>]*/>"""), "")
        check(!left.contains("android.permission.CAMERA") && !left.contains("android.permission.RECORD_AUDIO")) {
            "They're still in $manifest"
        }
        without.get().asFile.writeText(left)
    }
}
