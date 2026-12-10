package io.github.mothlight.compose

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.github.mothlight.*
import io.github.mothlight.compose.resources.*
import kotlin.time.Instant
import org.jetbrains.compose.resources.stringResource

/** Opt-in tool; opening or closing the panel does not open, read or close any socket. */
fun webSocketTool(mothlight: Mothlight, id: String = "websocket"): MothlightTool =
    MothlightTool(id, { stringResource(Res.string.websocket_tool) }) { modifier ->
        WebSocketContent(mothlight, modifier)
    }

private enum class WebSocketPane { Incoming, Outgoing, Sessions }

@Composable
private fun WebSocketContent(mothlight: Mothlight, modifier: Modifier) {
    val snapshot by mothlight.webSockets.snapshot.collectAsState()
    var selected by remember { mutableLongStateOf(0L) }
    var pane by remember { mutableStateOf(WebSocketPane.Incoming) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(Res.string.websocket_hint), style = MaterialTheme.typography.bodySmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = pane == WebSocketPane.Incoming, onClick = { pane = WebSocketPane.Incoming },
                modifier = Modifier.testTag("websocket-show-frames"),
                label = { Text(stringResource(Res.string.websocket_frames_tab)) })
            FilterChip(selected = pane == WebSocketPane.Outgoing, onClick = { pane = WebSocketPane.Outgoing },
                modifier = Modifier.testTag("websocket-show-outgoing"),
                label = { Text(stringResource(Res.string.websocket_outgoing_tab)) })
            FilterChip(selected = pane == WebSocketPane.Sessions, onClick = { pane = WebSocketPane.Sessions },
                modifier = Modifier.testTag("websocket-show-sessions"),
                label = { Text(stringResource(Res.string.websocket_sessions_tab, snapshot.sessions.size.toString())) })
        }
        if (pane == WebSocketPane.Sessions) {
            if (snapshot.sessions.isEmpty()) Text(stringResource(Res.string.websocket_no_sessions))
            LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("websocket-sessions")) {
                items(snapshot.sessions.asReversed(), key = { it.id }) { session ->
                    WebSocketSessionRow(session)
                    HorizontalDivider()
                }
            }
        } else if (pane == WebSocketPane.Outgoing) {
            WebSocketOutgoing(mothlight, Modifier.weight(1f).fillMaxWidth())
        } else {
            if (snapshot.frames.isEmpty()) Text(stringResource(Res.string.websocket_empty))
            LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("websocket-frames")) {
                items(snapshot.frames.asReversed(), key = { it.sequence }) { frame ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        val label = frame.session.ifBlank { stringResource(Res.string.websocket_unnamed_session) }
                        val heading = when (val session = snapshot.sessionForFrame(frame.sequence)) {
                            WebSocketFrameSession.Untracked -> label
                            is WebSocketFrameSession.Tracked ->
                                stringResource(Res.string.websocket_session_heading, session.id.toString(), label)
                        }
                        Text(heading, Modifier.testTag("websocket-frame-${frame.sequence}"),
                            style = MaterialTheme.typography.titleSmall)
                        Text(stringResource(Res.string.websocket_frame_summary, frame.sequence.toString(),
                            stringResource(frame.kind.label()), frame.sizeBytes.toString()), style = MaterialTheme.typography.bodyMedium)
                        Text(Instant.fromEpochMilliseconds(frame.timestampMillis).toString(), style = MaterialTheme.typography.labelMedium)
                        val preview = frame.preview
                        if (preview is CapturedBody.Text) {
                            TextButton(onClick = { selected = if (selected == frame.sequence) 0 else frame.sequence },
                                modifier = Modifier.testTag("websocket-preview-${frame.sequence}")) {
                                Text(stringResource(if (selected == frame.sequence) Res.string.websocket_hide_preview else Res.string.websocket_show_preview))
                            }
                            if (selected == frame.sequence) {
                                SelectionContainer {
                                    Text(preview.value, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
                                }
                            }
                        } else {
                            Text(localizedBody(preview), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    HorizontalDivider()
                }
            }
        }
    }
}

@Composable
private fun WebSocketOutgoing(mothlight: Mothlight, modifier: Modifier) {
    val outgoing by mothlight.webSockets.outgoing.collectAsState()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(Res.string.websocket_outgoing_hint), style = MaterialTheme.typography.bodySmall)
        if (outgoing.isEmpty()) Text(stringResource(Res.string.websocket_outgoing_empty))
        LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("websocket-outgoing")) {
            items(outgoing.asReversed(), key = { it.sequence }) { frame ->
                Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val label = frame.session.ifBlank { stringResource(Res.string.websocket_unnamed_session) }
                    Text(stringResource(Res.string.websocket_session_heading, frame.sessionId.toString(), label),
                        Modifier.testTag("websocket-outgoing-${frame.sequence}"), style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(Res.string.websocket_frame_summary, frame.sequence.toString(),
                        stringResource(frame.kind.label()), frame.sizeBytes.toString()), style = MaterialTheme.typography.bodyMedium)
                    Text(Instant.fromEpochMilliseconds(frame.timestampMillis).toString(), style = MaterialTheme.typography.labelMedium)
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun WebSocketSessionRow(session: WebSocketSessionObservation) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp).testTag("websocket-session-${session.id}"),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val label = session.label.ifBlank { stringResource(Res.string.websocket_unnamed_session) }
        Text(stringResource(Res.string.websocket_session_heading, session.id.toString(), label),
            style = MaterialTheme.typography.titleSmall)
        if (session.recordingInterrupted) Text(stringResource(Res.string.websocket_session_interrupted))
        val handlerLabel = when (session.handler) {
            WebSocketHandlerState.Running -> if (session.recordingInterrupted)
                Res.string.websocket_handler_end_unknown else Res.string.websocket_handler_entered
            WebSocketHandlerState.Returned -> Res.string.websocket_handler_returned
            WebSocketHandlerState.Cancelled -> Res.string.websocket_handler_cancelled
            WebSocketHandlerState.Failed -> Res.string.websocket_handler_failed
        }
        Text(stringResource(handlerLabel), style = MaterialTheme.typography.bodyMedium)
        val close = when (val evidence = session.close) {
            WebSocketCloseReport.NotObserved -> stringResource(Res.string.websocket_close_not_observed)
            WebSocketCloseReport.Unavailable -> stringResource(Res.string.websocket_close_unavailable)
            is WebSocketCloseReport.Reported -> stringResource(Res.string.websocket_close_reported, evidence.code.toString())
        }
        Text(close, style = MaterialTheme.typography.bodyMedium)
        Text(Instant.fromEpochMilliseconds(session.enteredAtMillis).toString(), style = MaterialTheme.typography.labelMedium)
    }
}

private fun WebSocketFrameKind.label() = when (this) {
    WebSocketFrameKind.Text -> Res.string.websocket_text
    WebSocketFrameKind.Binary -> Res.string.websocket_binary
    WebSocketFrameKind.Close -> Res.string.websocket_close
    WebSocketFrameKind.Ping -> Res.string.websocket_ping
    WebSocketFrameKind.Pong -> Res.string.websocket_pong
}
