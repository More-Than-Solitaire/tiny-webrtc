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
    /** The AAR of tiny-webrtc-compat, or a JAR of Google's library to write one of [lists] from */
    @get:InputFile
    abstract val library: RegularFileProperty

    /** What the classes in [library] need, such as Android's */
    @get:Classpath
    abstract val classpath: ConfigurableFileCollection

    /** The files with the signatures of Google's library, one a line, as each publisher has it */
    @get:Internal
    abstract val lists: ConfigurableFileCollection

    /** The file with those that are missing on purpose, each after a line that starts with `#` and says why */
    @get:Internal
    abstract val missing: RegularFileProperty

    /** The one of [lists] to write from [library] instead of comparing, by its name without the ending */
    @get:Input
    @get:Optional
    abstract val update: Property<String>

    /** Compares or writes */
    @TaskAction
    fun compare() {
        val ours = signatures(library.get().asFile)
        if (update.isPresent) {
            val file = lists.single { it.nameWithoutExtension == update.get() }
            val header = file.takeIf { it.exists() }?.readLines().orEmpty().filter { it.startsWith("#") }
            val lines = ours.flatMap { (type, members) -> listOf(type) + members.map { "  $it" } }
            file.writeText((header + lines).joinToString("\n", postfix = "\n"))
            return
        }
        val theirs = lists.map(::read)
        // of a class that's missing altogether, the class says enough
        val lacks = theirs.flatMap { list ->
            list.flatMap { (type, members) ->
                val here = ours[type]?.map(::called)?.toSet()
                if (here == null) listOf(type) else members.filter { called(it) !in here }
            }
        }.toSet()
        val known = missing.get().asFile.readLines().filterNot { it.startsWith("#") || it.isBlank() }.toSet()
        // an app's own class that implements it wouldn't have these
        val demands = ours.flatMap { (type, members) ->
            members.filter { " abstract " in it && theirs.any { list -> type in list && it !in list.getValue(type) } }
        }
        val problems =
            (lacks - known).map { "Google has it, and it's missing here: $it" } +
                (known - lacks).map { "${missing.get().asFile.name} says that it's missing, and it isn't: $it" } +
                (demands - known).map { "One of Google's versions doesn't have it, and an app would have to implement it: $it" }
        logger.lifecycle(
            "${theirs.joinToString(" and ") { list ->
                "${list.values.sumOf { it.size + 1 }}"
            }} signatures, ${lacks.size} missing on purpose",
        )
        check(problems.isEmpty()) { problems.joinToString("\n") }
    }

    /** The classes in [list] with their members */
    private fun read(list: File): Map<String, Set<String>> {
        val all = mutableMapOf<String, MutableSet<String>>()
        list.readLines().filterNot { it.startsWith("#") }.forEach { line ->
            if (line.startsWith("  ")) all.values.last() += line.trim() else all[line] = mutableSetOf()
        }
        return all
    }

    /** What a call needs to find [member], which is the same whether an app has to implement it or not */
    private fun called(member: String): String = member.replace(" abstract ", " ").replace(" default ", " ")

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
        // one that only this library sees is nothing to an app
        type.genericInterfaces.filterNot {
            it is Class<*> && !isVisible(it)
        }.takeIf { it.isNotEmpty() }?.joinToString(prefix = "implements ") { it.typeName },
    ).joinToString(" ")
}
