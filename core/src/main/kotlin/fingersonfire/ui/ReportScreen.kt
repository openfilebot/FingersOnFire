package fingersonfire.ui

import kotlin.math.min

/** What to do about something that somebody else has published: hide it, hide all of theirs, or report it. */
class ReportScreen {
    enum class Wish { BACK, HIDE, HIDE_ALL, REPORT }

    /** [reports] is false when the build has no address for reports. */
    fun draw(ui: Ui, title: String, by: String, reports: Boolean, note: String?, entity: String? = null): Wish? {
        val u = ui.unit
        backdrop(ui)
        var wish: Wish? = if (ui.back) Wish.BACK else null
        if (ui.button("back", "Back", Box(36 * u, 26 * u, 90 * u, 42 * u), Ui.Look.QUIET, size = 16f)) wish = Wish.BACK
        ui.heading("Hide or report", 150 * u, 36 * u, 26f)
        val wide = min(ui.width - 72 * u, 860 * u)
        val b = Box((ui.width - wide) / 2, 110 * u, wide, 470 * u)
        ui.panel(b, Colours.INK, 0.90f, corner = 22f, edge = 0.4f)
        val x = b.x + 48 * u
        val w = b.w - 96 * u
        ui.text(title, x, b.y + 36 * u, 28f, Colours.WHITE, bold = true, most = w)
        val detail = if (entity == null) "published by $by" else "Arkiv ID: $entity"
        ui.text(detail, x, b.y + 78 * u, if (entity == null) 17f else 14f, Colours.PALE, most = w)
        ui.tell("what", "$title, $detail", b)
        fun row(k: Int, id: String, label: String, what: String, to: Wish, usable: Boolean = true) {
            val y = b.y + (126 + k * 104) * u
            if (ui.button(id, label, Box(x, y, 250 * u, 56 * u), usable = usable, size = 17f)) wish = to
            ui.words(what, x + 274 * u, y + 4 * u, w - 274 * u, 15f, Colours.PALE)
        }
        row(0, "hide", "Hide this", "It no longer appears on this device. You can show it again in the settings.", Wish.HIDE)
        row(1, "hide all", "Hide all of theirs", "Nothing from this publisher appears any more, now or later.", Wish.HIDE_ALL)
        row(2, "report", "Report it", if (reports) "Opens a message to the makers of this game with what it is about. Say what is wrong with it: stolen, unlawful, hateful, or made to harm." else "This build has no address for reports.", Wish.REPORT, reports)
        if (note != null) { ui.words(note, b.x, b.bottom + 16 * u, b.w, 17f, Colours.GOLD); ui.tell("note", note, b) }
        ui.settle()
        return wish
    }
}
