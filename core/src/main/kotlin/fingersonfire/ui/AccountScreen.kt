package fingersonfire.ui

import kotlin.math.min

/** The player's account: how to connect it, what it brings, and how to leave. */
class AccountScreen {
    sealed interface Wish { object Back : Wish; object Connect : Wish; object Here : Wish; object Leave : Wish }

    /** [code] is a picture of the code to scan while a wallet is awaited, else 0. */
    fun draw(ui: Ui, address: String?, songs: Int, gear: Int, code: Int, waiting: Boolean, note: String?): Wish? {
        val u = ui.unit
        backdrop(ui)
        var wish: Wish? = if (ui.back) Wish.Back else null
        if (ui.button("back", "Back", Box(36 * u, 26 * u, 90 * u, 42 * u), Ui.Look.QUIET, size = 16f)) wish = Wish.Back
        ui.heading("Account", 150 * u, 36 * u, 26f)
        val wide = min(ui.width - 72 * u, 980 * u)
        val b = Box((ui.width - wide) / 2, 100 * u, wide, min(560 * u, ui.height - 200 * u))
        ui.panel(b, Colours.INK, 0.85f, corner = 22f)
        ui.panel(b, Colours.WARM, 0.30f, Colours.INK, 0.92f, corner = 22f, edge = 0.5f)
        val x = b.x + 48 * u
        if (address != null) {
            ui.text("Connected", x, b.y + 44 * u, 16f, Colours.GOOD, bold = true)
            ui.text(address, x, b.y + 72 * u, 30f, Colours.WHITE, bold = true, most = b.w - 96 * u)
            ui.tell("address", "Connected as $address", b)
            val own = "It holds $songs ${if (songs == 1) "song" else "songs"} and $gear ${if (gear == 1) "piece" else "pieces"} of gear for this game."
            ui.words(own, x, b.y + 132 * u, b.w - 96 * u, 20f, Colours.PALE)
            ui.tell("owns", own, b)
            ui.words("When you disconnect, everything of this account leaves the game at once. Your scores stay on this device.", x, b.y + 190 * u, b.w - 96 * u, 16f, Colours.DIM)
            if (ui.button("to songs", "Back to your songs", Box(x, b.bottom - 100 * u, 260 * u, 58 * u), Ui.Look.MAIN, size = 19f)) wish = Wish.Back
            if (ui.button("leave account", "Disconnect", Box(x + 280 * u, b.bottom - 100 * u, 200 * u, 58 * u), size = 18f)) wish = Wish.Leave
        } else if (waiting) {
            val side = min(b.h - 96 * u, 380 * u)
            val pic = Box(b.right - side - 48 * u, b.y + (b.h - side) / 2, side, side)
            if (code > 0) { ui.panel(pic, Colours.WHITE, 1f, corner = 14f); ui.picture(code, pic.inset(6 * u), 4f); ui.tell("code", "A code for your phone's camera", pic) }
            val w = pic.x - x - 40 * u
            ui.text("Scan this with your wallet", x, b.y + 50 * u, 28f, Colours.WHITE, bold = true, most = w)
            val y = ui.words("Open the wallet app on your phone, choose to scan a code, and hold it up to the screen. Then say yes there.", x, b.y + 104 * u, w, 18f, Colours.PALE)
            ui.words("The game can ask your wallet for signatures only. It cannot ask for a payment.", x, b.y + 124 * u + y, w, 15f, Colours.DIM)
            ui.tell("scan", "Scan the code with your wallet app, or open a wallet on this device", b)
            if (ui.button("here", "My wallet is on this device", Box(x, b.bottom - 100 * u, min(w, 300 * u), 58 * u), size = 17f)) wish = Wish.Here
        } else {
            ui.text("Your songs and your gear", x, b.y + 50 * u, 30f, Colours.WHITE, bold = true, most = b.w - 96 * u)
            val y = ui.words("The game reads what your account owns. A song you own is there to play. A model you own can be your stage, your character, your guitar or your notes. What you open is kept on this device, so it plays again without a connection.", x, b.y + 108 * u, b.w - 96 * u, 19f, Colours.PALE)
            ui.words("You can also play without an account: Night Drive is always here.", x, b.y + 128 * u + y, b.w - 96 * u, 16f, Colours.DIM)
            if (ui.button("connect", "Connect your wallet", Box(x, b.bottom - 100 * u, 260 * u, 58 * u), Ui.Look.MAIN, size = 19f)) wish = Wish.Connect
        }
        if (note != null) { ui.words(note, b.x, b.bottom + 18 * u, b.w, 17f, Colours.GOLD); ui.tell("note", note, b) }
        ui.settle()
        return wish
    }
}
