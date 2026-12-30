package fingersonfire.scene

/** The colours of a theme, in linear light. String colours are what players know from Rocksmith, low string first. */
class Look(val name: String, val a: FloatArray, val b: FloatArray, val c: FloatArray, val strings: Array<FloatArray> = CLASSIC, val sky: Int = 0) {
    val lanes = FloatArray(18) { strings[it / 3][it % 3] }

    companion object {
        val CLASSIC = arrayOf(floatArrayOf(1f, .06f, .09f), floatArrayOf(1f, .62f, .02f), floatArrayOf(.03f, .42f, 1f), floatArrayOf(1f, .24f, .01f), floatArrayOf(.08f, .9f, .16f), floatArrayOf(.62f, .10f, 1f))
        /** Told apart by brightness and by blue against yellow, for eyes that confuse red and green. */
        val FOR_RED_GREEN = arrayOf(floatArrayOf(.80f, .10f, .02f), floatArrayOf(.95f, .75f, .05f), floatArrayOf(.02f, .18f, .85f), floatArrayOf(1f, .42f, .10f), floatArrayOf(.25f, .72f, 1f), floatArrayOf(.85f, .85f, .90f))

        /** Told apart by red against green, for eyes that confuse blue and yellow. */
        val FOR_BLUE_YELLOW = arrayOf(floatArrayOf(1f, .03f, .06f), floatArrayOf(1f, .45f, .50f), floatArrayOf(.02f, .50f, .52f), floatArrayOf(.70f, .02f, .12f), floatArrayOf(.10f, 1f, .60f), floatArrayOf(.90f, .90f, .90f))
        val PALETTES = listOf(CLASSIC, FOR_RED_GREEN, FOR_BLUE_YELLOW)

        val STORM = Look("Storm Arena", floatArrayOf(.55f, .06f, .42f), floatArrayOf(.10f, .22f, 1f), floatArrayOf(1f, .10f, .46f))

        /** What a stage may ask for behind it. */
        val SKIES = listOf("storm", "ember", "space")
    }
}
