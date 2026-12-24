package app.egpt.android.phone

/**
 * Pure part of screen control: the screen's tree as a short element list, the arguments of `act`, and the matching of
 * switches for the recipes. The accessibility service only copies the live tree into [UiNode]s and carries out the result.
 */
object ScreenLogic {
    /** One view, copied from the live tree. [bounds]: left, top, right, bottom in screen pixels. */
    data class UiNode(
        val cls: String = "", val text: String = "", val desc: String = "", val resId: String = "",
        val checkable: Boolean = false, val checked: Boolean = false, val enabled: Boolean = true,
        val editable: Boolean = false, val scrollable: Boolean = false, val clickable: Boolean = false,
        val longClickable: Boolean = false, val password: Boolean = false, val visible: Boolean = true,
        val bounds: List<Int> = listOf(0, 0, 0, 0),
        /** Scroll actions the view offers: forward, backward, up, down, left, right. */
        val acts: Set<String> = emptySet(),
        val children: List<UiNode> = emptyList()
    )

    data class Element(
        val id: String, val path: List<Int>, val role: String, val label: String, val state: List<String>,
        val bounds: List<Int>, val resId: String, val checked: Boolean?, val password: Boolean, val fingerprint: String
    ) {
        fun json(): Map<String, Any?> = buildMap<String, Any?> {
            put("id", id); put("role", role)
            if (label.isNotEmpty()) put("text", label)
            if (state.isNotEmpty()) put("state", state)
            put("b", bounds)
        }
    }

    data class Snapshot(val pkg: String, val title: String, val elements: List<Element>, val truncated: Boolean) {
        fun json(): Map<String, Any?> = mapOf(
            "app" to pkg, "title" to title, "elements" to elements.map { it.json() }, "truncated" to truncated,
            "note" to "ids belong to this snapshot; a password field is listed without its content"
        )
    }

    const val MAX_ELEMENTS = 120
    private const val LABEL_MAX = 80

    private fun clean(s: String): String = s.replace(Regex("\\s+"), " ").trim().let { if (it.length > LABEL_MAX) it.take(LABEL_MAX - 1) + "…" else it }

    /** Own text or description; never of a password field. */
    fun ownLabel(n: UiNode): String = if (n.password) "" else clean(n.text.ifBlank { n.desc })

    fun roleOf(n: UiNode): String {
        val c = n.cls
        return when {
            n.password -> "password_field"
            c.contains("Switch") -> "switch"
            c.contains("ToggleButton") -> "toggle"
            c.contains("CheckBox") || c.contains("CheckedTextView") && n.checkable -> "checkbox"
            c.contains("RadioButton") -> "radio"
            c.contains("EditText") || n.editable -> "input"
            c.contains("Button") -> "button"
            c.contains("Spinner") -> "dropdown"
            c.contains("TextView") -> "text"
            c.contains("ImageView") -> "image"
            c.contains("RecyclerView") || c.contains("ListView") || c.contains("ScrollView") || c.contains("ViewPager") -> "list"
            n.checkable -> "toggle"
            else -> "view"
        }
    }

    /** What identifies a view across two reads of the screen: its kind, id, own words and place. */
    fun fingerprint(n: UiNode): String = "${n.cls}|${n.resId}|${ownLabel(n)}|${n.bounds.joinToString(",")}"

    private fun countCheckable(n: UiNode): Int = (if (n.checkable) 1 else 0) + n.children.sumOf { countCheckable(it) }

    private fun labelled(n: UiNode): Boolean = ownLabel(n).isNotEmpty() || n.children.any { labelled(it) }

    private fun texts(n: UiNode, skip: UiNode, out: MutableList<String>) {
        if (n !== skip && n.visible) ownLabel(n).takeIf { it.isNotEmpty() }?.let { out += it }
        n.children.forEach { texts(it, skip, out) }
    }

    /** A switch has often no words of its own: those of its row (the nearest ancestor holding only that switch) stand for it. */
    private fun rowLabel(n: UiNode, ancestors: List<UiNode>): String {
        for (a in ancestors.asReversed().take(3)) {
            if (countCheckable(a) != 1) break
            val t = ArrayList<String>()
            texts(a, n, t)
            if (t.isNotEmpty()) return t.take(3).joinToString(" / ")
        }
        return ""
    }

    private fun stateOf(n: UiNode): List<String> = buildList {
        if (n.checkable) add(if (n.checked) "checked" else "unchecked")
        if (!n.enabled) add("disabled")
        if (n.editable) add("editable")
        if (n.scrollable) add("scrollable")
        if (n.clickable) add("clickable")
        if (n.password) add("password")
    }

    fun snapshot(root: UiNode, pkg: String, title: String, max: Int = MAX_ELEMENTS): Snapshot {
        val out = ArrayList<Element>()
        var cut = false
        fun walk(n: UiNode, path: List<Int>, ancestors: List<UiNode>) {
            if (!n.visible) return
            val w = n.bounds[2] - n.bounds[0]
            val h = n.bounds[3] - n.bounds[1]
            val own = ownLabel(n)
            val label = if (own.isEmpty() && n.checkable && !n.password) rowLabel(n, ancestors) else own
            val keep = w > 0 && h > 0 && (label.isNotEmpty() || n.editable || n.checkable || n.scrollable || (n.clickable && !n.children.any { labelled(it) }))
            if (keep) {
                if (out.size >= max) { cut = true; return }
                out += Element("e${out.size + 1}", path, roleOf(n), label, stateOf(n), n.bounds, n.resId, if (n.checkable) n.checked else null, n.password, fingerprint(n))
            }
            n.children.forEachIndexed { i, c -> walk(c, path + i, ancestors + n) }
        }
        walk(root, emptyList(), emptyList())
        return Snapshot(pkg, clean(title), out, cut)
    }

    private fun norm(s: String) = s.lowercase().replace(Regex("\\s+"), " ").trim().trimEnd('.', ':')

    /** [known] (lowercase) is the label itself, or one of its parts ("Wi-Fi / On", "Wi-Fi, On"). */
    fun labelMatches(label: String, known: String): Boolean {
        val l = norm(label)
        if (l.isEmpty()) return false
        return l == known || l.split(" / ", ", ").any { it.trim() == known }
    }

    sealed class Pick {
        data class One(val e: Element) : Pick()
        object None : Pick()
        data class Many(val list: List<Element>) : Pick()
    }

    /** The one element whose words match one of [labels]; [switchOnly]: among the on/off elements. Several or none: not certain. */
    fun pick(s: Snapshot, labels: List<String>, switchOnly: Boolean): Pick {
        val hits = s.elements.filter { e ->
            !e.password && (!switchOnly || e.checked != null) && labels.any { labelMatches(e.label, it) }
        }
        return when (hits.size) { 0 -> Pick.None; 1 -> Pick.One(hits[0]); else -> Pick.Many(hits) }
    }

    /** `tap {text}`: the exact words, else the one element containing them. */
    fun pickText(s: Snapshot, text: String): Pick {
        val want = norm(text)
        if (want.isEmpty()) return Pick.None
        val live = s.elements.filter { !it.password && it.label.isNotEmpty() }
        val exact = live.filter { norm(it.label) == want }
        val hits = if (exact.isNotEmpty()) exact else live.filter { norm(it.label).contains(want) }
        return when (hits.size) { 0 -> Pick.None; 1 -> Pick.One(hits[0]); else -> Pick.Many(hits) }
    }

    // ---- act ----

    sealed class Sel {
        data class Id(val id: String) : Sel()
        data class Text(val text: String) : Sel()
        data class Xy(val x: Int, val y: Int) : Sel()
    }

    sealed class Act {
        data class Tap(val sel: Sel) : Act()
        data class LongPress(val sel: Sel) : Act()
        data class Type(val id: String, val text: String) : Act()
        data class Swipe(val dir: String) : Act()
        data class Scroll(val dir: String) : Act()
        data class Key(val key: String) : Act()
    }

    val DIRS = listOf("up", "down", "left", "right")
    val KEYS = listOf("back", "home", "recents", "notifications", "quick_settings", "lock")
    val DOS = listOf("tap", "long_press", "type", "swipe", "scroll", "key")
    const val TYPE_MAX = 1000

    private fun intOf(v: Any?): Int? = when (v) { is Int -> v; is Long -> v.toInt(); is Double -> if (v == Math.rint(v)) v.toInt() else null; else -> null }

    private fun selOf(a: Map<String, Any?>): Pair<Sel?, String?> {
        val id = (a["id"] as? String)?.trim().orEmpty()
        val text = (a["text"] as? String)?.trim().orEmpty()
        val x = intOf(a["x"]); val y = intOf(a["y"])
        val given = listOf(id.isNotEmpty(), text.isNotEmpty(), x != null || y != null).count { it }
        if (given != 1) return null to "give exactly one of id, text, or x and y"
        if (id.isNotEmpty()) return Sel.Id(id) to null
        if (text.isNotEmpty()) return Sel.Text(text) to null
        if (x == null || y == null || x < 0 || y < 0 || x > 20000 || y > 20000) return null to "x and y: whole numbers, screen pixels"
        return Sel.Xy(x, y) to null
    }

    fun parseAct(a: Map<String, Any?>): Pair<Act?, String?> {
        val what = (a["do"] as? String)?.trim()?.lowercase().orEmpty()
        return when (what) {
            "tap", "long_press" -> {
                val (sel, err) = selOf(a)
                if (sel == null) null to err else (if (what == "tap") Act.Tap(sel) else Act.LongPress(sel)) to null
            }
            "type" -> {
                val id = (a["id"] as? String)?.trim().orEmpty()
                val text = a["text"] as? String
                when {
                    id.isEmpty() -> null to "type: id of an input element (from screen) is required"
                    text == null -> null to "type: text is required"
                    text.length > TYPE_MAX -> null to "type: at most $TYPE_MAX characters"
                    else -> Act.Type(id, text) to null
                }
            }
            "swipe", "scroll" -> {
                val d = (a["dir"] as? String)?.trim()?.lowercase().orEmpty()
                if (d !in DIRS) null to "$what: dir is one of ${DIRS.joinToString("|")}"
                else (if (what == "swipe") Act.Swipe(d) else Act.Scroll(d)) to null
            }
            "key" -> {
                val k = (a["key"] as? String)?.trim()?.lowercase().orEmpty()
                if (k !in KEYS) null to "key: one of ${KEYS.joinToString("|")}" else Act.Key(k) to null
            }
            else -> null to "do: one of ${DOS.joinToString("|")}"
        }
    }

    /** What the log says about an action: its kind and target, never typed text (only its length). */
    fun logLine(act: Act, pkg: String): String = when (act) {
        is Act.Tap -> "tap in $pkg"
        is Act.LongPress -> "long_press in $pkg"
        is Act.Type -> "type ${act.text.length} characters in $pkg"
        is Act.Swipe -> "swipe ${act.dir} in $pkg"
        is Act.Scroll -> "scroll ${act.dir} in $pkg"
        is Act.Key -> "key ${act.key} in $pkg"
    }

    // ---- scrolling ----

    data class Scroller(val path: List<Int>, val action: String, val known: Boolean, val bounds: List<Int>)

    /** The action of [n] that scrolls towards [dir] (the specific one first), or null. */
    fun scrollAction(n: UiNode, dir: String): String? {
        val generic = if (dir == "down" || dir == "right") "forward" else "backward"
        return listOf(dir, generic).firstOrNull { it in n.acts }
    }

    /** Visible scrollable views, those that offer the action first, then the deepest and smallest first. */
    fun scrollers(root: UiNode, dir: String): List<Scroller> {
        class Hit(val s: Scroller, val depth: Int)
        val hits = ArrayList<Hit>()
        fun walk(n: UiNode, path: List<Int>, depth: Int) {
            if (!n.visible) return
            val area = (n.bounds[2] - n.bounds[0]).toLong() * (n.bounds[3] - n.bounds[1])
            if (n.scrollable && area > 0) {
                val a = scrollAction(n, dir)
                hits += Hit(Scroller(path, a ?: if (dir == "down" || dir == "right") "forward" else "backward", a != null, n.bounds), depth)
            }
            n.children.forEachIndexed { i, c -> walk(c, path + i, depth + 1) }
        }
        walk(root, emptyList(), 0)
        fun area(h: Hit) = (h.s.bounds[2] - h.s.bounds[0]).toLong() * (h.s.bounds[3] - h.s.bounds[1])
        return hits.sortedWith(compareBy<Hit>({ !it.s.known }, { -it.depth }, { area(it) })).map { it.s }
    }

    /** The finger moves against the scroll: scrolling down is a swipe up. */
    fun swipeFor(scrollDir: String): String = when (scrollDir) { "down" -> "up"; "up" -> "down"; "left" -> "right"; else -> "left" }

    /** The same screen twice: app, title, views and switch states. */
    fun sameScreen(a: Snapshot, b: Snapshot): Boolean =
        a.pkg == b.pkg && a.title == b.title && a.elements.map { it.fingerprint to it.checked } == b.elements.map { it.fingerprint to it.checked }

    // ---- recipes ----

    sealed class Step {
        /** A settings page of [PhonePages], or the app [pkg]. */
        data class Open(val page: String? = null, val pkg: String? = null) : Step()
        /** Tap the one element with these words; [optional]: skip when there is none. */
        data class Tap(val labels: List<String>, val optional: Boolean = false) : Step()
        /**
         * The one switch with these words. [main]: on a page whose title is one of them, the one switch with only a state word
         * counts. [search]: swipe up (at most [MAX_SWIPES]) until it is there or the page stops changing.
         */
        data class Switch(val labels: List<String>, val main: Boolean = false, val search: Boolean = false) : Step()
        /** Get to a page whose title holds one of [titles], tapping whichever of [via] is on the screen (the one nearest the page first). */
        data class Reach(val titles: List<String>, val via: List<List<String>>) : Step()
    }

    data class Recipe(val setting: String, val steps: List<Step>)

    const val MAX_SWIPES = 8
    private const val MAX_TRIES = 3

    /** Words are lowercase, English then Spanish. A recipe that finds no single match presses nothing. */
    val RECIPES: List<Recipe> = listOf(
        Recipe("wifi", listOf(Step.Open(page = "wifi"), Step.Switch(listOf("wi-fi", "wifi"), main = true))),
        Recipe("bluetooth", listOf(Step.Open(page = "bluetooth"), Step.Switch(listOf("bluetooth"), main = true))),
        Recipe("location", listOf(Step.Open(page = "location"), Step.Switch(listOf("location", "ubicación", "ubicacion", "localización", "localizacion"), main = true))),
        Recipe("mobile_data", listOf(Step.Open(page = "mobile_data"), Step.Switch(listOf("mobile data", "datos móviles", "datos moviles", "datos de telefonía móvil")))),
        Recipe("airplane", listOf(Step.Open(page = "airplane"), Step.Switch(listOf("airplane mode", "flight mode", "modo avión", "modo avion", "modo de vuelo")))),
        Recipe(
            "camera_location_tags",
            listOf(
                Step.Open(pkg = "com.sec.android.app.camera"),
                Step.Reach(
                    titles = listOf("camera settings", "ajustes de la cámara", "ajustes de cámara", "ajustes de la camara", "configuración de la cámara", "configuración de cámara", "configuracion de la camara"),
                    via = listOf(
                        listOf("quick controls", "controles rápidos", "controles rapidos"),
                        listOf("go to settings", "ir a ajustes", "ir a configuración", "ir a configuracion")
                    )
                ),
                Step.Switch(listOf("location tags", "etiquetas de ubicación", "etiquetas de ubicacion", "etiquetas de localización"), search = true)
            )
        )
    )

    // ---- the main switch of a page ----

    private val STATE_WORDS = setOf("on", "off", "activado", "desactivado", "activada", "desactivada", "encendido", "apagado", "encendida", "apagada", "sí", "si", "no")

    fun isStateWord(label: String) = norm(label) in STATE_WORDS

    /** A page titled with the setting (its title or its first text) whose one switch is named only by a state word. */
    fun pickMain(s: Snapshot, labels: List<String>): Pick {
        val heading = s.elements.take(4).firstOrNull { it.role == "text" }?.label.orEmpty()
        if (labels.none { labelMatches(s.title, it) || labelMatches(heading, it) }) return Pick.None
        val hits = s.elements.filter { !it.password && it.checked != null && isStateWord(it.label) }
        return when (hits.size) { 0 -> Pick.None; 1 -> Pick.One(hits[0]); else -> Pick.Many(hits) }
    }

    fun pickSwitch(s: Snapshot, labels: List<String>, main: Boolean): Pick {
        val p = pick(s, labels, true)
        return if (p is Pick.None && main) pickMain(s, labels) else p
    }

    fun titleIs(s: Snapshot, titles: List<String>): Boolean = norm(s.title).let { t -> titles.any { t.contains(it) } }

    // ---- running a recipe ----

    enum class Press { OK, CHANGED, FAILED }

    /** What a recipe needs of the phone; the accessibility service implements it, a test fakes it. */
    interface Driver {
        val origin: String?
        fun control(): Boolean
        fun excluded(pkg: String): Boolean
        /** Opens the page or app and waits for it. */
        suspend fun open(step: Step.Open): Boolean
        /** The screen once it holds still (bounded). */
        suspend fun look(): Snapshot?
        /** Presses the element of the last look; CHANGED when the screen no longer matches it (nothing was pressed). */
        suspend fun press(e: Element): Press
        suspend fun swipeUp()
    }

    const val SWITCHED = "the user switched app"

    data class RunResult(val ok: Boolean, val before: Boolean?, val after: Boolean?, val pressed: Boolean, val failure: Map<String, Any?>?, val switched: Boolean = false)

    private class Stop(val r: RunResult) : Exception()

    suspend fun run(recipe: Recipe, target: Boolean, d: Driver): RunResult {
        val allowed = HashSet<String>().also { a -> d.origin?.let { a += it } }
        var snap: Snapshot? = null
        var before: Boolean? = null
        var after: Boolean? = null
        var pressed = false
        var tapped = false
        fun fail(i: Int, why: String, found: List<Element> = emptyList(), hide: Boolean = false) =
            Stop(RunResult(false, before, after, pressed, failure(recipe.setting, i + 1, why, if (hide) null else snap, found, pressed || tapped), why == SWITCHED))

        suspend fun see(i: Int): Snapshot {
            if (!d.control()) throw fail(i, "stopped: the switch was turned off")
            val s = d.look() ?: throw fail(i, "no screen content")
            if (s.pkg !in allowed) throw fail(i, SWITCHED, hide = true)
            if (d.excluded(s.pkg)) throw fail(i, "excluded app: ${s.pkg}", hide = true)
            snap = s
            return s
        }

        /** Picks and presses; a screen that changed under the press is looked at again. Null: optional and none there. */
        suspend fun press(i: Int, none: String, optional: Boolean = false, skipIf: Boolean? = null, pickIt: (Snapshot) -> Pick): Pair<Element, Boolean>? {
            repeat(MAX_TRIES) {
                val s = see(i)
                val p = pickIt(s)
                if (p !is Pick.One) {
                    if (optional && p is Pick.None) return null
                    throw fail(i, if (p is Pick.Many) "several elements match; pressed nothing" else none, (p as? Pick.Many)?.list.orEmpty())
                }
                if (skipIf != null && p.e.checked == skipIf) return p.e to false
                when (d.press(p.e)) {
                    Press.OK -> return p.e to true
                    Press.CHANGED -> {}
                    Press.FAILED -> throw fail(i, "could not press ${p.e.id}")
                }
            }
            throw fail(i, "the screen kept changing; pressed nothing")
        }

        try {
            for ((i, step) in recipe.steps.withIndex()) {
                if (!d.control()) throw fail(i, "stopped: the switch was turned off")
                when (step) {
                    is Step.Open -> {
                        if (!d.open(step)) throw fail(i, "could not open the page or app; from the background Android may refuse (a tap on a notification opens it)")
                        val s = d.look() ?: throw fail(i, "no screen content")
                        // From here on only the page opened: back in the starting app means the user went back.
                        allowed.clear()
                        allowed += step.pkg ?: s.pkg
                    }
                    is Step.Tap -> {
                        if (press(i, "no single certain match for ${step.labels.first()}", step.optional) { pick(it, step.labels, false) } != null) tapped = true
                    }
                    is Step.Reach -> {
                        for (n in 0..MAX_TRIES) {
                            val s = see(i)
                            if (titleIs(s, step.titles)) break
                            if (n == MAX_TRIES) throw fail(i, "could not reach the page ${step.titles.first()}")
                            press(i, "no way to the page ${step.titles.first()} on this screen") { sc ->
                                step.via.reversed().firstNotNullOfOrNull { pick(sc, it, false) as? Pick.One } ?: Pick.None
                            }
                            tapped = true
                        }
                    }
                    is Step.Switch -> {
                        var swipes = 0
                        var prev: Snapshot? = null
                        while (true) {
                            val s = see(i)
                            val p = pickSwitch(s, step.labels, step.main)
                            if (p is Pick.Many) throw fail(i, "several switches match; pressed nothing", p.list)
                            if (p is Pick.One) break
                            val end = !step.search || swipes >= MAX_SWIPES || (prev != null && sameScreen(prev, s))
                            if (end) throw fail(i, if (step.search) "no switch with these words after $swipes swipes; pressed nothing" else "no switch with these words; pressed nothing")
                            prev = s
                            d.swipeUp()
                            swipes++
                        }
                        val (e, did) = press(i, "no switch with these words; pressed nothing", skipIf = target) { pickSwitch(it, step.labels, step.main) }!!
                        before = e.checked
                        if (did) {
                            pressed = true
                            val s2 = d.look()
                            snap = s2 ?: snap
                            after = (s2?.let { pickSwitch(it, step.labels, step.main) } as? Pick.One)?.e?.checked
                        } else after = before
                        return RunResult(after == target, before, after, pressed, if (after == target) null else failure(recipe.setting, i + 1, "the switch did not read back as asked", snap, pressed = pressed))
                    }
                }
            }
        } catch (st: Stop) {
            return st.r
        }
        return RunResult(false, before, after, pressed, failure(recipe.setting, recipe.steps.size, "the recipe ended without reading a switch", snap, pressed = pressed || tapped))
    }

    fun recipe(setting: String): Recipe? = RECIPES.firstOrNull { it.setting == setting }

    /** What a failed recipe reports: where it stopped and what was on the screen, so a recipe can be corrected from one report. */
    fun failure(setting: String, step: Int, why: String, s: Snapshot?, found: List<Element> = emptyList(), pressed: Boolean = false): Map<String, Any?> = buildMap<String, Any?> {
        put("setting", setting); put("step", step); put("why", why); put("pressed_nothing", !pressed)
        if (found.isNotEmpty()) put("candidates", found.map { it.json() })
        s?.let { put("screen", it.json()) }
    }
}
