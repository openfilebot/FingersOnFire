package fingersonfire.test

import kotlin.system.exitProcess

private val suites = listOf(lanesTest, containersTest, feedpakTest, timeTest, stretchTest, playerTest, pluckTest, noteTest, calibrationTest, cableInputTest, judgeTest, practiceTest, modelTest, effectTest, sessionTest, exploreTest, ownTest, uiTest, toneTest, progressTest, arcadeTest, arcadeGameTest, stringCheckTest, oneWayTest, tunerTest, inTuneTest, elsewhereTest, neckTest, songTest, wireTest, gameTest)

fun main(args: Array<String>) {
    if (args.firstOrNull() == "playbench") return playBench()
    if (args.firstOrNull() == "fftbench") return fftBench()
    if (args.firstOrNull() == "stretch") return stretchTool(args.drop(1))
    if (args.firstOrNull() == "pluck") return pluckTool()
    if (args.firstOrNull() == "note") return noteTool()
    if (args.firstOrNull() == "frame") return frameTool(args.drop(1))
    if (args.firstOrNull() == "effect") { args.drop(1).chunked(3).forEach(::effectTool); return }
    if (args.firstOrNull() == "exploring") return exploreTool()
    if (args.firstOrNull() == "pegs") return pegsTool(args.drop(1))
    if (args.firstOrNull() == "onestring") return oneStringTool(args.drop(1))
    if (args.firstOrNull() == "limits") return limitsTool()
    if (args.firstOrNull() == "soak") return soakTool(args.drop(1))
    if (args.firstOrNull() == "film") return filmTool(args.drop(1))
    if (args.firstOrNull() == "world") return worldTool(args.drop(1))
    if (args.firstOrNull() == "qr") return qrTool(args.drop(1))
    if (args.firstOrNull() == "bass") return bassTool()
    if (args.firstOrNull() == "loose") return looseTool()
    if (args.firstOrNull() == "novelty") return noveltyTool()
    if (args.firstOrNull() == "song") return songTool(args.drop(1))
    if (args.firstOrNull() == "screen") return screenTool(args.drop(1))
    val only = args.firstOrNull()
    var passed = 0
    var failed = 0
    for (s in suites) for ((name, body) in s.cases) {
        val full = "${s.name}: $name"
        if (only != null && only !in full) continue
        try { body(); passed++ } catch (e: Throwable) {
            failed++
            println("FAILED  $full\n        $e")
            e.stackTrace.filter { it.className.startsWith("fingersonfire") }.take(6).forEach { println("          at $it") }
        }
    }
    println("$passed passed, $failed failed")
    if (failed > 0 || passed == 0) exitProcess(1)
}
