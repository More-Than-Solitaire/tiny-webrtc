package android.util

/** Stands in for Android's class of this name, which only throws where the unit tests run */
object Base64 {
    /** See Android's */
    const val DEFAULT = 0

    /** See Android's */
    const val NO_WRAP = 2

    /** [bytes] as Base64; [flags] have to be [NO_WRAP] */
    @JvmStatic
    fun encodeToString(bytes: ByteArray, flags: Int): String {
        check(flags == NO_WRAP)
        return java.util.Base64.getEncoder().encodeToString(bytes)
    }

    /** The bytes in [text]; [flags] have to be [DEFAULT] */
    @JvmStatic
    fun decode(text: String, flags: Int): ByteArray {
        check(flags == DEFAULT)
        return java.util.Base64.getDecoder().decode(text)
    }
}
