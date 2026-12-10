package io.github.mothlight.compose

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.mothlight.Mothlight
import io.github.mothlight.RoomSubscriptionKind
import io.github.mothlight.RoomSubscriptionStatus
import io.github.mothlight.compose.resources.*
import org.jetbrains.compose.resources.stringResource

/** Opt-in diagnostics for observed Room streams. Does not subscribe to the app's DAO flows. */
fun roomSubscriptionsTool(mothlight: Mothlight, id: String = "room-subscriptions"): MothlightTool =
    MothlightTool(id, { stringResource(Res.string.room_subscriptions) }) { modifier ->
        RoomSubscriptionsContent(mothlight, modifier)
    }

@Composable
private fun RoomSubscriptionsContent(mothlight: Mothlight, modifier: Modifier) {
    val diagnostics by mothlight.roomSubscriptions.diagnostics.collectAsState()
    val snapshot = diagnostics.snapshot
    Column(modifier.testTag("room-subscriptions"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(Res.string.room_subscriptions_hint), style = MaterialTheme.typography.bodySmall)
        if (!snapshot.recording) {
            Text(stringResource(Res.string.room_subscriptions_recording_paused), style = MaterialTheme.typography.bodySmall)
        }
        if (snapshot.records.isEmpty()) {
            Text(stringResource(Res.string.room_subscriptions_empty), style = MaterialTheme.typography.bodyMedium)
        } else {
            LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                items(snapshot.records.asReversed(), key = { it.id }) { record ->
                    Column(
                        Modifier.fillMaxWidth().testTag("room-subscription:${record.id}").padding(vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(record.label, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(
                            stringResource(Res.string.room_subscription_identity, record.id.toString(), stringResource(record.kind.label())),
                            style = MaterialTheme.typography.labelMedium,
                        )
                        Text(
                            stringResource(record.status.label()),
                            Modifier.testTag("room-subscription-status:${record.id}"),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            stringResource(Res.string.room_subscription_emissions, record.emissions.toString()),
                            Modifier.testTag("room-subscription-emissions:${record.id}"),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        if (record.id in diagnostics.burstIds) {
                            Text(
                                stringResource(Res.string.room_subscription_burst),
                                Modifier.testTag("room-subscription-burst:${record.id}"),
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                        val activeWithLabel = diagnostics.sharedActiveLabels[record.label] ?: 0
                        if (record.status == RoomSubscriptionStatus.Active && activeWithLabel > 1) {
                            Text(
                                stringResource(Res.string.room_subscription_shared_label, activeWithLabel.toString()),
                                Modifier.testTag("room-subscription-shared-label:${record.id}"),
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                    HorizontalDivider()
                }
            }
        }
    }
}

private fun RoomSubscriptionKind.label() = when (this) {
    RoomSubscriptionKind.Flow -> Res.string.room_subscription_flow
    RoomSubscriptionKind.RxObservable -> Res.string.room_subscription_rx_observable
    RoomSubscriptionKind.RxFlowable -> Res.string.room_subscription_rx_flowable
}

private fun RoomSubscriptionStatus.label() = when (this) {
    RoomSubscriptionStatus.Active -> Res.string.room_subscription_active
    RoomSubscriptionStatus.Completed -> Res.string.room_subscription_completed
    RoomSubscriptionStatus.Cancelled -> Res.string.room_subscription_cancelled
    RoomSubscriptionStatus.UpstreamFailed -> Res.string.room_subscription_upstream_failed
    RoomSubscriptionStatus.CollectorFailed -> Res.string.room_subscription_collector_failed
    RoomSubscriptionStatus.RecordingPaused -> Res.string.room_subscription_paused
}
