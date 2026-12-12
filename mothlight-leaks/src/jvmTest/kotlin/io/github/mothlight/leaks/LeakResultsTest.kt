package io.github.mothlight.leaks

import java.io.File
import kotlin.test.*
import shark.*

class LeakResultsTest {
    @Test fun copiesSharkPathAndClassificationWithoutUsingAnalyzerDescriptions() {
        val retained = traceObject("demo.Retained", LeakTraceObject.LeakingStatus.LEAKING)
        val root = traceObject("demo.Root", LeakTraceObject.LeakingStatus.NOT_LEAKING)
        val trace = LeakTrace(LeakTrace.GcRootType.STICKY_CLASS, listOf(
            LeakTraceReference(root, LeakTraceReference.ReferenceType.STATIC_FIELD, "demo.Root", "held"),
        ), retained)
        val analysis = HeapAnalysisSuccess(
            File("/private/heap.hprof"), createdAtTimeMillis = 0, analysisDurationMillis = 10,
            metadata = mapOf("private" to "SECRET-METADATA"),
            applicationLeaks = listOf(ApplicationLeak(listOf(trace, trace))),
            libraryLeaks = listOf(LibraryLeak(listOf(trace),
                ReferencePattern.StaticFieldPattern("demo.Root", "held"), "SECRET-LIBRARY-REASON")),
            unreachableObjects = listOf(traceObject("demo.Unreachable", LeakTraceObject.LeakingStatus.UNKNOWN)),
        )
        val results = LeakResults()
        results.acceptSharkAnalysis(analysis)
        val current = assertIs<LeakSnapshot.Analyzed>(results.snapshot.value)
        assertEquals(listOf(LeakKind.Application, LeakKind.Library), current.findings.map { it.kind })
        assertEquals(2, current.findings.first().instances)
        assertEquals("STICKY_CLASS", current.findings.first().root)
        assertEquals("demo.Retained", current.findings.first().retainedClass)
        assertEquals(listOf(LeakReference("demo.Root", "held", true)), current.findings.first().references)
        assertFalse("SECRET" in current.toString())
        assertFalse("Unreachable" in current.toString())
        assertFalse("hprof" in current.toString())
    }

    @Test fun boundsAndCopiesHostSuppliedMetadataAndDistinguishesEmptyFromFailure() {
        val edges = MutableList(52) { LeakReference("demo.Root", "unsafe field\nvalue", false) }
        val group = LeakFinding(LeakKind.Application, "demo.Retained", 1, "STICKY_CLASS", edges, omittedReferences = 3)
        val results = LeakResults()
        assertIs<LeakSnapshot.NotAnalyzed>(results.snapshot.value)
        results.replace(List(42) { group }, omittedGroups = 2)
        edges.clear()
        val current = assertIs<LeakSnapshot.Analyzed>(results.snapshot.value)
        assertEquals(40, current.findings.size)
        assertEquals(4, current.omittedGroups)
        val retained = current.findings.first()
        assertEquals(48, retained.references.size)
        assertEquals(7, retained.omittedReferences)
        assertEquals("", retained.references.first().reference)
        results.acceptSharkAnalysis(HeapAnalysisFailure(File("private.hprof"), createdAtTimeMillis = 0,
            analysisDurationMillis = 1, exception = HeapAnalysisException(IllegalStateException("SECRET-FAILURE"))))
        assertIs<LeakSnapshot.AnalysisFailed>(results.snapshot.value)
        results.replace(emptyList())
        assertEquals(LeakSnapshot.Analyzed(emptyList(), 0), results.snapshot.value)
        results.clear()
        assertIs<LeakSnapshot.NotAnalyzed>(results.snapshot.value)
    }

    private fun traceObject(name: String, status: LeakTraceObject.LeakingStatus) =
        LeakTraceObject(LeakTraceObject.ObjectType.INSTANCE, name, setOf("SECRET-OBJECT-LABEL"), status,
            "SECRET-OBJECT-REASON", retainedHeapByteSize = null, retainedObjectCount = null)
}
