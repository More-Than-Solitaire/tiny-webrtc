import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.UntrackedTask
import java.io.File
import java.lang.reflect.Modifier
import java.net.URLClassLoader
import java.util.zip.ZipFile

/**
 * Compares the public classes and members of tiny-webrtc-compat with those of Google's library, so that an app that was compiled with one runs with the
 * other. Fails if one is missing that [missing] doesn't have, or the other way round.
 */
@UntrackedTask(because = "it takes a second, and what it says should be seen each time")
abstract class SignaturesTask : DefaultTask() {
    /** The AAR of tiny-webrtc-compat, or a JAR of Google's library to write [google] from */
    @get:InputFile
    abstract val library: RegularFileProperty

    /** What the classes in [library] need, such as Android's */
    @get:Classpath
    abstract val classpath: ConfigurableFileCollection

    /** The file with the signatures of Google's library, one a line */
    @get:Internal
    abstract val google: RegularFileProperty

    /** The file with those that are missing on purpose, each after a line that starts with `#` and says why */
    @get:Internal
    abstract val missing: RegularFileProperty

    /** Whether to write [google] from [library] instead of comparing */
    @get:Input
    @get:Optional
    abstract val update: Property<Boolean>

    /** Compares or writes */
    @TaskAction
    fun compare() {
        val ours = signatures(library.get().asFile)
        val file = google.get().asFile
        if (update.getOrElse(false)) {
            val header = file.takeIf { it.exists() }?.readLines().orEmpty().filter { it.startsWith("#") }
            file.writeText(
                (
                    header + ours.flatMap { (type, members) ->
                        listOf(type) + members.map { "  $it" }
                    }
                    ).joinToString("\n", postfix = "\n"),
            )
            return
        }
        val theirs = mutableMapOf<String, MutableSet<String>>()
        file.readLines().filterNot { it.startsWith("#") }.forEach { line ->
            if (line.startsWith("  ")) theirs.values.last() += line.trim() else theirs[line] = mutableSetOf()
        }
        // of a class that's missing altogether, the class says enough
        val lacks = theirs.flatMap { (type, members) -> ours[type]?.let { members - it } ?: listOf(type) }.toSet()
        val known = missing.get().asFile.readLines().filterNot { it.startsWith("#") || it.isBlank() }.toSet()
        // an app's own class that implements it wouldn't have these
        val demands = ours.flatMap { (type, members) ->
            theirs[type]?.let { known -> members.filter { " abstract " in it } - known }.orEmpty()
        }
        val problems =
            (lacks - known).map { "Google has it, and it's missing here: $it" } +
                (known - lacks).map { "${missing.get().asFile.name} says that it's missing, and it isn't: $it" } +
                demands.map { "Google doesn't have it, and an app would have to implement it: $it" }
        logger.lifecycle(
            "${theirs.values.sumOf {
                it.size + 1
            }} signatures of Google's, ${lacks.size} classes and members missing on purpose",
        )
        check(problems.isEmpty()) { problems.joinToString("\n") }
    }

    /** The public classes in [library] and the public and protected members of each, in the order of their names */
    private fun signatures(library: File): Map<String, Set<String>> {
        val jar = if (library.extension == "aar") unpack(library) else library
        URLClassLoader(
            (listOf(jar) + classpath.files).map {
                it.toURI().toURL()
            }.toTypedArray(),
            ClassLoader.getPlatformClassLoader(),
        ).use { loader ->
            val names = ZipFile(jar).use { zip ->
                zip.entries().asSequence().map { it.name }.filter {
                    it.startsWith("org/webrtc/") &&
                        it.endsWith(".class")
                }.toList()
            }
            return names.sorted().map {
                Class.forName(it.removeSuffix(".class").replace('/', '.'), false, loader)
            }.filter(::isVisible).associate { type ->
                val members = type.declaredFields.toList() + type.declaredConstructors + type.declaredMethods
                val texts = members.filter { !it.isSynthetic && isOpen(it.modifiers) }.map { member ->
                    when (member) {
                        is java.lang.reflect.Method -> member.toGenericString()
                        is java.lang.reflect.Constructor<*> -> member.toGenericString()
                        else -> (member as java.lang.reflect.Field).toGenericString()
                    }.replace(Regex("\\b(synchronized|native|final|transient|volatile) (?=.*\\()"), "")
                }
                describe(type) to texts.sorted().toSet()
            }.toSortedMap()
        }
    }

    /** The JAR in [aar], in the task's own folder */
    private fun unpack(aar: File): File = temporaryDir.resolve("classes.jar").also { jar ->
        ZipFile(aar).use { zip -> zip.getInputStream(zip.getEntry("classes.jar")).use { from -> jar.outputStream().use(from::copyTo) } }
    }

    /** Whether apps can use what has these [modifiers] */
    private fun isOpen(modifiers: Int) = Modifier.isPublic(modifiers) || Modifier.isProtected(modifiers)

    /** Whether apps can use [type], which is only so if they can use what it's in */
    private fun isVisible(type: Class<*>): Boolean =
        !type.isSynthetic && !type.isAnonymousClass && !type.isLocalClass && isOpen(type.modifiers) &&
            type.declaringClass?.let(::isVisible) != false

    /** [type] with what it extends and implements */
    private fun describe(type: Class<*>): String = listOfNotNull(
        type.toGenericString(),
        type.genericSuperclass?.typeName?.takeUnless { it == "java.lang.Object" }?.let { "extends $it" },
        type.genericInterfaces.takeIf { it.isNotEmpty() }?.joinToString(prefix = "implements ") { it.typeName },
    ).joinToString(" ")
}
