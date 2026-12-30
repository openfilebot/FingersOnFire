package fingersonfire.chart

import kotlin.math.floor

/** A file that is damaged, unsafe or not what it claims to be. The message is fit to show a player. */
class FormatException(message: String, cause: Throwable? = null) : Exception(message, cause)

internal fun bad(message: String): Nothing = throw FormatException(message)

/** Sizes checked before anything is parsed: a crafted file of a few KB can otherwise ask for gigabytes. */
object Limits {
    const val JSON_BYTES = 48 shl 20
    const val JSON_VALUES = 4_000_000
    const val JSON_DEPTH = 64
    const val YAML_BYTES = 1 shl 20
    const val YAML_FLOWS = 5_000
    const val YAML_INDENT = 128
    const val YAML_DEPTH = 32
    const val ZIP_MEMBER = 512L shl 20
    const val PARTS = 64
}

/** A number that remembers how it was written, so a song called 007 keeps its name. */
class RawNumber(private val value: Double, private val raw: String) : Number() {
    override fun toDouble() = value
    override fun toFloat() = value.toFloat()
    override fun toLong() = value.toLong()
    override fun toInt() = value.toInt()
    override fun toShort() = value.toInt().toShort()
    override fun toByte() = value.toInt().toByte()
    override fun toString() = raw
}

// Parsed JSON and YAML are plain Kotlin values. These read them leniently: a wrong type is a missing value.

@Suppress("UNCHECKED_CAST")
fun Any?.obj(): Map<String, Any?> = this as? Map<String, Any?> ?: emptyMap()

fun Any?.list(): List<Any?> = this as? List<*> ?: emptyList()

fun Any?.objects(): List<Map<String, Any?>> = list().filter { it is Map<*, *> }.map { it.obj() }

fun Any?.num(default: Double = 0.0): Double {
    val x = when (this) {
        is Number -> toDouble()
        is String -> trim().toDoubleOrNull()
        is Boolean -> if (this) 1.0 else 0.0
        else -> null
    }
    return if (x != null && x.isFinite()) x else default
}

fun Any?.int(default: Int = 0): Int = num(Double.NaN).let { if (it.isNaN()) default else it.toInt() }

fun Any?.flag(): Boolean = when (this) {
    is Boolean -> this
    is Number -> toDouble() != 0.0
    is String -> trim().lowercase() in setOf("true", "on", "yes", "1")
    is Collection<*> -> isNotEmpty()
    is Map<*, *> -> isNotEmpty()
    else -> false
}

fun Any?.text(): String = when (this) {
    is String -> this
    is RawNumber -> toString()
    is Double -> if (this == floor(this) && this in -1e15..1e15) toLong().toString() else toString()
    is Number, is Boolean -> toString()
    else -> ""
}

/** Puts values into a pattern such as "%d:%02d", the same way whatever language the device speaks. */
fun String.fill(vararg v: Any?): String = String.format(java.util.Locale.ROOT, this, *v)
