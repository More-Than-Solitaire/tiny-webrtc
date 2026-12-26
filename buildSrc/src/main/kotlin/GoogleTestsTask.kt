import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

/**
 * Copies Google's tests from tiny-webrtc-compat for the published version of Google's library, which is some months older than they are: its observers
 * have two methods without a default, which the copies get, it hasn't all that PeerConnectionFactoryTest and RtpSenderTest need, which stay out, it tells
 * of the first packet once and not twice, and it ends the app if something is disposed within a callback, so those tests are ignored.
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
        // one that isn't copied any more would still be compiled
        output.get().asFile.deleteRecursively()
        for (path in listOf(
            "org/webrtc/PeerConnectionTest.java",
            "org/webrtc/PeerConnectionEndToEndTest.java",
            "org/webrtc/RtpTransceiverTest.java",
            "org/webrtc/GlRectDrawerTest.java",
            "org/webrtc/SurfaceTextureHelperTest.java",
            "org/mockito/Mockito.java",
        )) {
            val text = tests.file(path).get().asFile.readText()
            val copy = output.file(path).get().asFile
            copy.parentFile.mkdirs()
            val complete = if ("void onAddStream(" in text) text else OBSERVER.replace(text) { it.value + METHODS }
            val older = AGAIN.replace(complete, "$1").replace(PACKETS, "$1 = 1;")
            copy.writeText(NEWER.replace(older) { "  @org.junit.Ignore\n" + it.value })
        }
    }

    private companion object {
        /** The start of a class that implements the observer of a connection */
        val OBSERVER = Regex("""implements PeerConnection\.Observer\b[^{]*\{""")

        /** A test of something that Google fixed after the published version */
        val NEWER = Regex(
            """ {2}@Test\s+@SmallTest\s+public void testDispose(InSdpObserver|InStats|InObserver|TrackIn)Callback""",
        )

        /** The override of the method for packets after a change, which isn't there yet */
        val AGAIN =
            Regex(
                """@Override(\s+// TODO[^\n]*\s+@SuppressWarnings[^\n]*\s+public synchronized void onFirstPacketReceivedAfterReceptiveChange)""",
            )

        /** How often the end-to-end test expects to hear of the first packet */
        val PACKETS = Regex("""(expectedFirst(?:Audio|Video)Packet) = 2;""")

        /** The two methods */
        val METHODS =
            listOf("onAddStream", "onRemoveStream").joinToString("") { "\n    @Override public void $it(MediaStream stream) {}" }
    }
}
