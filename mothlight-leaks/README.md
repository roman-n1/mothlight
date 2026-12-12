# mothlight-leaks

An opt-in, read-only viewer for completed heap analyses. It adapts the
[LeakCanary retention-path workflow](https://square.github.io/leakcanary/fundamentals-how-leakcanary-works/)
to the Mothlight panel: list and details side by side in a wide dock, or one
screen at a time in a narrow dock. It does not replace the memory usage overlay.

**Viewer:** Android, JVM 17+, iOS arm64 / arm64 simulator, JavaScript and Wasm.
**Shark adapter:** Android and JVM only. Other targets can display bounded
metadata supplied by the host; this module does not detect leaks on iOS or web.

## Connect it

Follow the [source setup](../README.md#use-from-source). In an Android app,
keep both dependencies and the wiring in the debug variant:

```kotlin
debugImplementation("io.github.roman-n1.mothlight:mothlight-leaks:1.0.0-beta.1")
debugImplementation("com.squareup.leakcanary:leakcanary-android:2.14")
```

Create one `LeakResults` per debug session, then add `leakTool(results)` to
the app's `MothlightTools`. In your debug Application, append a listener to
the host's existing LeakCanary setup without replacing the existing listeners:

```kotlin
import io.github.mothlight.leaks.LeakResults
import io.github.mothlight.leaks.acceptSharkAnalysis
import leakcanary.EventListener
import leakcanary.EventListener.Event.HeapAnalysisDone
import leakcanary.LeakCanary

fun connectLeakCanary(results: LeakResults) {
    val listener = EventListener { event ->
        if (event is HeapAnalysisDone<*>) results.acceptSharkAnalysis(event.heapAnalysis)
    }
    LeakCanary.config = LeakCanary.config.run {
        copy(eventListeners = eventListeners + listener)
    }
}
```

Register once when setting up the debug Application. This module does not
change object watching, heap-dump generation, notifications, or storage.
**The separate LeakCanary dependency can still take heap dumps locally** using
its own settings; don't add it to release builds. On JVM the same adapter can
display an existing Shark analysis, but there is no automatic JVM capture.

Groups retain the analyzer's application/library classification. The panel
shows one representative path per group and the analyzer's suspect-reference
highlights. When Shark reports a field declared on a different class, the
panel identifies that class separately from the origin object. It also labels
static fields, without assigning field metadata to local or array references.
It retains only the latest submitted analysis (at most 40 groups
and 48 references per path with omission counts). No heap path, object values,
analyzer labels/reasons, heap dump, exception details, export, or upload.
Class and field names may still identify your code. Empty means the submitted
analysis found no groups, not that the app is proven leak-free.

## Try it without a heap dump

```shell
MOTHLIGHT_LEAKS_LAB=1 ./gradlew :sample-desktop:run
```

Load the synthetic analysis and select a group. Resize the window to switch
between the list/detail dock and phone-width navigation. The lab doesn't use
the normal Leaf database, request the DEV API, run GC, or generate heap dumps.

## Mutation tests

From the repository root, with the regular build toolchain:

```shell
./gradlew :mothlight-leaks:pitest
python3 scripts/check_mutations.py mothlight-leaks/build/reports/pitest/mutations.xml mothlight-leaks/pitest-equivalents.json
```

[CI](../.github/workflows/verify.yml) runs both commands and uploads HTML and XML
as `mutation-leaks-report`. Locally, open
`mothlight-leaks/build/reports/pitest/index.html` to see the individual changes.

The pilot measures only the JVM bytecode for `LeakResults`, its identifier and
omission helpers, and `acceptSharkAnalysis`. It doesn't measure Compose, generated
data-class methods, Android lifecycle wiring, iOS, or web. PIT 1.30.2 uses its
default mutation operators and the Kotlin 0.4.0 bytecode filters. There were
30 actual kills out of 39 before strengthening the tests, and 38 out of 39
after. The remaining mutant is a reviewed equivalence, not a kill or
missing coverage: the uppercase range would accept `[`, which the existing
punctuation allowlist already accepts. Its bytecode identity and source digest
are recorded in `pitest-equivalents.json`; changing the source requires review
so stale or unrelated mutants cannot use the exception. An uncovered mutant,
timeout, or other non-killed result fails the check.
