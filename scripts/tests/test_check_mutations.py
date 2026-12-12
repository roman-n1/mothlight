import contextlib
import hashlib
import io
import json
from pathlib import Path
import tempfile
import unittest
import xml.etree.ElementTree as ET

from scripts.check_mutations import IDENTITY, review_mutations


def mutant(status, index=75):
    return {
        "sourceFile": "Sample.kt",
        "mutatedClass": "demo.SampleKt",
        "mutatedMethod": "identifier",
        "methodDescription": "(Ljava/lang/String;)Ljava/lang/String;",
        "lineNumber": "67",
        "mutator": "boundary",
        "indexes/index": str(index),
        "blocks/block": "18",
        "description": "changed conditional boundary",
    }, status


class MutationReportTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.root = Path(directory.name)
        self.report = self.root / "mutations.xml"
        self.reviews = self.root / "equivalents.json"
        self.reviews.write_text("[]", encoding="utf-8")

    def write_report(self, *entries):
        root = ET.Element("mutations")
        for fields, status in entries:
            node = ET.SubElement(root, "mutation", status=status)
            for path in IDENTITY:
                parent = node
                for name in path.split("/"):
                    parent = ET.SubElement(parent, name)
                parent.text = fields[path]
        ET.ElementTree(root).write(self.report, encoding="utf-8")

    def review(self, fields):
        source = self.root / fields["sourceFile"]
        source.write_text("reviewed code\n", encoding="utf-8")
        self.reviews.write_text(json.dumps([{
            "source": source.name,
            "source_sha256": hashlib.sha256(source.read_bytes()).hexdigest(),
            "mutation": fields,
            "reason": "Equivalent on all inputs.",
        }]), encoding="utf-8")
        return source

    def check(self):
        captured = io.StringIO()
        with contextlib.redirect_stdout(captured):
            valid = review_mutations(self.report, self.reviews, self.root)
        return valid, captured.getvalue()

    def test_equivalent_is_not_counted_as_killed(self):
        equivalent = mutant("SURVIVED")
        self.review(equivalent[0])
        self.write_report(equivalent, mutant("KILLED", 76))
        valid, output = self.check()
        self.assertTrue(valid)
        self.assertIn("1/2 killed; 1 reviewed equivalent", output)

    def test_timeout_uncovered_and_different_survivor_are_not_accepted(self):
        equivalent = mutant("SURVIVED")
        self.review(equivalent[0])
        self.write_report(
            equivalent, mutant("TIMED_OUT", 76), mutant("NO_COVERAGE", 77), mutant("SURVIVED", 78),
        )
        valid, output = self.check()
        self.assertFalse(valid)
        self.assertIn("TIMED_OUT: Sample.kt:67 identifier [76]", output)
        self.assertIn("NO_COVERAGE: Sample.kt:67 identifier [77]", output)
        self.assertIn("SURVIVED: Sample.kt:67 identifier [78]", output)

    def test_stale_review_fails_even_if_every_mutant_is_killed(self):
        killed = mutant("KILLED")
        source = self.review(killed[0])
        self.write_report(killed)
        self.assertFalse(self.check()[0])
        source.write_text("changed source\n", encoding="utf-8")
        with self.assertRaisesRegex(ValueError, "equivalence needs re-checking"):
            self.check()

    def test_empty_report_fails(self):
        self.write_report()
        with self.assertRaisesRegex(ValueError, "non-empty"):
            self.check()
