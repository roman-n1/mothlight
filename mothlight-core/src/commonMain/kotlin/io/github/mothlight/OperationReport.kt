package io.github.mothlight

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

enum class OperationReportLabels { Omit, Include }

/**
 * A readable, versioned report of this one already-recorded operation. By default
 * it omits even host-provided labels; it never includes other operations, live
 * logs, payloads, exception messages or wall-clock timestamps.
 */
fun OperationSnapshot.exportReport(labels: OperationReportLabels = OperationReportLabels.Omit): String {
    val retained = steps.takeLast(REPORT_STEP_LIMIT)
    val report = buildJsonObject {
        put("format", "mothlight.operation/1")
        put("operationId", id.value)
        put("status", status.name.lowercase())
        put("elapsedMillis", elapsedMillis)
        put("omittedSteps", recordedStepCount.coerceAtLeast(retained.size.toLong()) - retained.size)
        if (labels == OperationReportLabels.Include) put("label", label.take(REPORT_LABEL_LIMIT))
        putJsonArray("steps") {
            retained.forEach { step ->
                addJsonObject {
                    put("sequence", step.sequence)
                    put("outcome", step.outcome.name.lowercase())
                    put("elapsedMillis", step.elapsedMillis)
                    if (labels == OperationReportLabels.Include) put("label", step.label.take(REPORT_LABEL_LIMIT))
                }
            }
        }
    }
    return operationReportJson.encodeToString(JsonObject.serializer(), report)
}

private val operationReportJson = Json { prettyPrint = true }
private const val REPORT_STEP_LIMIT = 128
private const val REPORT_LABEL_LIMIT = 120
