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

@Composable
private fun WebSocketContent(mothlight: Mothlight, modifier: Modifier) {
    val frames by mothlight.webSockets.frames.collectAsState()
    var selected by remember { mutableLongStateOf(0L) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(Res.string.websocket_hint), style = MaterialTheme.typography.bodySmall)
        if (frames.isEmpty()) Text(stringResource(Res.string.websocket_empty))
        LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("websocket-frames")) {
            items(frames.asReversed(), key = { it.sequence }) { frame ->
                Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(frame.session.ifBlank { stringResource(Res.string.websocket_unnamed_session) },
                        Modifier.testTag("websocket-frame-${frame.sequence}"), style = MaterialTheme.typography.titleSmall)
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

private fun WebSocketFrameKind.label() = when (this) {
    WebSocketFrameKind.Text -> Res.string.websocket_text
    WebSocketFrameKind.Binary -> Res.string.websocket_binary
    WebSocketFrameKind.Close -> Res.string.websocket_close
    WebSocketFrameKind.Ping -> Res.string.websocket_ping
    WebSocketFrameKind.Pong -> Res.string.websocket_pong
}
