import subprocess
import tempfile
import unittest
from pathlib import Path
from xml.etree import ElementTree as ET

from scripts import mutation_diff


def mutant(source, cls, line, status, description="changed conditional boundary"):
    node = ET.Element("mutation", {"status": status})
    for name, value in {
        "sourceFile": source, "mutatedClass": cls, "lineNumber": str(line),
        "description": description, "mutatedMethod": "identifier",
        "methodDescription": "(I)I", "mutator": "Boundary",
    }.items():
        ET.SubElement(node, name).text = value
    ET.SubElement(ET.SubElement(node, "indexes"), "index").text = "75"
    ET.SubElement(ET.SubElement(node, "blocks"), "block").text = "18"
    return node


class MutationDiffTest(unittest.TestCase):
    def test_hunk_ranges_and_pure_removal(self):
        diff = "@@ -8,0 +9,2 @@ fn\n+x\n+y\n@@ -16 +18,0 @@\n-z\n@@ -23 +24 @@\n+x"
        self.assertEqual({9, 10, 18, 19, 24}, mutation_diff.postimage_lines(diff))

    def test_uses_real_git_postimage_and_reports_non_jvm_sources(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)

            def git(*args):
                return subprocess.check_output(["git", "-C", tmp, *args], text=True,
                                               stderr=subprocess.STDOUT).strip()

            git("init", "-q")
            git("config", "user.email", "test@example.invalid")
            git("config", "user.name", "test")
            path = "mothlight-x/src/commonMain/kotlin/example/Signals.kt"
            f = root / path
            f.parent.mkdir(parents=True)
            f.write_text("package example\n\nfun score() = 1\n")
            git("add", ".")
            git("commit", "-qm", "base")
            base = git("rev-parse", "HEAD")
            f.write_text("package example\n\nfun score() = 2\n")
            native = "mothlight-x/src/iosMain/kotlin/example/Native.kt"
            n = root / native
            n.parent.mkdir(parents=True)
            n.write_text("package example\n\nfun native() = 1\n")
            test = root / "mothlight-x/src/jvmTest/kotlin/example/Test.kt"
            test.parent.mkdir(parents=True)
            test.write_text("package example\n\nfun case() = 1\n")
            git("add", ".")
            git("commit", "-qm", "changes")
            planned, unmeasured = mutation_diff.plan(root, base, "HEAD")
            self.assertEqual({"mothlight-x": {("example", "Signals.kt"): (path, {3})}}, dict(planned))
            self.assertEqual([native], unmeasured)

    def test_changed_survivor_fails_unchanged_survivor_does_not(self):
        scope = {("demo", "Signals.kt"): ("source/Signals.kt", {7, 11})}
        old = mutant("Signals.kt", "demo.SignalsKt", 3, "SURVIVED")
        new = mutant("Signals.kt", "demo.SignalsKt", 7, "KILLED")
        no_coverage = mutant("Signals.kt", "demo.SignalsKt", 11, "NO_COVERAGE")
        other = mutant("Signals.kt", "elsewhere.SignalsKt", 7, "SURVIVED")
        with tempfile.TemporaryDirectory() as tmp:
            report = Path(tmp) / "mutations.xml"
            results = ET.Element("mutations")
            results.extend([old, new, other])
            ET.ElementTree(results).write(report)
            stats, failures = mutation_diff.review_report("module", report, scope, {})
            self.assertEqual({"KILLED": 1}, stats)
            self.assertEqual([], failures)
            results.append(no_coverage)
            ET.ElementTree(results).write(report)
            stats, failures = mutation_diff.review_report("module", report, scope, {})
            self.assertEqual(1, stats["NO_COVERAGE"])
            self.assertIn("source/Signals.kt:11 NO_COVERAGE", failures[0])
            self.assertEqual(1, len(failures))

    def test_full_component_also_checks_unchanged_and_inlined_mutants(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            for path in mutation_diff.FULL_COMPONENTS["reports"]:
                f = root / path
                f.parent.mkdir(parents=True, exist_ok=True)
                f.write_text("package demo\n")
            targets = {}
            mutation_diff.include_full_components(root, targets, ["reports"])
            scope = targets["mothlight-core"]
            self.assertTrue(all(lines is None for _, lines in scope.values()))
            report = root / "mutations.xml"
            results = ET.Element("mutations")
            results.extend([
                mutant("ReportComparison.kt", "demo.ReportComparisonKt", 66, "KILLED"),
                mutant("ReportImport.kt", "demo.ReportImportKt", 180, "SURVIVED"),
            ])
            ET.ElementTree(results).write(report)
            counts, failures = mutation_diff.review_report("mothlight-core", report, scope, {})
            self.assertEqual(1, counts["SURVIVED"])
            self.assertIn("ReportImport.kt:180 SURVIVED", failures[0])

    def test_missing_source_and_timeout_are_not_success(self):
        with tempfile.TemporaryDirectory() as tmp:
            report = Path(tmp) / "mutations.xml"
            results = ET.Element("mutations")
            timed_out = mutant("Signals.kt", "demo.SignalsKt", 7, "TIMED_OUT")
            results.append(timed_out)
            ET.ElementTree(results).write(report)
            scopes = {
                ("demo", "Signals.kt"): ("source/Signals.kt", {7}),
                ("demo", "Other.kt"): ("source/Other.kt", {1}),
            }
            allowances = {mutation_diff.mutation_key(timed_out): "Only for a real survivor."}
            _, failures = mutation_diff.review_report("module", report, scopes, allowances)
            self.assertTrue(any("TIMED_OUT" in error for error in failures))
            self.assertTrue(any("Other.kt: PIT produced no mutants" in error for error in failures))

    def test_exempts_composer_method_not_an_unannotated_helper_on_same_line(self):
        with tempfile.TemporaryDirectory() as tmp:
            report = Path(tmp) / "mutations.xml"
            results = ET.Element("mutations")
            rendering = mutant("Panel.kt", "demo.PanelKt", 12, "NO_COVERAGE")
            rendering.find("methodDescription").text = "(Landroidx/compose/runtime/Composer;I)V"
            helper = mutant("Panel.kt", "demo.PanelKt", 12, "SURVIVED")
            results.extend([rendering, helper])
            ET.ElementTree(results).write(report)
            scope = {("demo", "Panel.kt"): ("source/Panel.kt", {12})}
            counts, failures = mutation_diff.review_report("module", report, scope, {})
            self.assertEqual(1, counts["COMPOSE_RENDERING_NOT_MEASURED"])
            self.assertEqual(1, len(failures))
            self.assertIn("SURVIVED", failures[0])

    def test_unknown_platform_and_test_source_sets_are_distinct(self):
        self.assertEqual("platform", mutation_diff.source_kind("sample-android/src/main/kotlin/a.kt"))
        self.assertEqual("unknown", mutation_diff.source_kind("module/src/unknownMain/kotlin/a.kt"))
        self.assertIsNone(mutation_diff.source_kind("module/src/commonTest/kotlin/a.kt"))


if __name__ == "__main__":
    unittest.main()
