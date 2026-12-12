package io.github.mothlight.leaks

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class LeakKind { Application, Library }

/** Field metadata is optional. Leave it empty for non-field edges or unknown ownership. */
data class LeakReference(
    val originClass: String,
    val reference: String,
    val suspect: Boolean,
    val declaringClass: String = "",
    val isStaticField: Boolean = false,
)

/** One representative path in an analyzer-reported group. No heap contents or live objects. */
data class LeakFinding(
    val kind: LeakKind,
    val retainedClass: String,
    val instances: Int,
    val root: String,
    val references: List<LeakReference>,
    val omittedReferences: Int = 0,
)

sealed interface LeakSnapshot {
    data object NotAnalyzed : LeakSnapshot
    data object AnalysisFailed : LeakSnapshot
    data class Analyzed(val findings: List<LeakFinding>, val omittedGroups: Int) : LeakSnapshot
}

/** One host-owned, in-memory analysis snapshot. This does not start watching objects or take heap dumps. */
class LeakResults {
    private val current = MutableStateFlow<LeakSnapshot>(LeakSnapshot.NotAnalyzed)
    val snapshot = current.asStateFlow()

    fun replace(findings: List<LeakFinding>, omittedGroups: Int = 0) {
        current.value = LeakSnapshot.Analyzed(findings.take(groupLimit).map { finding ->
            finding.copy(
                retainedClass = finding.retainedClass.identifier(),
                instances = finding.instances.coerceAtLeast(1),
                root = finding.root.identifier(),
                references = finding.references.take(pathLimit).map {
                    it.copy(
                        originClass = it.originClass.identifier(),
                        reference = it.reference.identifier(),
                        declaringClass = it.declaringClass.identifier(),
                    )
                },
                omittedReferences = omitted(finding.omittedReferences, finding.references.size, pathLimit),
            )
        }, omitted(omittedGroups, findings.size, groupLimit))
    }

    fun analysisFailed() { current.value = LeakSnapshot.AnalysisFailed }
    fun clear() { current.value = LeakSnapshot.NotAnalyzed }
}

internal const val groupLimit = 40
internal const val pathLimit = 48

private fun omitted(reported: Int, size: Int, limit: Int): Int =
    (reported.coerceAtLeast(0).toLong() + (size - limit).coerceAtLeast(0)).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

private fun String.identifier(): String =
    if (length in 1..160 && all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it in "_.$[]<>-;" }) this
    else ""
