package fingersonfire.ui

import kotlin.math.min

/** Shown once, before anything else: what the game is, and a word about its lights. */
class Welcome {
    enum class Wish { START, CALM }

    fun draw(ui: Ui): Wish? {
        val u = ui.unit
        backdrop(ui)
        var wish: Wish? = null
        val b = Box((ui.width - min(ui.width - 60 * u, 860 * u)) / 2, ui.height * 0.14f, min(ui.width - 60 * u, 860 * u), 560 * u)
        ui.panel(b, Colours.INK, 0.90f, corner = 22f)
        ui.panel(b, Colours.WARM, 0.30f, Colours.INK, 0.92f, corner = 22f, edge = 0.6f)
        val x = b.x + 52 * u
        val w = b.w - 104 * u
        ui.title("FINGERSONFIRE", x, b.y + 48 * u, 44f)
        var y = b.y + 122 * u
        y += ui.words(WHAT, x, y, w, 20f, Colours.WHITE) + 22 * u
        ui.heading("About the lights", x, y, 15f, Colours.GOLD)
        y += 32 * u
        y += ui.words(LIGHTS, x, y, w, 17f, Colours.PALE)
        ui.tell("welcome", "$WHAT $LIGHTS", b)
        if (ui.button("start", "Start", Box(b.right - 52 * u - 200 * u, b.bottom - 92 * u, 200 * u, 60 * u), Ui.Look.MAIN, size = 21f)) wish = Wish.START
        if (ui.button("calm", "Start with a calmer picture", Box(x, b.bottom - 92 * u, min(300 * u, w - 220 * u), 60 * u), size = 17f)) wish = Wish.CALM
        ui.settle()
        return wish
    }

    private companion object {
        const val WHAT = "Practise real songs on a real guitar. Notes come down the neck towards you: play each one as it reaches the rings. Plug in the Real Tone Cable, or use the keys 1 to 6 to look around first."
        const val LIGHTS = "This game has moving lights. Large flashes are kept to three a second at most, but some people are sensitive to less. The calmer picture has a still stage and weaker flashes. Stop if you feel unwell, and ask a doctor before playing if flashing lights have ever given you a seizure."
    }
}
