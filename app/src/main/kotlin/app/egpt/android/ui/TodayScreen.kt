package app.egpt.android.ui

import android.annotation.SuppressLint
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebResourceRequest
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.egpt.android.AppViewModel
import app.egpt.android.data.Board
import app.egpt.android.data.BoardCard
import app.egpt.android.data.BoardHub
import app.egpt.android.data.dueLabel
import app.egpt.android.data.effectiveButtons
import app.egpt.android.data.waitingLabel
import app.egpt.android.net.NodeApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val Red = Color(0xFFB3261E)
private val BIG = Modifier.heightIn(min = 52.dp)

/** Keeps the board bound to the home node and fresh while the app is open; mount once in the root. */
@Composable
fun BoardHubEffect(vm: AppViewModel) {
    val ctx = LocalContext.current
    val pairing by vm.pairing.collectAsState()
    val p = pairing
    LaunchedEffect(p?.id, p?.token) {
        if (p == null) return@LaunchedEffect
        BoardHub.bind(ctx, p.id, NodeApi(p.url, p.token))
        while (true) {
            BoardHub.refresh()
            withTimeoutOrNull(60_000L) { BoardHub.refreshRequests.first() }
        }
    }
    val msg by BoardHub.message.collectAsState()
    LaunchedEffect(msg) { msg?.let { vm.error.value = it; BoardHub.message.value = null } }
}

@Composable
fun TodayScreen(vm: AppViewModel) {
    val board by BoardHub.board.collectAsState()
    val online by BoardHub.online.collectAsState()
    val updatedAt by BoardHub.updatedAt.collectAsState()
    val pending by BoardHub.pending.collectAsState()
    val sending by BoardHub.sending.collectAsState()
    var contextId by rememberSaveable { mutableStateOf<String?>(null) }
    var noteFor by remember { mutableStateOf<Pair<BoardCard, String>?>(null) }
    val expanded = remember { mutableStateListOf(Board.NEEDS) }

    val cid = contextId
    if (cid != null) {
        ContextView(cid) { contextId = null }
        return
    }
    val b = board
    val canAct = online && pending == null && !sending

    Column(Modifier.fillMaxSize()) {
        Header("Hoy", actions = { TextButton(onClick = { BoardHub.requestRefresh() }, modifier = BIG) { Text("Actualizar") } })
        if (!online) {
            Text(
                "Sin conexión. Se muestra la última copia (actualizado a las ${hhmm(updatedAt)}). Los botones están desactivados.",
                color = Red, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(12.dp)
            )
        }
        if (b == null) {
            Text("Cargando…", modifier = Modifier.padding(16.dp))
        } else {
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                b.estados.forEach { estado ->
                    val cards = b.cards(estado)
                    val open = estado in expanded
                    item(key = "h-$estado") {
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 52.dp)
                                .clickable { if (open) expanded.remove(estado) else expanded.add(estado) }
                                .padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "${b.nombre(estado)} (${cards.size})",
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.weight(1f)
                            )
                            Text(if (open) "▲" else "▼")
                        }
                    }
                    if (open) {
                        if (cards.isEmpty()) item(key = "e-$estado") {
                            Text("Nada por aquí.", modifier = Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodyMedium)
                        }
                        items(cards, key = { "$estado|${it.id}" }) { c ->
                            CardView(
                                c, estado, canAct,
                                onOpen = { contextId = c.id },
                                onNote = { accion -> noteFor = c to accion }
                            )
                        }
                    }
                    item(key = "d-$estado") { HorizontalDivider() }
                }
            }
        }
        pending?.let { p -> UndoBar(p.label) }
    }

    noteFor?.let { (card, accion) ->
        NoteDialog(
            title = if (accion == "cambiar") "Qué quieres cambiar" else "Comentar",
            onDismiss = { noteFor = null },
            onSend = { text -> noteFor = null; BoardHub.send(card, accion, text) }
        )
    }
}

@Composable
private fun CardView(c: BoardCard, estado: String, canAct: Boolean, onOpen: () -> Unit, onNote: (String) -> Unit) {
    var more by remember(c.id) { mutableStateOf(false) }
    val now = System.currentTimeMillis()
    Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Column(Modifier.fillMaxWidth().clickable(onClick = onOpen), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (c.urgencia.equals("alta", true)) Text("URGENTE", color = Red, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                Text(c.titulo, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                if (c.subject.isNotBlank()) Text(c.subject, style = MaterialTheme.typography.bodySmall)
                if (c.quien.isNotBlank()) Text(c.quien, style = MaterialTheme.typography.bodySmall)
                if (c.propuesta.isNotBlank()) Text(
                    c.propuesta, style = MaterialTheme.typography.bodyMedium,
                    maxLines = if (more) Int.MAX_VALUE else 4, overflow = TextOverflow.Ellipsis
                )
                if (estado == Board.NEEDS) waitingLabel(c, now)?.let { (t, late) ->
                    Text(t, color = if (late) Red else Color.Unspecified, style = MaterialTheme.typography.bodySmall)
                }
                dueLabel(c, now)?.let { (t, late) ->
                    Text(t, color = if (late) Red else Color.Unspecified, style = MaterialTheme.typography.bodySmall)
                }
            }
            if (c.propuesta.length > 160 || c.propuesta.count { it == '\n' } >= 3) {
                TextButton(onClick = { more = !more }, modifier = BIG) { Text(if (more) "Ver menos" else "Ver más") }
            }
            if (estado == Board.NEEDS) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    effectiveButtons(c).forEach { b ->
                        when (b) {
                            "hazlo" -> Button(
                                onClick = { BoardHub.startWithUndo(c, "hazlo", "", "Enviando: ${c.titulo}") },
                                enabled = canAct, modifier = BIG.weight(1f)
                            ) { Text("Hazlo") }
                            "no" -> OutlinedButton(
                                onClick = { BoardHub.send(c, "no") }, enabled = canAct, modifier = BIG.weight(1f)
                            ) { Text("No") }
                            "cambiar" -> OutlinedButton(
                                onClick = { onNote("cambiar") }, enabled = canAct, modifier = BIG.weight(1f)
                            ) { Text("Cambiar") }
                        }
                    }
                }
                c.opciones.forEachIndexed { i, o ->
                    OutlinedButton(
                        onClick = { BoardHub.startWithUndo(c, "opcion", i.toString(), "Enviando: $o") },
                        enabled = canAct, modifier = BIG.fillMaxWidth()
                    ) { Text(o) }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (estado == Board.DISCARDED) TextButton(
                    onClick = { BoardHub.send(c, "recuperar") }, enabled = canAct, modifier = BIG
                ) { Text("Recuperar") }
                TextButton(onClick = { onNote("comentar") }, enabled = canAct, modifier = BIG) { Text("Comentar") }
            }
        }
    }
}

@Composable
private fun UndoBar(label: String) {
    Surface(color = MaterialTheme.colorScheme.inverseSurface, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "$label…", color = MaterialTheme.colorScheme.inverseOnSurface,
                modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis
            )
            TextButton(onClick = { BoardHub.undo() }, modifier = BIG) { Text("Deshacer") }
        }
    }
}

@Composable
private fun NoteDialog(title: String, onDismiss: () -> Unit, onSend: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text, onValueChange = { text = it }, minLines = 3,
                modifier = Modifier.fillMaxWidth().focusRequester(focus)
            )
        },
        confirmButton = { TextButton(onClick = { onSend(text.trim()) }, enabled = text.isNotBlank(), modifier = BIG) { Text("Enviar") } },
        dismissButton = { TextButton(onClick = onDismiss, modifier = BIG) { Text("Cancelar") } }
    )
}

/** The case's context page: HTML without scripts, read-only, fetched with the app's own credentials. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun ContextView(id: String, onBack: () -> Unit) {
    var equipo by remember { mutableStateOf(false) }
    var html by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    BackHandler(onBack = onBack)
    LaunchedEffect(id, equipo) {
        html = null
        error = null
        try { html = BoardHub.context(id, equipo) } catch (e: Exception) { error = e.message ?: "No se pudo cargar." }
    }
    Column(Modifier.fillMaxSize()) {
        Header("Detalle", onBack = onBack, actions = {
            TextButton(onClick = { equipo = !equipo }, modifier = BIG) { Text(if (equipo) "Vista normal" else "Vista equipo") }
        })
        val h = html
        when {
            error != null -> Text(error.orEmpty(), color = Red, modifier = Modifier.padding(16.dp))
            h == null -> Text("Cargando…", modifier = Modifier.padding(16.dp))
            else -> AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { c ->
                    WebView(c).apply {
                        settings.javaScriptEnabled = false
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?) = true
                        }
                    }
                },
                update = { it.loadDataWithBaseURL(null, h, "text/html", "utf-8", null) }
            )
        }
    }
}

private fun hhmm(ms: Long): String =
    if (ms <= 0) "--:--" else SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ms))
