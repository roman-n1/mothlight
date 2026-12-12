import struct
import tempfile
import unittest
from pathlib import Path

from scripts.jvm_source_file import identity
from scripts.mutation_diff import find_classes


def class_bytes(internal_name, source):
    def u2(n):
        return struct.pack(">H", n)

    def utf8(s):
        raw = s.encode("utf-8")
        return b"\x01" + u2(len(raw)) + raw

    return (
        b"\xca\xfe\xba\xbe" + u2(0) + u2(61) + u2(7)  # header, pool count
        + utf8(internal_name) + b"\x07" + u2(1)
        + utf8("java/lang/Object") + b"\x07" + u2(3)
        + utf8("SourceFile") + utf8(source)
        + u2(1) + u2(2) + u2(4)  # flags, this, super
        + u2(0) + u2(0) + u2(0)  # no interfaces, fields, methods
        + u2(1) + u2(5) + struct.pack(">I", 2) + u2(6)
    )


class JvmSourceFileTest(unittest.TestCase):
    def test_exact_package_and_source_identity_not_misleading_filename(self):
        with tempfile.TemporaryDirectory() as tmp:
            directory = Path(tmp)
            for i, name in enumerate(("demo/Owner", "demo/Owner$Nested", "other/Owner")):
                (directory / f"file-{i}.class").write_bytes(class_bytes(name, "A.kt"))
            self.assertEqual(("demo.Owner", "A.kt"), identity(directory / "file-0.class"))
            self.assertEqual(
                ["demo.Owner", "demo.Owner$Nested"],
                find_classes(directory, {("demo", "A.kt"): ("project/src/A.kt", {7})}),
            )

    def test_invalid_bytecode_does_not_get_silently_ignored(self):
        with tempfile.TemporaryDirectory() as tmp:
            directory = Path(tmp)
            (directory / "Broken.class").write_bytes(b"\xca\xfe\xba\xbe")
            with self.assertRaisesRegex(ValueError, "Truncated JVM class file"):
                find_classes(directory, {("demo", "A.kt"): ("project/src/A.kt", {7})})

    def test_a_source_with_no_matching_compiled_class_fails_closed(self):
        with tempfile.TemporaryDirectory() as tmp:
            directory = Path(tmp)
            with self.assertRaisesRegex(ValueError, "No JVM class could be matched"):
                find_classes(directory, {("demo", "A.kt"): ("project/src/A.kt", {7})})


if __name__ == "__main__":
    unittest.main()
