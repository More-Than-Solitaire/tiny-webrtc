import org.gradle.api.Action
import org.gradle.api.GradleException
import org.gradle.api.Task
import java.io.File
import java.util.Properties
import java.util.concurrent.TimeUnit

/**
 * Has a task that tests on connected devices fail before it installs anything, if one of them is real. Gradle gives an app all its permissions when it installs it, and so the camera and the microphone of
 * somebody's phone. [root] is the project's folder.
 */
class OnlyEmulators(private val root: File) : Action<Task> {
    override fun execute(task: Task) {
        val chosen = System.getenv("ANDROID_SERIAL")
        val real = devices().filter { !it.startsWith("emulator-") && (chosen.isNullOrEmpty() || it == chosen) }
        if (real.isNotEmpty()) {
            throw GradleException(
                "${task.path} would give an app the camera and the microphone of a real device: ${real.joinToString()}. Set " +
                    "ANDROID_SERIAL to an emulator, or run the tests without Gradle, as CONTRIBUTING.md says.",
            )
        }
    }

    /** The serial numbers of all connected devices */
    private fun devices(): List<String> {
        val process = ProcessBuilder(adb(), "devices").redirectErrorStream(true).start()
        val text = process.inputStream.bufferedReader().readText()
        if (!process.waitFor(1, TimeUnit.MINUTES) || process.exitValue() != 0) {
            throw GradleException("adb doesn't say which devices there are: $text")
        }
        return text.lines().map { it.split('\t') }.filter { it.size == 2 }.map { it[0] }
    }

    /** The adb of the SDK that the project is built with */
    private fun adb(): String {
        val local = Properties()
        File(root, "local.properties").takeIf { it.exists() }?.reader()?.use(local::load)
        val sdk = local.getProperty("sdk.dir") ?: System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT") ?: return "adb"
        return File(sdk, "platform-tools/adb").path
    }
}
