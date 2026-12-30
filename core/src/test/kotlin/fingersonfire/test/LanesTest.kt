package fingersonfire.test

import fingersonfire.chart.Lanes

val lanesTest = suite("lanes") {
    case("low string is leftmost, high string rightmost") {
        same(0, Lanes.of(0)); same(5, Lanes.of(5))
        near(-5.0 / 6, Lanes.centre(0).toDouble(), 1e-6); near(5.0 / 6, Lanes.centre(5).toDouble(), 1e-6)
    }
    case("left-handed mirrors the neck") { same(5, Lanes.of(0, true)); same(0, Lanes.of(5, true)) }
    case("a seventh string has no lane") { fails<IllegalArgumentException> { Lanes.of(6) } }
}
