package io.github.mothlight.compose

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.mothlight.CapturedBody
import io.github.mothlight.NetworkTransaction
import io.github.mothlight.compose.resources.*
import org.jetbrains.compose.resources.stringResource

internal enum class CapturedTextComparison { Matches, Differs, Unavailable }

internal fun compareCapturedText(first: CapturedBody, second: CapturedBody): CapturedTextComparison = when {
    first !is CapturedBody.Text || second !is CapturedBody.Text -> CapturedTextComparison.Unavailable
    first.value == second.value -> CapturedTextComparison.Matches
    else -> CapturedTextComparison.Differs
}

@Composable
internal fun HttpComparisonContent(first: NetworkTransaction, second: NetworkTransaction, interrupted: Set<String>, modifier: Modifier) {
    val firstPaused = first.id in interrupted
    val secondPaused = second.id in interrupted
    val unknown = stringResource(Res.string.http_capture_outcome_unknown)
    Column(modifier.testTag("http-comparison").verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(Res.string.http_comparison_title), style = MaterialTheme.typography.titleSmall)
        Text(stringResource(Res.string.http_comparison_scope), style = MaterialTheme.typography.bodySmall)
        ComparisonValues(
            stringResource(Res.string.http_comparison_baseline, first.sequenceNumber.toString()),
            stringResource(Res.string.http_comparison_current, second.sequenceNumber.toString()),
            "http-compare-records",
        )
        ComparisonField(stringResource(Res.string.http_url), "${first.method} ${first.url}", "${second.method} ${second.url}", "http-compare-url")
        ComparisonField(stringResource(Res.string.http_status), httpObservationLabel(first.status, firstPaused), httpObservationLabel(second.status, secondPaused), "http-compare-status")
        ComparisonField(stringResource(Res.string.http_duration), httpDurationLabel(first.status), httpDurationLabel(second.status), "http-compare-duration")
        PayloadComparison(Res.string.request, first.requestHeaders.size.toString(), second.requestHeaders.size.toString(), first.requestBody, second.requestBody, "request")
        PayloadComparison(
            Res.string.response,
            if (firstPaused) unknown else first.responseHeaders.size.toString(),
            if (secondPaused) unknown else second.responseHeaders.size.toString(),
            first.responseBody, second.responseBody, "response",
        )
    }
}

@Composable
private fun PayloadComparison(
    title: org.jetbrains.compose.resources.StringResource,
    firstHeaderCount: String,
    secondHeaderCount: String,
    first: CapturedBody,
    second: CapturedBody,
    tag: String,
) {
    HorizontalDivider()
    Text(stringResource(title), style = MaterialTheme.typography.titleSmall)
    ComparisonField(stringResource(Res.string.http_comparison_headers), firstHeaderCount, secondHeaderCount, "http-compare-$tag-headers")
    ComparisonField(stringResource(Res.string.http_body), comparisonBodyLabel(first), comparisonBodyLabel(second), "http-compare-$tag-body")
    val comparison = remember(first, second) { compareCapturedText(first, second) }
    Text(
        stringResource(when (comparison) {
            CapturedTextComparison.Matches -> Res.string.http_comparison_body_matches
            CapturedTextComparison.Differs -> Res.string.http_comparison_body_differs
            CapturedTextComparison.Unavailable -> Res.string.http_comparison_body_unavailable
        }),
        Modifier.testTag("http-compare-$tag-result"),
        style = MaterialTheme.typography.bodySmall,
    )
}

@Composable
private fun comparisonBodyLabel(body: CapturedBody): String = when (body) {
    is CapturedBody.Text -> stringResource(Res.string.http_comparison_body_captured)
    else -> localizedBody(body)
}

@Composable
private fun ComparisonField(label: String, first: String, second: String, tag: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        ComparisonValues(first, second, tag)
    }
}

@Composable
private fun ComparisonValues(first: String, second: String, tag: String) {
    SelectionContainer {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(first, Modifier.weight(1f).testTag("$tag-baseline"), style = MaterialTheme.typography.bodyMedium)
            Text(second, Modifier.weight(1f).testTag("$tag-current"), style = MaterialTheme.typography.bodyMedium)
        }
    }
}
