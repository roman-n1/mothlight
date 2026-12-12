package io.github.mothlight.leaks

import java.io.File
import kotlin.test.*
import shark.*
import shark.LeakTraceReference.ReferenceType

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
        assertEquals(0, current.omittedGroups)
        assertEquals(2, current.findings.first().instances)
        assertEquals("STICKY_CLASS", current.findings.first().root)
        assertEquals("demo.Retained", current.findings.first().retainedClass)
        assertEquals(listOf(LeakReference("demo.Root", "held", true, "demo.Root", isStaticField = true)), current.findings.first().references)
        assertFalse("SECRET" in current.toString())
        assertFalse("Unreachable" in current.toString())
        assertFalse("hprof" in current.toString())
    }

    @Test fun distinguishesShadowedFieldsAndOnlyKeepsOwnersForFieldEdges() {
        val origin = traceObject("demo.DerivedCache", LeakTraceObject.LeakingStatus.NOT_LEAKING)
        val retained = traceObject("demo.Retained", LeakTraceObject.LeakingStatus.LEAKING)
        val trace = LeakTrace(LeakTrace.GcRootType.STICKY_CLASS, listOf(
            LeakTraceReference(origin, ReferenceType.INSTANCE_FIELD, "demo.BaseCache", "listener"),
            LeakTraceReference(origin, ReferenceType.INSTANCE_FIELD, "demo.DerivedCache", "listener"),
            LeakTraceReference(origin, ReferenceType.STATIC_FIELD, "demo.BaseCache", "listener"),
            LeakTraceReference(origin, ReferenceType.LOCAL, "demo.UnusedLocalOwner", "ignore"),
            LeakTraceReference(origin, ReferenceType.ARRAY_ENTRY, "demo.UnusedArrayOwner", "4"),
        ), retained)
        val results = LeakResults()
        results.acceptSharkAnalysis(HeapAnalysisSuccess(
            File("unused.hprof"), createdAtTimeMillis = 0, analysisDurationMillis = 1,
            metadata = emptyMap(), applicationLeaks = listOf(ApplicationLeak(listOf(trace))),
            libraryLeaks = emptyList(), unreachableObjects = emptyList(),
        ))
        val edges = assertIs<LeakSnapshot.Analyzed>(results.snapshot.value).findings.single().references
        assertEquals(List(5) { "demo.DerivedCache" }, edges.map { it.originClass })
        assertEquals(listOf("listener", "listener", "listener", "<local>", "[4]"), edges.map { it.reference })
        assertEquals(listOf("demo.BaseCache", "demo.DerivedCache", "demo.BaseCache", "", ""),
            edges.map { it.declaringClass })
        assertEquals(listOf(false, false, true, false, false), edges.map { it.isStaticField })
    }

    @Test fun boundsAndCopiesHostSuppliedMetadataAndDistinguishesEmptyFromFailure() {
        val edges = MutableList(52) { LeakReference("demo.Root", "unsafe field\nvalue", false, "unsafe\nowner") }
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
        assertEquals("", retained.references.first().declaringClass)
        results.acceptSharkAnalysis(HeapAnalysisFailure(File("private.hprof"), createdAtTimeMillis = 0,
            analysisDurationMillis = 1, exception = HeapAnalysisException(IllegalStateException("SECRET-FAILURE"))))
        assertIs<LeakSnapshot.AnalysisFailed>(results.snapshot.value)
        results.replace(emptyList())
        assertEquals(LeakSnapshot.Analyzed(emptyList(), 0), results.snapshot.value)
        results.clear()
        assertIs<LeakSnapshot.NotAnalyzed>(results.snapshot.value)
    }

    @Test fun acceptsIdentifierBoundariesAndRejectsCharactersOutsideTheAllowlist() {
        val identifiers = listOf("a", "z", "A", "Z", "0", "9", "_.$[]<>-;", "X".repeat(160))
        val notIdentifiers = listOf("", "X".repeat(161), "`", "{", "@", ":", "/", "é", "a\n", ":;")
        val results = LeakResults()
        val findings = (identifiers + notIdentifiers).map { value ->
            LeakFinding(LeakKind.Library, value, -1, value, listOf(LeakReference(value, value, false, value)))
        }
        results.replace(findings, omittedGroups = -1)
        val current = assertIs<LeakSnapshot.Analyzed>(results.snapshot.value)
        assertEquals(0, current.omittedGroups)
        val expected = identifiers + List(notIdentifiers.size) { "" }
        assertEquals(expected, current.findings.map { it.retainedClass })
        assertEquals(expected, current.findings.map { it.root })
        assertEquals(expected.map { LeakReference(it, it, false, it) }, current.findings.map { it.references.single() })
        assertTrue(current.findings.all { it.instances == 1 })
    }

    @Test fun neverReportsNegativeOmissionsAndSaturatesOverflow() {
        val edges = List(49) { LeakReference("demo.Cache", "ref", false) }
        val group = LeakFinding(LeakKind.Application, "demo.Screen", 1, "STICKY_CLASS", edges,
            omittedReferences = Int.MAX_VALUE)
        val results = LeakResults()
        results.replace(List(41) { group }, omittedGroups = Int.MAX_VALUE)
        val overflow = assertIs<LeakSnapshot.Analyzed>(results.snapshot.value)
        assertEquals(Int.MAX_VALUE, overflow.omittedGroups)
        assertEquals(Int.MAX_VALUE, overflow.findings.first().omittedReferences)
        results.replace(listOf(group.copy(references = emptyList(), omittedReferences = Int.MIN_VALUE)),
            omittedGroups = Int.MIN_VALUE)
        val negative = assertIs<LeakSnapshot.Analyzed>(results.snapshot.value)
        assertEquals(0, negative.omittedGroups)
        assertEquals(0, negative.findings.single().omittedReferences)
    }

    @Test fun countsOmittedSharkGroupsAndReferencesIncludingEmptyPaths() {
        val root = traceObject("demo.Root", LeakTraceObject.LeakingStatus.NOT_LEAKING)
        val retained = traceObject("demo.Leaked", LeakTraceObject.LeakingStatus.LEAKING)
        val full = LeakTrace(LeakTrace.GcRootType.THREAD_OBJECT, List(50) { index ->
            LeakTraceReference(root, ReferenceType.INSTANCE_FIELD, "demo.Root", "field$index")
        }, retained)
        val results = LeakResults()
        results.acceptSharkAnalysis(HeapAnalysisSuccess(
            File("unused.hprof"), createdAtTimeMillis = 0, analysisDurationMillis = 1,
            metadata = emptyMap(),
            applicationLeaks = listOf(ApplicationLeak(emptyList())) + List(41) { ApplicationLeak(listOf(full)) },
            libraryLeaks = List(3) {
                LibraryLeak(listOf(full), ReferencePattern.InstanceFieldPattern("demo.Root", "known"), "unused")
            },
            unreachableObjects = emptyList(),
        ))
        val current = assertIs<LeakSnapshot.Analyzed>(results.snapshot.value)
        assertEquals(39, current.findings.size)
        assertEquals(6, current.omittedGroups)
        val group = current.findings.first()
        assertEquals(2, group.omittedReferences)
        assertEquals((0..47).map { LeakReference("demo.Root", "field$it", false, "demo.Root") }, group.references)
    }

    private fun traceObject(name: String, status: LeakTraceObject.LeakingStatus) =
        LeakTraceObject(LeakTraceObject.ObjectType.INSTANCE, name, setOf("SECRET-OBJECT-LABEL"), status,
            "SECRET-OBJECT-REASON", retainedHeapByteSize = null, retainedObjectCount = null)
}
