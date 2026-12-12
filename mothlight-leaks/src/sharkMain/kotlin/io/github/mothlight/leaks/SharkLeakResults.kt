package io.github.mothlight.leaks

import shark.HeapAnalysis
import shark.HeapAnalysisFailure
import shark.HeapAnalysisSuccess
import shark.LeakTraceReference.ReferenceType
import shark.LibraryLeak

/** Copy bounded structural data only; the analyzer, its files and exception details stay with the host. */
fun LeakResults.acceptSharkAnalysis(analysis: HeapAnalysis) {
    when (analysis) {
        is HeapAnalysisFailure -> analysisFailed()
        is HeapAnalysisSuccess -> {
            val groupCount = analysis.applicationLeaks.size.toLong() + analysis.libraryLeaks.size
            val findings = buildList {
                for (group in analysis.allLeaks.take(groupLimit)) {
                    if (group.leakTraces.isEmpty()) continue
                    val trace = group.leakTraces.first()
                    val path = trace.referencePath
                    add(LeakFinding(
                        kind = if (group is LibraryLeak) LeakKind.Library else LeakKind.Application,
                        retainedClass = trace.leakingObject.className,
                        instances = group.leakTraces.size,
                        root = trace.gcRootType.name,
                        references = path.take(pathLimit).mapIndexed { index, edge ->
                            val name = when (edge.referenceType) {
                                ReferenceType.LOCAL -> "<local>"
                                ReferenceType.ARRAY_ENTRY -> "[${edge.referenceName}]"
                                ReferenceType.INSTANCE_FIELD, ReferenceType.STATIC_FIELD -> edge.referenceName
                            }
                            val declaringClass = when (edge.referenceType) {
                                ReferenceType.INSTANCE_FIELD, ReferenceType.STATIC_FIELD -> edge.owningClassName
                                ReferenceType.LOCAL, ReferenceType.ARRAY_ENTRY -> ""
                            }
                            LeakReference(
                                originClass = edge.originObject.className,
                                reference = name,
                                suspect = trace.referencePathElementIsSuspect(index),
                                declaringClass = declaringClass,
                                isStaticField = edge.referenceType == ReferenceType.STATIC_FIELD,
                            )
                        },
                        omittedReferences = (path.size - pathLimit).coerceAtLeast(0),
                    ))
                }
            }
            replace(findings, (groupCount - findings.size).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
        }
    }
}
