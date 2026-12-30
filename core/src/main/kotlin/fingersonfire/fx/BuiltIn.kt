package fingersonfire.fx

/** The built-in effects, in the form an owned pack has. */
object BuiltIn {
    val all: Map<String, Recipe> by lazy { Recipe.read(JSON.toByteArray()) }

    private const val JSON = """{"effects":{
// ---- a note is hit: one of these, by grade and turn
"sparks":[{"shape":"glow","colour":"white","light":2.4,"life":0.14,"size":[0.8,0.5]},{"shape":"streak","colour":"hot","count":26,"life":[0.25,0.6],"speed":[3,8],"spread":70,"fall":13,"drag":1.5,"size":[0.035,0.02],"long":5,"light":3.2,"depth":1.5}],
"ring":[{"shape":"ring","life":0.38,"size":[0.55,1.5],"light":2.6,"stand":"flat","detail":0.10},{"shape":"ring","colour":"white","life":0.24,"delay":0.05,"size":[0.45,1.1],"light":1.6,"stand":"flat","detail":0.06},{"shape":"glow","life":0.2,"size":[0.9,0.4],"light":1.6}],
"lane-beam":[{"shape":"beam","life":0.42,"size":[0.50,0.12],"long":7,"light":2.0,"high":0,"stand":"upright"},{"shape":"beam","colour":"white","life":0.2,"size":[0.16,0.05],"long":16,"light":2.2,"high":0,"stand":"upright"},{"shape":"glow","life":0.25,"size":[0.9,0.9],"light":1.4,"stand":"flat","high":0.05}],
"shatter":[{"shape":"tile","count":14,"life":[0.35,0.7],"speed":[2.5,5.5],"spread":80,"fall":12,"size":[0.12,0.07],"long":0.8,"spin":620,"light":2.2,"detail":1,"depth":2},{"shape":"glow","colour":"white","life":0.12,"size":[0.7,0.5],"light":2.2}],
"shiver":[{"shape":"line","count":9,"life":[0.25,0.5],"wide":0.22,"size":[0.03,0.02],"long":70,"light":2.6,"stand":"flat","high":0.08,"away":1.5,"flicker":0.8},{"shape":"streak","count":16,"life":[0.2,0.4],"speed":[2,4],"spread":85,"size":[0.03,0.02],"long":7,"light":2.6},{"shape":"glow","colour":"white","life":0.16,"size":[0.6,0.4],"light":2.0}],
"fret-flare":[{"shape":"line","life":0.35,"size":[0.7,1.5],"long":0.06,"light":2.6,"stand":"flat","high":0.1},{"shape":"star","colour":"white","life":0.28,"size":[0.9,0.3],"light":1.9,"high":0.25},{"shape":"glow","life":0.25,"size":[0.8,0.4],"light":1.3}],
"embers":[{"shape":"glow","colour":"ember","count":54,"life":[0.6,1.4],"speed":[1.2,4.2],"spread":55,"fall":-0.8,"drag":1.6,"sway":0.3,"size":[0.085,0.02],"light":4.2,"flicker":0.5,"wide":0.35,"depth":0.6},{"shape":"glow","colour":"hot","life":0.2,"size":[0.9,0.5],"light":2.2}],
"pulse":[{"shape":"glow","life":0.45,"size":[0.6,1.7],"light":1.8,"stand":"flat","high":0.05,"fade":2.2},{"shape":"glow","colour":"white","life":0.16,"size":[0.6,0.8],"light":2.2}],
"glyph":[{"shape":"star","colour":"white","life":0.34,"size":[0.4,1.15],"light":2.0,"high":0.3,"spin":160},{"shape":"star","life":0.42,"size":[0.8,0.3],"light":2.0,"high":0.3,"spin":-220},{"shape":"ring","life":0.3,"size":[0.4,0.85],"light":1.4,"detail":0.05,"high":0.3}],
"curl":[{"shape":"glow","count":26,"life":[0.6,1.2],"speed":[0.9,2.6],"spread":30,"sway":0.7,"size":[0.14,0.5],"light":0.75,"wide":0.2,"fade":1.2},{"shape":"ring","life":0.5,"size":[0.3,0.9],"light":1.6,"detail":0.06,"high":0.4},{"shape":"glow","colour":"white","life":0.16,"size":[0.8,0.5],"light":2.0}],
"kick":[{"shape":"tile","life":0.26,"size":[0.62,0.85],"long":0.8,"light":2.4,"stand":"flat","high":0.12,"detail":1},{"shape":"streak","colour":"white","count":10,"life":[0.15,0.3],"speed":[4,7],"spread":88,"size":[0.03,0.02],"long":6,"light":2.4}],
"ripple":[{"shape":"ring","life":0.55,"size":[0.4,1.6],"light":2.8,"stand":"flat","detail":0.07},{"shape":"ring","life":0.55,"delay":0.08,"size":[0.4,1.6],"light":2.2,"stand":"flat","detail":0.07},{"shape":"ring","life":0.55,"delay":0.16,"size":[0.4,1.6],"light":1.6,"stand":"flat","detail":0.07},{"shape":"glow","life":0.25,"size":[0.6,0.5],"light":1.6}],
// ---- how it was played: added to the hit
"bend":[{"shape":"streak","colour":"hot","count":22,"life":[0.4,0.8],"speed":[4,7],"spread":12,"drag":1.6,"size":[0.06,0.03],"long":8,"light":3.2,"wide":0.25},{"shape":"glow","colour":"ember","count":18,"life":[0.4,0.8],"speed":[1.5,4],"spread":14,"size":[0.26,0.05],"light":1.5,"wide":0.25}],
"slide":[{"shape":"streak","count":26,"life":[0.35,0.8],"away":6,"size":[0.07,0.03],"long":18,"light":3.2,"stand":"flat","high":0.12,"wide":0.3},{"shape":"streak","colour":"white","count":12,"life":[0.2,0.4],"speed":[3,6],"spread":80,"size":[0.03,0.02],"long":7,"light":2.6},{"shape":"glow","colour":"white","life":0.3,"size":[0.5,0.3],"long":4,"light":2.0,"stand":"flat"}],
"hammer":[{"shape":"star","colour":"white","life":0.18,"size":[1.0,0.4],"light":2.6},{"shape":"ring","life":0.22,"size":[0.9,0.4],"light":2.2,"stand":"flat","detail":0.09},{"shape":"streak","colour":"white","count":8,"life":[0.12,0.22],"speed":[5,8],"spread":85,"size":[0.03,0.02],"long":5,"light":2.4}],
"pull":[{"shape":"streak","count":11,"life":[0.25,0.45],"speed":[4,7],"spread":28,"turn":-55,"fall":9,"size":[0.045,0.02],"long":7,"light":2.6},{"shape":"ring","life":0.25,"size":[0.4,0.9],"light":1.5,"detail":0.06}],
"tap":[{"shape":"beam","colour":"ice","life":0.16,"size":[0.10,0.03],"long":40,"light":3.4,"high":0,"stand":"upright","flicker":0.7},{"shape":"beam","colour":"ice","life":0.24,"delay":0.06,"size":[0.07,0.02],"long":54,"light":2.6,"high":0,"stand":"upright","flicker":0.9},{"shape":"star","colour":"white","life":0.3,"size":[1.1,0.3],"light":1.9}],
"bell":[{"shape":"ring","colour":"ice","life":0.7,"size":[0.3,1.15],"light":1.5,"high":0.9,"detail":0.04},{"shape":"ring","colour":"white","life":0.7,"delay":0.12,"size":[0.3,1.15],"light":1.0,"high":0.9,"detail":0.03},{"shape":"star","colour":"ice","count":9,"life":[0.5,1.0],"speed":[0.5,1.4],"spread":80,"high":0.7,"size":[0.18,0.05],"light":2.0,"flicker":0.6}],
"squeal":[{"shape":"streak","colour":"c","count":14,"life":[0.3,0.6],"speed":[6,10],"spread":16,"drag":2,"size":[0.05,0.02],"long":10,"light":3.0},{"shape":"star","colour":"white","life":0.4,"size":[0.5,1.3],"light":2.0,"high":0.5,"spin":400}],
"dust":[{"shape":"glow","colour":"white","count":30,"life":[0.35,0.7],"speed":[1.5,4],"spread":88,"drag":4,"size":[0.14,0.5],"light":0.42,"fade":1.2},{"shape":"tile","colour":"white","life":0.18,"size":[0.55,0.7],"long":0.8,"light":1.8,"stand":"flat","detail":0},{"shape":"streak","count":10,"life":[0.12,0.25],"speed":[3,5],"spread":88,"size":[0.03,0.02],"long":5,"light":2.2}],
"swarm":[{"shape":"star","count":40,"life":[0.4,0.9],"speed":[2,5.5],"spread":100,"drag":2.5,"sway":0.6,"size":[0.20,0.06],"light":3.2,"flicker":0.9,"depth":1},{"shape":"glow","life":0.2,"size":[0.7,0.5],"light":1.8}],
"wave":[{"shape":"ring","count":3,"life":0.65,"delay":[0,0.3],"size":[0.35,1.3],"long":0.5,"light":2.6,"high":0.5,"detail":0.08,"spread":0},{"shape":"glow","count":20,"life":[0.5,0.9],"speed":[1.5,3.5],"spread":24,"sway":1.2,"size":[0.14,0.05],"light":2.6}],
"crack":[{"shape":"streak","colour":"white","count":12,"life":[0.10,0.2],"speed":[8,14],"spread":80,"size":[0.04,0.01],"long":8,"light":3.2},{"shape":"ring","colour":"hot","life":0.18,"size":[0.3,1.3],"light":2.4,"stand":"flat","detail":0.14}],
"fountain":[{"shape":"glow","count":46,"life":[0.5,1.0],"speed":[4.5,8],"spread":22,"fall":13,"size":[0.08,0.03],"light":3.6},{"shape":"glow","colour":"white","life":0.18,"size":[0.8,0.5],"light":2.4}],
// ---- a chord rings: one of these, at its middle
"bar-slam":[{"shape":"line","colour":"white","life":0.3,"size":[1.6,2.3],"long":0.05,"light":2.6,"stand":"flat","high":0.12},{"shape":"streak","colour":"hot","count":34,"life":[0.2,0.5],"speed":[3,8],"spread":88,"wide":1.4,"fall":9,"size":[0.035,0.02],"long":6,"light":3}],
"six-wave":[{"shape":"line","colour":"b","count":3,"life":0.7,"delay":[0,0.18],"size":[2.1,2.1],"long":0.03,"light":2.2,"stand":"flat","high":0.08,"away":9,"spread":0},{"shape":"glow","colour":"b","life":0.35,"size":[1.6,1.9],"long":0.3,"light":1.2,"stand":"flat"}],
"glass":[{"shape":"tile","colour":"ice","count":40,"life":[0.5,1.0],"speed":[2,7],"spread":85,"wide":1.5,"fall":11,"size":[0.14,0.05],"long":1.4,"spin":720,"light":2,"detail":0.6,"depth":2},{"shape":"line","colour":"white","life":0.14,"size":[2,2.2],"long":0.1,"light":2,"stand":"flat"}],
"shock":[{"shape":"ring","colour":"white","life":0.45,"size":[0.6,3.2],"light":2.2,"stand":"flat","detail":0.07},{"shape":"ring","colour":"c","life":0.55,"delay":0.05,"size":[0.6,3.2],"light":1.6,"stand":"flat","detail":0.12}],
"column":[{"shape":"beam","colour":"c","count":3,"life":0.45,"wide":1.1,"size":[0.5,0.2],"long":7,"light":1.5,"high":0,"stand":"upright","spread":0},{"shape":"glow","colour":"c","count":30,"life":[0.4,0.9],"speed":[3,7],"spread":14,"wide":1.3,"size":[0.08,0.03],"light":2.8}],
"sweep":[{"shape":"star","colour":"white","count":16,"life":[0.25,0.45],"delay":[0,0.22],"wide":1.9,"size":[0.4,0.12],"light":2.4,"high":0.25,"spread":0},{"shape":"line","colour":"hot","life":0.35,"size":[1.2,2.2],"long":0.04,"light":2,"stand":"flat"}],
// ---- while a note is held: repeats until it ends
"ribbon-fire":[{"shape":"glow","colour":"ember","count":14,"life":[0.3,0.6],"delay":[0,0.4],"speed":[1.2,3],"spread":24,"wide":0.2,"size":[0.18,0.04],"light":2.2,"flicker":0.5}],
"plasma":[{"shape":"star","colour":"white","count":2,"life":0.4,"delay":[0,0.2],"size":[0.45,0.2],"light":2,"spin":500,"high":0.2},{"shape":"ring","life":0.4,"size":[0.5,0.75],"light":1.4,"stand":"flat","detail":0.08}],
"drips":[{"shape":"streak","colour":"hot","count":14,"life":[0.25,0.5],"delay":[0,0.4],"speed":[2,5],"spread":70,"fall":14,"size":[0.03,0.02],"long":5,"light":3}],
"hum":[{"shape":"glow","life":0.5,"size":[0.45,0.75],"light":1,"stand":"flat","high":0.06},{"shape":"glow","colour":"white","life":0.4,"size":[0.3,0.4],"light":1.4,"high":0.2}],
"release":[{"shape":"streak","count":18,"life":[0.3,0.6],"speed":[2,5],"spread":60,"size":[0.04,0.02],"long":8,"light":2.4},{"shape":"ring","life":0.35,"size":[0.4,1],"light":2,"stand":"flat","detail":0.08}],
// ---- a streak runs hot: each stage adds one, and repeats
"rising-embers":[{"shape":"glow","colour":"ember","count":26,"life":[1.2,2.4],"delay":[0,1.4],"speed":[0.6,1.6],"spread":20,"wide":2.3,"away":7,"sway":0.4,"size":[0.05,0.02],"light":2.2,"flicker":0.5}],
"neck-fire":[{"shape":"glow","colour":"ember","count":34,"life":[0.4,0.8],"delay":[0,0.6],"speed":[0.8,2.2],"spread":18,"size":[0.30,0.05],"light":0.9,"away":12,"wide":0.12,"flicker":0.4}],
"side-flames":[{"shape":"glow","colour":"hot","count":26,"life":[0.35,0.75],"delay":[0,0.5],"speed":[2,4.5],"spread":10,"size":[0.42,0.06],"light":0.8,"away":5,"wide":0.2}],
"runway":[{"shape":"glow","colour":"white","count":6,"life":0.5,"delay":[0,0.5],"size":[0.2,0.12],"light":2,"away":26,"stand":"flat","spread":0}],
"storm":[{"shape":"beam","colour":"ice","count":2,"life":0.14,"delay":[0,1.2],"wide":4.2,"away":20,"size":[0.10,0.04],"long":44,"light":2,"high":0,"stand":"upright","flicker":0.8,"spread":0}],
"meteors":[{"shape":"streak","colour":"hot","count":5,"life":[0.5,0.9],"delay":[0,1.6],"speed":[9,13],"spread":10,"turn":128,"wide":4,"high":4.5,"away":22,"size":[0.07,0.03],"long":14,"light":2.4}],
"aurora":[{"shape":"beam","colour":"b","count":7,"life":[1.2,2.0],"delay":[0,1.2],"wide":5.5,"away":30,"size":[1.2,1.9],"long":4.5,"light":0.34,"high":0,"stand":"upright","spread":0,"sway":0.6}],
"blaze":[{"shape":"star","colour":"hot","count":8,"life":[0.4,0.8],"delay":[0,0.8],"wide":2.2,"size":[0.22,0.05],"light":2,"high":0.15,"spin":200,"spread":0}],
// ---- overdrive
"ignition":[{"shape":"ring","colour":"white","life":0.6,"size":[0.5,4.2],"light":2.6,"stand":"flat","detail":0.08},{"shape":"beam","colour":"c","count":6,"life":0.7,"wide":2.1,"size":[0.45,0.1],"long":9,"light":1.7,"high":0,"stand":"upright","spread":0},{"shape":"streak","colour":"hot","count":60,"life":[0.4,1.0],"speed":[5,12],"spread":85,"wide":1.6,"fall":10,"size":[0.05,0.02],"long":7,"light":3.2}],
"chrome":[{"shape":"line","colour":"white","count":4,"life":1.2,"delay":[0,0.9],"size":[2.1,2.1],"long":0.012,"light":1.4,"stand":"flat","away":18,"spread":0}],
"cage":[{"shape":"beam","colour":"ice","count":4,"life":0.2,"delay":[0,0.5],"wide":2.2,"size":[0.06,0.02],"long":30,"light":2.4,"high":0,"stand":"upright","flicker":0.9,"spread":0}],
"time-ripple":[{"shape":"ring","colour":"c","count":2,"life":0.9,"delay":[0,0.45],"size":[0.6,2.6],"light":1.1,"stand":"flat","detail":0.05,"away":9,"spread":0}],
"warp":[{"shape":"streak","colour":"white","count":34,"life":[0.35,0.7],"delay":[0,0.6],"speed":[7,15],"spread":95,"high":2.2,"wide":0.5,"away":16,"size":[0.03,0.05],"long":14,"light":1.7}],
"roar":[{"shape":"ring","colour":"hot","life":0.35,"size":[0.8,1.9],"light":1.6,"stand":"flat","detail":0.16}],
"cool-down":[{"shape":"glow","colour":"ice","count":40,"life":[0.7,1.5],"speed":[0.6,2],"spread":80,"wide":2.2,"drag":1,"size":[0.08,0.24],"light":0.8}],
// ---- moments of the song
"beat":[{"shape":"line","colour":"c","life":0.3,"size":[2.1,2.1],"long":0.02,"light":1.1,"stand":"flat","high":0.05}],
"bar":[{"shape":"line","colour":"white","life":0.5,"size":[2.1,2.1],"long":0.012,"light":1.3,"stand":"flat","away":11}],
"gate":[{"shape":"ring","colour":"b","count":3,"life":1.1,"delay":[0,0.3],"size":[2.6,3.4],"light":1.5,"high":1.4,"detail":0.05,"away":12,"spread":0},{"shape":"line","colour":"b","life":0.6,"size":[2.2,2.3],"long":0.06,"light":2,"stand":"flat"}],
"spotlight":[{"shape":"beam","colour":"white","count":2,"life":1.6,"wide":3.2,"size":[1.0,1.3],"long":6,"light":0.4,"high":0,"stand":"upright","sway":1.2,"spread":0}],
"tone-shift":[{"shape":"line","colour":"c","count":6,"life":0.7,"delay":[0,0.35],"size":[2.1,2.1],"long":0.015,"light":1.8,"stand":"flat","away":9,"spread":0},{"shape":"glow","colour":"c","count":24,"life":[0.5,1.0],"speed":[1,3],"spread":40,"wide":2.2,"size":[0.08,0.02],"light":2.4}],
"drop":[{"shape":"ring","colour":"white","life":0.7,"size":[0.5,5],"light":2.2,"stand":"flat","detail":0.06},{"shape":"beam","colour":"b","count":8,"life":0.8,"wide":3.4,"away":10,"size":[0.5,0.15],"long":10,"light":1.3,"high":0,"stand":"upright","spread":0}],
"crowd-wave":[{"shape":"glow","colour":"white","count":50,"life":[0.6,1.2],"delay":[0,0.8],"wide":11,"high":2.6,"away":36,"size":[0.10,0.05],"light":2.2,"flicker":0.5,"spread":0}],
"pyro":[{"shape":"glow","colour":"hot","count":44,"life":[0.6,1.1],"delay":[0,0.25],"speed":[6,10],"spread":7,"fall":9,"size":[0.12,0.05],"light":2.6,"wide":0.1},{"shape":"beam","colour":"ember","life":0.5,"size":[0.45,0.25],"long":6,"light":1.6,"high":0,"stand":"upright"}],
"confetti":[{"shape":"tile","colour":"a","count":26,"life":[1.6,2.8],"delay":[0,0.4],"speed":[3,7],"spread":60,"fall":4,"drag":1.4,"wide":3,"high":1.5,"size":[0.09,0.09],"long":0.6,"spin":500,"light":1.6,"detail":1,"sway":0.5},{"shape":"tile","colour":"b","count":26,"life":[1.6,2.8],"delay":[0,0.4],"speed":[3,7],"spread":60,"fall":4,"drag":1.4,"wide":3,"high":1.5,"size":[0.09,0.09],"long":0.6,"spin":-420,"light":1.6,"detail":1,"sway":0.5},{"shape":"tile","colour":"hot","count":26,"life":[1.6,2.8],"delay":[0,0.4],"speed":[3,7],"spread":60,"fall":4,"drag":1.4,"wide":3,"high":1.5,"size":[0.09,0.09],"long":0.6,"spin":360,"light":1.6,"detail":1,"sway":0.5}],
// ---- something went wrong: kept small, so that a slip never costs the next note
"sag":[{"shape":"line","life":0.35,"size":[0.5,0.3],"long":0.08,"light":0.7,"stand":"flat","high":0.05}],
"ash":[{"shape":"tile","colour":"white","count":12,"life":[0.4,0.8],"speed":[0.6,1.8],"spread":70,"fall":6,"size":[0.06,0.03],"spin":300,"light":0.35,"detail":1}],
"crack-line":[{"shape":"streak","colour":"ember","count":5,"life":0.3,"size":[0.04,0.02],"long":9,"light":0.9,"stand":"flat","spin":1,"wide":0.2}],
"red-edge":[{"shape":"glow","colour":"ember","count":10,"life":0.6,"delay":[0,0.2],"away":12,"size":[0.5,0.3],"light":0.5,"stand":"flat","wide":0.1,"spread":0}],
"flicker":[{"shape":"glow","colour":"white","life":0.4,"size":[0.5,0.4],"light":0.4,"stand":"flat","flicker":1}],
// ---- the end
"freeze":[{"shape":"star","colour":"white","life":1.4,"size":[0.6,2.4],"light":2,"high":0.6,"spin":60},{"shape":"ring","colour":"ice","life":1.4,"size":[0.5,3.4],"light":1.4,"high":0.6,"detail":0.03}],
"fireworks":[{"shape":"streak","colour":"hot","count":44,"life":[0.7,1.3],"speed":[4,7],"spread":180,"high":3.6,"away":3,"drag":1.6,"fall":3,"size":[0.05,0.02],"long":6,"light":3},{"shape":"streak","colour":"b","count":44,"life":[0.7,1.3],"delay":0.35,"speed":[4,7],"spread":180,"high":3.0,"wide":3,"away":3,"drag":1.6,"fall":3,"size":[0.05,0.02],"long":6,"light":3},{"shape":"glow","colour":"white","life":0.2,"size":[1.2,0.8],"high":3.6,"light":1.6}],
"forge":[{"shape":"star","colour":"hot","life":1.2,"size":[2.6,0.7],"light":2.2,"high":1.8,"spin":-300},{"shape":"streak","colour":"hot","count":60,"life":[0.5,1.1],"speed":[4,10],"spread":95,"high":1.8,"fall":10,"size":[0.04,0.02],"long":6,"light":3.2}],
"halo":[{"shape":"ring","colour":"hot","count":3,"life":2,"delay":[0,0.5],"size":[1.2,3],"long":0.45,"light":1.6,"high":2.4,"detail":0.05,"spread":0},{"shape":"star","colour":"white","count":24,"life":[0.8,1.8],"wide":2.6,"high":2.2,"speed":[0.3,1],"size":[0.24,0.05],"light":2.4,"flicker":0.7}],
"encore":[{"shape":"beam","colour":"c","count":6,"life":2,"wide":4.5,"away":14,"size":[0.8,1.2],"long":7,"light":0.6,"high":0,"stand":"upright","sway":1.5,"spread":0},{"shape":"glow","colour":"white","count":60,"life":[0.5,1.4],"delay":[0,1],"wide":10,"high":2.4,"away":34,"size":[0.12,0.05],"light":2.2,"spread":0}],
"record":[{"shape":"ring","colour":"white","life":0.8,"size":[0.5,5],"light":2,"high":1.5,"detail":0.04},{"shape":"star","colour":"hot","count":40,"life":[0.7,1.6],"speed":[3,8],"spread":180,"high":1.8,"drag":2,"size":[0.30,0.06],"light":3,"spin":300}]
}}"""
}
