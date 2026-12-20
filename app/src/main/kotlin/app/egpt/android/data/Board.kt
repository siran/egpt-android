package app.egpt.android.data

import android.content.Context
import app.egpt.android.net.ApiException
import app.egpt.android.net.NodeApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** One card of the "Hoy" board. Only [id] and [titulo] are expected; everything else may be missing. */
data class BoardCard(
    val id: String,
    val titulo: String,
    val subject: String = "",
    val quePaso: String = "",
    val propuesta: String = "",
    val urgencia: String = "",
    val botones: List<String> = emptyList(),
    val opciones: List<String> = emptyList(),
    val quien: String = "",
    val para: String = "",
    val creada: String = "",
    val propuestaEn: String = "",
    val historial: List<Pair<String, String>> = emptyList(),
    val comentarios: String = "",
    val borradorGmail: String = "",
    val hiloGmail: String = ""
)

/** Cards grouped by state; each list keeps the order the node sent. */
data class Board(
    val estados: List<String>,
    val nombres: Map<String, String>,
    val tarjetas: Map<String, List<BoardCard>>
) {
    fun nombre(estado: String): String = nombres[estado]?.takeIf { it.isNotBlank() } ?: estado
    fun cards(estado: String): List<BoardCard> = tarjetas[estado].orEmpty()
    val needs: Int get() = cards(NEEDS).size

    companion object {
        const val NEEDS = "necesitan_ok"
        const val DISCARDED = "descartadas"
        val DEFAULT_STATES = listOf("necesitan_ok", "en_ejecucion", "hechas", "esperando", "descartadas")
    }
}

// ---- parsing (lenient: unknown fields ignored, missing ones tolerated) ----

private fun str(o: JSONObject, k: String): String = if (o.isNull(k)) "" else o.optString(k)

private fun strList(a: JSONArray?): List<String> =
    if (a == null) emptyList() else (0 until a.length()).mapNotNull { i ->
        if (a.isNull(i)) null else a.optString(i).takeIf { it.isNotBlank() }
    }

private fun parseCard(o: JSONObject): BoardCard? {
    val id = str(o, "id")
    if (id.isBlank()) return null
    val hist = o.optJSONArray("historial")
    val historial = if (hist == null) emptyList() else (0 until hist.length()).mapNotNull { i ->
        val e = hist.optJSONArray(i) ?: return@mapNotNull null
        (if (e.isNull(0)) "" else e.optString(0)) to (if (e.length() < 2 || e.isNull(1)) "" else e.optString(1))
    }
    return BoardCard(
        id = id,
        titulo = str(o, "titulo").ifBlank { id },
        subject = listOf("boda", "asunto", "subject").map { str(o, it) }.firstOrNull { it.isNotBlank() }.orEmpty(),
        quePaso = str(o, "que_paso"),
        propuesta = str(o, "propuesta"),
        urgencia = str(o, "urgencia"),
        botones = strList(o.optJSONArray("botones")),
        opciones = strList(o.optJSONArray("opciones")),
        quien = str(o, "quien"),
        para = str(o, "para"),
        creada = str(o, "creada"),
        propuestaEn = str(o, "propuesta_en"),
        historial = historial,
        comentarios = str(o, "comentarios"),
        borradorGmail = str(o, "borrador_gmail"),
        hiloGmail = str(o, "hilo_gmail")
    )
}

fun parseBoard(text: String): Board = parseBoard(JSONObject(text))

fun parseBoard(o: JSONObject): Board {
    val listed = strList(o.optJSONArray("estados"))
    val groups = o.optJSONObject("tarjetas")
    val names = o.optJSONObject("nombres")
    val extra = groups?.keys()?.asSequence()?.toList().orEmpty()
    val estados = (listed.ifEmpty { Board.DEFAULT_STATES } + extra).distinct()
    val tarjetas = estados.associateWith { e ->
        val a = groups?.optJSONArray(e)
        if (a == null) emptyList() else (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let(::parseCard) }
    }
    val nombres = names?.keys()?.asSequence()?.associateWith { str(names, it) } ?: emptyMap()
    return Board(estados, nombres, tarjetas)
}

// ---- dates and waiting time (pure, testable) ----

private val DMY = DateTimeFormatter.ofPattern("dd/MM/yyyy")
private val DMY_HM = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")

/** Epoch millis for the date formats the node may send, or null when it cannot be read. */
fun parseWhen(s: String?, zone: ZoneId = ZoneId.systemDefault()): Long? {
    val t = s?.trim().orEmpty()
    if (t.isEmpty()) return null
    t.toLongOrNull()?.let { return if (it < 100_000_000_000L) it * 1000 else it }
    try { return Instant.parse(t).toEpochMilli() } catch (_: Exception) {}
    try { return OffsetDateTime.parse(t).toInstant().toEpochMilli() } catch (_: Exception) {}
    try { return LocalDateTime.parse(t.replace(' ', 'T')).atZone(zone).toInstant().toEpochMilli() } catch (_: Exception) {}
    try { return LocalDate.parse(t).atStartOfDay(zone).toInstant().toEpochMilli() } catch (_: Exception) {}
    try { return LocalDateTime.parse(t, DMY_HM).atZone(zone).toInstant().toEpochMilli() } catch (_: Exception) {}
    try { return LocalDate.parse(t, DMY).atStartOfDay(zone).toInstant().toEpochMilli() } catch (_: Exception) {}
    return null
}

/** "espera desde 2 días" and whether it is over 24 hours; null when no date can be read. */
fun waitingLabel(card: BoardCard, now: Long, zone: ZoneId = ZoneId.systemDefault()): Pair<String, Boolean>? {
    val since = parseWhen(card.propuestaEn, zone) ?: parseWhen(card.creada, zone) ?: return null
    val mins = ((now - since) / 60_000L).coerceAtLeast(0)
    val hours = mins / 60
    val text = when {
        mins < 60 -> "espera desde hace un momento"
        hours < 24 -> "espera desde $hours h"
        hours / 24 == 1L -> "espera desde 1 día"
        else -> "espera desde ${hours / 24} días"
    }
    return text to (hours >= 24 && mins > 24 * 60)
}

/** "Para el 12/09/2027" and whether that day has passed. Unreadable dates are shown as sent. */
fun dueLabel(card: BoardCard, now: Long, zone: ZoneId = ZoneId.systemDefault()): Pair<String, Boolean>? {
    val raw = card.para.trim()
    if (raw.isEmpty()) return null
    val d = try { LocalDate.parse(raw, DMY) } catch (_: Exception) { return "Para: $raw" to false }
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    return "Para el $raw" to d.isBefore(today)
}

/** Buttons a needs-OK card offers; the node's list, or all three by default. */
fun effectiveButtons(card: BoardCard): List<String> {
    val known = listOf("hazlo", "no", "cambiar")
    val given = card.botones.map { it.lowercase() }.filter { it in known }
    return if (card.botones.isEmpty()) known else given
}

// ---- cache, in the style of NotesStore: one JSON file in app storage, written through a tmp file ----

class BoardCache(private val file: File) {
    data class Entry(val nodeId: String, val at: Long, val board: Board)

    fun load(): Entry? = try {
        val o = JSONObject(file.readText())
        Entry(o.optString("node"), o.optLong("at"), parseBoard(o.getJSONObject("board")))
    } catch (e: Exception) {
        null
    }

    fun save(nodeId: String, at: Long, rawBoard: String) {
        try {
            val tmp = File(file.path + ".tmp")
            tmp.writeText(JSONObject().put("node", nodeId).put("at", at).put("board", JSONObject(rawBoard)).toString())
            tmp.renameTo(file)
        } catch (_: Exception) {}
    }

    fun clear() { file.delete() }
}

/** An action waiting out its 5 seconds of "Deshacer" before it is really sent. */
data class PendingAction(val card: BoardCard, val accion: String, val nota: String, val label: String)

const val UNDO_MS = 5000L

/**
 * The board of this process. [bind] it to the home node, then [refresh]. Actions live here (not in the
 * screen) so leaving the tab during the undo window neither loses nor double-sends them.
 *
 * Hook for events: call [requestRefresh] when `/app/events?board=1` delivers `board_changed`.
 */
object BoardHub {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var api: NodeApi? = null
    private var nodeId: String = ""
    private var cache: BoardCache? = null
    private var pendingJob: Job? = null

    private val _board = MutableStateFlow<Board?>(null)
    val board: StateFlow<Board?> = _board

    /** False when the node has no board (404): the tab is hidden. */
    private val _available = MutableStateFlow(false)
    val available: StateFlow<Boolean> = _available

    /** True when the last refresh worked; when false the cached copy is shown and actions are disabled. */
    private val _online = MutableStateFlow(true)
    val online: StateFlow<Boolean> = _online

    private val _updatedAt = MutableStateFlow(0L)
    val updatedAt: StateFlow<Long> = _updatedAt

    private val _pending = MutableStateFlow<PendingAction?>(null)
    val pending: StateFlow<PendingAction?> = _pending

    private val _sending = MutableStateFlow(false)
    val sending: StateFlow<Boolean> = _sending

    /** Short message for the user (shown once, then cleared). */
    val message = MutableStateFlow<String?>(null)

    val refreshRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    fun requestRefresh() { refreshRequests.tryEmit(Unit) }

    val needs: Int get() = _board.value?.needs ?: 0

    fun bind(ctx: Context, id: String, nodeApi: NodeApi?) {
        api = nodeApi
        if (id == nodeId && cache != null) return
        nodeId = id
        undo()
        val c = BoardCache(File(ctx.applicationContext.filesDir, "board-$id.json"))
        cache = c
        val e = c.load()?.takeIf { it.nodeId == id }
        _board.value = e?.board
        _updatedAt.value = e?.at ?: 0L
        _available.value = e != null
    }

    private fun describe(e: Exception): String = when {
        e is ApiException && e.code == 502 -> "El tablero no responde ahora mismo."
        e is ApiException && e.code == 401 -> "Sesión no válida. Vuelve a emparejar."
        e is ApiException -> e.message.orEmpty()
        else -> "Sin conexión con el nodo."
    }

    suspend fun refresh() {
        val a = api ?: return
        try {
            val text = a.raw("/app/board")
            val b = parseBoard(text)
            val now = System.currentTimeMillis()
            cache?.save(nodeId, now, text)
            _board.value = b
            _updatedAt.value = now
            _available.value = true
            _online.value = true
        } catch (e: ApiException) {
            if (e.code == 404) {
                _available.value = false
                _board.value = null
                cache?.clear()
            } else {
                _online.value = false
                message.value = describe(e)
            }
        } catch (e: Exception) {
            _online.value = false
            message.value = describe(e)
        }
    }

    /** The case's context page as HTML (no scripts). [equipo] asks for the team view. */
    suspend fun context(id: String, equipo: Boolean): String =
        (api ?: throw ApiException(0, "Sin nodo")).raw(
            "/app/board/context/" + URLEncoder.encode(id, "UTF-8").replace("+", "%20") + if (equipo) "?vista=equipo" else ""
        )

    /** Sends after [UNDO_MS] unless [undo] is called first. Used for hazlo and opciones. */
    fun startWithUndo(card: BoardCard, accion: String, nota: String, label: String) {
        if (_pending.value != null || _sending.value) return
        if (!_online.value) { message.value = "Sin conexión: no se puede enviar."; return }
        val p = PendingAction(card, accion, nota, label)
        _pending.value = p
        pendingJob = scope.launch {
            delay(UNDO_MS)
            if (_pending.value !== p) return@launch
            _pending.value = null
            if (!_online.value) { message.value = "Sin conexión: no se envió."; return@launch }
            post(p.card.id, p.accion, p.nota)
        }
    }

    fun undo() {
        pendingJob?.cancel()
        pendingJob = null
        _pending.value = null
    }

    /** Sends right away (no, cambiar, comentar, recuperar). */
    fun send(card: BoardCard, accion: String, nota: String = "") {
        if (_pending.value != null || _sending.value) return
        if (!_online.value) { message.value = "Sin conexión: no se puede enviar."; return }
        scope.launch { post(card.id, accion, nota) }
    }

    private suspend fun post(id: String, accion: String, nota: String) {
        val a = api ?: return
        _sending.value = true
        try {
            val r = JSONObject(a.raw("/app/board/action", JSONObject().put("id", id).put("accion", accion).put("nota", nota)))
            val err = str(r, "error")
            if (err.isNotBlank()) message.value = err
            refresh()
        } catch (e: Exception) {
            message.value = describe(e)
        } finally {
            _sending.value = false
        }
    }
}
