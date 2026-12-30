package fingersonfire.test

import kotlin.math.abs

class Suite(val name: String) {
    val cases = mutableListOf<Pair<String, () -> Unit>>()
    fun case(name: String, body: () -> Unit) { cases += name to body }
}

fun suite(name: String, build: Suite.() -> Unit) = Suite(name).apply(build)

fun <T> same(expected: T, actual: T, what: String = "value") {
    if (expected != actual) throw AssertionError("$what: expected <$expected>, got <$actual>")
}

fun near(expected: Double, actual: Double, within: Double, what: String = "value") {
    if (!(abs(expected - actual) <= within)) throw AssertionError("$what: expected $expected +/- $within, got $actual")
}

inline fun <reified E : Throwable> fails(what: String = "call", body: () -> Unit) {
    try { body() } catch (e: Throwable) {
        if (e is E) return
        throw AssertionError("$what: expected ${E::class.simpleName}, got $e", e)
    }
    throw AssertionError("$what: expected ${E::class.simpleName}, nothing was thrown")
}
