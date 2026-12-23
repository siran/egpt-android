package app.egpt.android.phone

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.accessibility.AccessibilityNodeInfo
import app.egpt.android.notify.NotifyState
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * `screen`, `act` and the settings done on the phone's own pages. Every request goes through [gate]: the switch, the service,
 * a phone that is unlocked, an app that is not excluded. Element ids belong to the last snapshot; if the live view no longer
 * matches it, nothing is touched.
 */
object ScreenControl {
    private val handler = Handler(Looper.getMainLooper())
    private var idle: Runnable? = null
    @Volatile private var last: ScreenLogic.Snapshot? = null
    /** One action or recipe on the screen at a time. */
    private val one = Mutex()

    private const val IDLE_MS = 60_000L
    private const val MAX_NODES = 2500

    /** The Stop button: the switch off, the notification gone, the snapshot forgotten. */
    fun stop(ctx: Context) {
        val app = ctx.applicationContext
        PhonePrefs.setControl(app, false)
        ended(app)
    }

    /** Called by the switch going off (also from Stop all). */
    fun ended(ctx: Context) {
        idle?.let { handler.removeCallbacks(it) }
        idle = null
        last = null
        PhoneNotices.cancel(ctx.applicationContext, PhoneNotices.ID_CONTROL)
    }

    private fun touch(ctx: Context, node: String) {
        val app = ctx.applicationContext
        PhoneNotices.controlling(app, node)
        idle?.let { handler.removeCallbacks(it) }
        val r = Runnable { PhoneNotices.cancel(app, PhoneNotices.ID_CONTROL) }
        idle = r
        handler.postDelayed(r, IDLE_MS)
    }

    // ---- reading the screen ----

    @Suppress("DEPRECATION")
    private fun copy(n: AccessibilityNodeInfo, depth: Int, count: IntArray): ScreenLogic.UiNode {
        count[0]++
        val r = Rect()
        n.getBoundsInScreen(r)
        val kids = ArrayList<ScreenLogic.UiNode>()
        if (depth < 40) for (i in 0 until n.childCount) {
            if (count[0] >= MAX_NODES) break
            // A missing child keeps its place, so a path of indices still leads to the same view.
            val c = n.getChild(i)
            if (c == null) { kids += ScreenLogic.UiNode(visible = false); continue }
            try { kids += copy(c, depth + 1, count) } finally { c.recycle() }
        }
        val pw = n.isPassword
        return ScreenLogic.UiNode(
            cls = n.className?.toString().orEmpty(),
            text = if (pw) "" else n.text?.toString().orEmpty(),
            desc = if (pw) "" else n.contentDescription?.toString().orEmpty(),
            resId = n.viewIdResourceName.orEmpty(),
            checkable = n.isCheckable, checked = n.isChecked, enabled = n.isEnabled, editable = n.isEditable,
            scrollable = n.isScrollable, clickable = n.isClickable, longClickable = n.isLongClickable,
            password = pw, visible = n.isVisibleToUser,
            bounds = listOf(r.left, r.top, r.right, r.bottom), children = kids
        )
    }

    @Suppress("DEPRECATION")
    private fun title(svc: AccessibilityService): String = try {
        svc.windows.firstOrNull { it.isActive }?.title?.toString().orEmpty()
    } catch (_: Exception) { "" }

    private fun foreground(svc: AccessibilityService): String? = try {
        svc.rootInActiveWindow?.packageName?.toString() ?: ScreenService.lastPackage
    } catch (_: Exception) { null }

    private fun snapshotNow(svc: AccessibilityService): ScreenLogic.Snapshot? {
        val root = svc.rootInActiveWindow ?: return null
        val pkg = root.packageName?.toString().orEmpty()
        val s = ScreenLogic.snapshot(copy(root, 0, IntArray(1)), pkg, title(svc))
        last = s
        return s
    }

    private fun nodeAt(root: AccessibilityNodeInfo, path: List<Int>): AccessibilityNodeInfo? {
        var cur: AccessibilityNodeInfo = root
        for (i in path) cur = cur.getChild(i) ?: return null
        return cur
    }

    // ---- the gate ----

    /** Null when the request may go on; else the refusal. [needSwitch]: the chat switch of the capability. */
    private fun gate(ctx: Context): Pair<AccessibilityService?, Outcome?> {
        val svc = ScreenService.instance
            ?: return null to Outcome.err("the accessibility service of the eGPT app is not on; the user turns it on in the phone's Accessibility settings (open page accessibility)")
        val kg = ctx.getSystemService(KeyguardManager::class.java)
        if (kg?.isKeyguardLocked == true) return null to Outcome.err("locked")
        if (ctx.getSystemService(PowerManager::class.java)?.isInteractive == false) return null to Outcome.err("locked: the screen is off")
        return svc to null
    }

    private fun excluded(ctx: Context, pkg: String?): Boolean =
        pkg != null && (pkg == ctx.packageName || pkg in PhonePrefs.excluded(ctx))

    private fun refuseExcluded(pkg: String?) = Outcome.err("excluded app${if (pkg != null) ": $pkg" else ""}")

    // ---- screen ----

    suspend fun screen(ctx: Context, node: String, args: Map<String, Any?>): Outcome {
        val (svc, no) = gate(ctx)
        if (svc == null) return no!!
        val s = snapshotNow(svc) ?: return Outcome.err("no screen content is available (the app in front may not share it)")
        if (excluded(ctx, s.pkg)) { last = null; return refuseExcluded(s.pkg) }
        touch(ctx, node)
        val data = s.json().toMutableMap()
        data["locked"] = false
        if (args["image"] == true) data["image"] = "not available yet: only the text and elements of the screen are read"
        return Outcome.ok(data, log = "screen in ${s.pkg}: ${s.elements.size} elements")
    }

    // ---- act ----

    private suspend fun gesture(svc: AccessibilityService, path: Path, durationMs: Long): Boolean =
        withTimeoutOrNull(3000) {
            suspendCancellableCoroutine<Boolean> { c ->
                val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, durationMs)).build()
                val started = svc.dispatchGesture(g, object : AccessibilityService.GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) { if (c.isActive) c.resume(true) }
                    override fun onCancelled(gestureDescription: GestureDescription?) { if (c.isActive) c.resume(false) }
                }, null)
                if (!started && c.isActive) c.resume(false)
            }
        } ?: false

    private suspend fun tapAt(svc: AccessibilityService, x: Float, y: Float, long: Boolean) =
        gesture(svc, Path().apply { moveTo(x, y) }, if (long) 800 else 60)

    private fun click(n: AccessibilityNodeInfo, long: Boolean): Boolean? {
        var cur: AccessibilityNodeInfo? = n
        var hops = 0
        while (cur != null && hops < 6) {
            if (if (long) cur.isLongClickable else cur.isClickable) {
                return cur.performAction(if (long) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK)
            }
            cur = cur.parent
            hops++
        }
        return null
    }

    private fun scrollable(n: AccessibilityNodeInfo, depth: Int = 0): AccessibilityNodeInfo? {
        if (n.isScrollable && n.isVisibleToUser) return n
        if (depth > 12) return null
        for (i in 0 until n.childCount) scrollable(n.getChild(i) ?: continue, depth + 1)?.let { return it }
        return null
    }

    /** The element [id] of the last snapshot, as the live node, only if the screen still matches it. */
    private fun liveElement(svc: AccessibilityService, id: String): Triple<ScreenLogic.Element?, AccessibilityNodeInfo?, String?> {
        val snap = last ?: return Triple(null, null, "no screen has been read yet: ask screen first")
        val e = snap.elements.firstOrNull { it.id == id } ?: return Triple(null, null, "unknown id $id: ask screen again")
        val root = svc.rootInActiveWindow ?: return Triple(null, null, "screen changed: ask screen again")
        if (root.packageName?.toString() != snap.pkg) return Triple(null, null, "screen changed: ask screen again")
        val live = nodeAt(root, e.path) ?: return Triple(null, null, "screen changed: ask screen again")
        if (ScreenLogic.fingerprint(copy(live, 40, IntArray(1))) != e.fingerprint) return Triple(null, null, "screen changed: ask screen again")
        return Triple(e, live, null)
    }

    suspend fun act(ctx: Context, node: String, args: Map<String, Any?>): Outcome = one.withLock { actNow(ctx, node, args) }

    private suspend fun actNow(ctx: Context, node: String, args: Map<String, Any?>): Outcome {
        val (act, perr) = ScreenLogic.parseAct(args)
        if (act == null) return Outcome.err(perr.orEmpty())
        val (svc, no) = gate(ctx)
        if (svc == null) return no!!
        val pkg = foreground(svc)
        if (excluded(ctx, pkg)) return refuseExcluded(pkg)
        val metrics = ctx.resources.displayMetrics
        val w = metrics.widthPixels.toFloat(); val h = metrics.heightPixels.toFloat()
        touch(ctx, node)

        var performed: Boolean? = false
        var note: String? = null
        when (act) {
            is ScreenLogic.Act.Key -> performed = svc.performGlobalAction(when (act.key) {
                "back" -> AccessibilityService.GLOBAL_ACTION_BACK
                "home" -> AccessibilityService.GLOBAL_ACTION_HOME
                "recents" -> AccessibilityService.GLOBAL_ACTION_RECENTS
                "notifications" -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
                "quick_settings" -> AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS
                else -> if (Build.VERSION.SDK_INT >= 28) AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN else return Outcome.err("key lock needs Android 9 or newer")
            })
            is ScreenLogic.Act.Swipe -> {
                val p = Path()
                when (act.dir) {
                    "up" -> { p.moveTo(w / 2, h * 0.7f); p.lineTo(w / 2, h * 0.3f) }
                    "down" -> { p.moveTo(w / 2, h * 0.3f); p.lineTo(w / 2, h * 0.7f) }
                    "left" -> { p.moveTo(w * 0.8f, h / 2); p.lineTo(w * 0.2f, h / 2) }
                    else -> { p.moveTo(w * 0.2f, h / 2); p.lineTo(w * 0.8f, h / 2) }
                }
                performed = gesture(svc, p, 300)
            }
            is ScreenLogic.Act.Scroll -> {
                val target = svc.rootInActiveWindow?.let { scrollable(it) }
                if (target == null) { performed = false; note = "no scrollable view on the screen" }
                else performed = target.performAction(
                    if (act.dir == "down" || act.dir == "right") AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                )
            }
            is ScreenLogic.Act.Tap, is ScreenLogic.Act.LongPress -> {
                val long = act is ScreenLogic.Act.LongPress
                val sel = if (act is ScreenLogic.Act.Tap) act.sel else (act as ScreenLogic.Act.LongPress).sel
                when (sel) {
                    is ScreenLogic.Sel.Xy -> performed = tapAt(svc, sel.x.toFloat(), sel.y.toFloat(), long)
                    else -> {
                        val id: String = if (sel is ScreenLogic.Sel.Text) {
                            val s = snapshotNow(svc) ?: return Outcome.err("no screen content is available")
                            when (val pick = ScreenLogic.pickText(s, sel.text)) {
                                is ScreenLogic.Pick.One -> pick.e.id
                                is ScreenLogic.Pick.None -> return Outcome.err("no element with the text \"${sel.text.take(40)}\" on the screen")
                                is ScreenLogic.Pick.Many -> return Outcome.err("several elements match \"${sel.text.take(40)}\": ${pick.list.take(8).joinToString { it.id + " " + it.label }}; use an id")
                            }
                        } else (sel as ScreenLogic.Sel.Id).id
                        val (e, live, why) = liveElement(svc, id)
                        if (e == null || live == null) return Outcome.err(why.orEmpty())
                        performed = click(live, long)
                        if (performed == null) {
                            val b = e.bounds
                            performed = tapAt(svc, (b[0] + b[2]) / 2f, (b[1] + b[3]) / 2f, long)
                            note = "the element is not clickable by itself; its centre was tapped"
                        }
                    }
                }
            }
            is ScreenLogic.Act.Type -> {
                val (e, live, why) = liveElement(svc, act.id)
                if (e == null || live == null) return Outcome.err(why.orEmpty())
                if (e.password) return Outcome.err("password field: nothing is typed into it")
                if (e.role != "input") return Outcome.err("${act.id} is not an input field (it is a ${e.role})")
                live.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                val b = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, act.text) }
                performed = live.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b)
            }
        }
        delay(500)
        val after = foreground(svc)
        val data = mutableMapOf<String, Any?>(
            "performed" to (performed == true), "action" to ScreenLogic.logLine(act, pkg.orEmpty()),
            "foreground" to mapOf("app" to after, "title" to title(svc)),
            "snapshot_valid" to false,
            "note" to listOfNotNull(note, "performed is what Android reports; ask screen to see the result").joinToString("; ")
        )
        if (excluded(ctx, after)) data["warning"] = "the app now in front is excluded: screen and act will refuse there"
        last = null
        return Outcome.ok(data, log = ScreenLogic.logLine(act, pkg.orEmpty()) + if (performed == true) "" else " (not performed)", logFailed = performed != true)
    }

    // ---- bringing a page to the front ----

    /** Starts the intents from the accessibility service; true when another app is in front a moment later. Android does not document this exemption: it is tried, not assumed. */
    suspend fun bringToFront(ctx: Context, intents: List<Intent>): Boolean {
        val svc = ScreenService.instance ?: return false
        val before = foreground(svc)
        for (i in intents) {
            try { svc.startActivity(i) } catch (_: Exception) { continue }
            delay(1200)
            val now = foreground(svc)
            if (now != null && now != before) return true
        }
        return false
    }

    // ---- switches on the phone's pages ----

    private data class Ran(val ok: Boolean, val before: Boolean?, val after: Boolean?, val pressed: Boolean, val failure: Map<String, Any?>?)

    private fun launchIntent(ctx: Context, step: ScreenLogic.Step.Open): List<Intent> =
        if (step.page != null) PhoneOpen.intents(ctx, step.page, null)
        else listOfNotNull(step.pkg?.let { ctx.packageManager.getLaunchIntentForPackage(it)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })

    private fun press(live: AccessibilityNodeInfo): Boolean = click(live, false) == true

    private suspend fun back(ctx: Context, svc: AccessibilityService, origin: String?) {
        for (i in 0 until 3) {
            if (foreground(svc) == origin) return
            svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            delay(500)
        }
        if (foreground(svc) == origin || origin == null) return
        val home = ctx.packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)?.activityInfo?.packageName
        if (origin == home) svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
        else ctx.packageManager.getLaunchIntentForPackage(origin)?.let { bringToFront(ctx, listOf(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))) }
    }

    /** One recipe: open, find the one switch, press only if it differs, read it back, return to where the user was. */
    private suspend fun runRecipe(ctx: Context, svc: AccessibilityService, recipe: ScreenLogic.Recipe, target: Boolean): Ran = one.withLock {
        recipeSteps(ctx, svc, recipe, target)
    }

    private suspend fun recipeSteps(ctx: Context, svc: AccessibilityService, recipe: ScreenLogic.Recipe, target: Boolean): Ran {
        val origin = foreground(svc)
        var snap: ScreenLogic.Snapshot? = null
        var before: Boolean? = null
        var after: Boolean? = null
        var pressed = false
        fun fail(i: Int, why: String, found: List<ScreenLogic.Element> = emptyList()) =
            Ran(false, before, after, pressed, ScreenLogic.failure(recipe.setting, i + 1, why, snap, found, pressed))
        var result: Ran? = null
        try {
            for ((i, step) in recipe.steps.withIndex()) {
                if (!PhonePrefs.control(ctx)) { result = fail(i, "stopped: the switch was turned off"); break }
                when (step) {
                    is ScreenLogic.Step.Open -> {
                        val intents = launchIntent(ctx, step)
                        val started = if (NotifyState.foreground) PhoneOpen.startNow(ctx, intents) else bringToFront(ctx, intents)
                        if (!started) { result = fail(i, "could not open the page or app; from the background Android may refuse (a tap on a notification opens it)"); break }
                        delay(1200)
                    }
                    is ScreenLogic.Step.Tap -> {
                        val s = snapshotNow(svc)
                        if (s == null) { result = fail(i, "no screen content"); break }
                        snap = s
                        if (excluded(ctx, s.pkg)) { result = fail(i, "excluded app: ${s.pkg}"); break }
                        val pick = ScreenLogic.pick(s, step.labels, false)
                        if (pick !is ScreenLogic.Pick.One) { result = fail(i, "no single certain match for ${step.labels.first()}", (pick as? ScreenLogic.Pick.Many)?.list.orEmpty()); break }
                        val live = liveElement(svc, pick.e.id).second
                        if (live == null || !press(live)) { result = fail(i, "could not press ${pick.e.id}"); break }
                        delay(900)
                    }
                    is ScreenLogic.Step.Switch -> {
                        val s = snapshotNow(svc)
                        if (s == null) { result = fail(i, "no screen content"); break }
                        snap = s
                        if (excluded(ctx, s.pkg)) { result = fail(i, "excluded app: ${s.pkg}"); break }
                        val pick = ScreenLogic.pick(s, step.labels, true)
                        if (pick !is ScreenLogic.Pick.One) {
                            result = fail(i, if (pick is ScreenLogic.Pick.Many) "several switches match; pressed nothing" else "no switch with these words; pressed nothing", (pick as? ScreenLogic.Pick.Many)?.list.orEmpty())
                            break
                        }
                        before = pick.e.checked
                        if (before != target) {
                            val live = liveElement(svc, pick.e.id).second
                            if (live == null || !press(live)) { result = fail(i, "could not press the switch ${pick.e.id}"); break }
                            pressed = true
                            delay(1000)
                            val s2 = snapshotNow(svc)
                            snap = s2 ?: snap
                            after = (s2?.let { ScreenLogic.pick(it, step.labels, true) } as? ScreenLogic.Pick.One)?.e?.checked
                        } else after = before
                        result = Ran(after == target, before, after, pressed, if (after == target) null else ScreenLogic.failure(recipe.setting, i + 1, "the switch did not read back as asked", snap, pressed = pressed))
                    }
                }
            }
        } finally {
            back(ctx, svc, origin)
        }
        return result ?: Ran(false, before, after, pressed, ScreenLogic.failure(recipe.setting, recipe.steps.size, "the recipe ended without reading a switch", snap, pressed = pressed))
    }

    private fun onOff(b: Boolean?) = when (b) { true -> "on"; false -> "off"; null -> "?" }

    private fun lineOf(spec: PhoneControls.Spec, r: Ran, tag: String = "") = "${spec.id.replace('_', ' ')} ${onOff(r.before)} → ${onOff(r.after)}$tag"

    suspend fun setSwitch(ctx: Context, node: String, spec: PhoneControls.Spec, target: Boolean, forSeconds: Int?): Outcome {
        val (svc, no) = gate(ctx)
        if (svc == null) return no!!
        val recipe = ScreenLogic.recipe(spec.id) ?: return Outcome.err("no recipe for ${spec.id}")
        touch(ctx, node)
        val before = PhoneSettings.read(ctx, spec.id)
        if (spec.id in PhoneControls.LINK_CUTTERS && !target) {
            val data = mapOf(
                "setting" to spec.id, "status" to "started", "before" to before, "requested" to false,
                "for_seconds" to forSeconds,
                "warning" to "turning ${spec.id.replace('_', ' ')} off may cut the phone's link to the node, so this answer is sent first and carries no read-back; the result is in the phone's log and in a notification" +
                    (if (forSeconds != null) "; it turns itself back on after $forSeconds s, or once the phone is unlocked if it is locked then" else "; nothing turns it back on unless you pass for_seconds")
            )
            return Outcome.ok(data, log = "${spec.id} off: started", after = {
                suspend fun once(on: Boolean, tag: String) {
                    if (!PhonePrefs.control(ctx) || !PhonePrefs.changes(ctx)) return
                    val live = ScreenService.instance ?: return
                    val r = runRecipe(ctx, live, recipe, on)
                    val line = lineOf(spec, r, tag)
                    PhoneLog.add(ctx, "set", r.ok, if (r.ok) line else "$line (not applied)", node)
                    if (r.pressed) PhoneNotices.changed(ctx, node, line)
                }
                once(false, "")
                if (forSeconds != null) {
                    delay(forSeconds * 1000L)
                    // A locked phone shows no settings page: wait for the user, for as long as the switches stay on.
                    while (gate(ctx).first == null && PhonePrefs.control(ctx) && PhonePrefs.changes(ctx)) delay(3000)
                    if (PhonePrefs.control(ctx) && PhonePrefs.changes(ctx)) once(true, " (back on after ${forSeconds}s)")
                }
            })
        }
        val r = runRecipe(ctx, svc, recipe, target)
        val data = mutableMapOf<String, Any?>("setting" to spec.id, "before" to (r.before ?: before), "after" to r.after, "requested" to target, "pressed" to r.pressed, "took" to r.ok)
        r.failure?.let { data["failure"] = it }
        val line = lineOf(spec, r)
        return Outcome.ok(data, log = if (r.ok) line else "$line (not applied)", notice = if (r.pressed) line else null, logFailed = !r.ok)
    }
}
