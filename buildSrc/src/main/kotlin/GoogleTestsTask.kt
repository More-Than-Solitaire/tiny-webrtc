import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

/**
 * Copies Google's tests from tiny-webrtc-compat for the published version of Google's library, which is some months older than they are: its observers
 * have two methods without a default, which the copies get, and it hasn't all that PeerConnectionFactoryTest needs, which stays out.
 */
abstract class GoogleTestsTask : DefaultTask() {
    /** The folder with the tests of tiny-webrtc-compat */
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val tests: DirectoryProperty

    /** Where the copies go */
    @get:OutputDirectory
    abstract val output: DirectoryProperty

    /** Copies them */
    @TaskAction
    fun copy() {
        for (path in listOf(
            "org/webrtc/PeerConnectionTest.java",
            "org/webrtc/PeerConnectionEndToEndTest.java",
            "org/mockito/Mockito.java",
        )) {
            val text = tests.file(path).get().asFile.readText()
            val copy = output.file(path).get().asFile
            copy.parentFile.mkdirs()
            copy.writeText(OBSERVER.replace(text) { it.value + METHODS })
        }
    }

    private companion object {
        /** The start of a class that implements the observer of a connection */
        val OBSERVER = Regex("""implements PeerConnection\.Observer\b[^{]*\{""")

        /** The two methods */
        val METHODS =
            listOf("onAddStream", "onRemoveStream").joinToString("") { "\n    @Override public void $it(MediaStream stream) {}" }
    }
}
