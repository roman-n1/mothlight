#!/usr/bin/env python3
"""Gate the PIT mutants on changed JVM Kotlin lines, without judging legacy lines."""

import argparse
from collections import Counter, defaultdict
from pathlib import Path, PurePosixPath
import re
import shutil
import subprocess
import xml.etree.ElementTree as ET

if __package__:
    from .check_mutations import mutation_key, read_allowances
    from .jvm_source_file import identity
else:
    from check_mutations import mutation_key, read_allowances
    from jvm_source_file import identity


JVM_SOURCE_SETS = {"commonMain", "jvmMain", "jvmAndroidMain", "sharkMain", "main"}
PLATFORM_SOURCE_SETS = {"androidMain", "iosMain", "jsMain", "wasmJsMain"}
PACKAGE = re.compile(r"(?m)^\s*package\s+([A-Za-z_]\w*(?:\.[A-Za-z_]\w*)*)\s*(?:;|$)")
HUNK = re.compile(r"(?m)^@@ -\d+(?:,\d+)? \+(\d+)(?:,(\d+))? @@")
ANDROID_ONLY = {"mothlight-android", "sample-android"}
FULL_COMPONENTS = {
    "websocket-lifecycle": ("mothlight-core/src/commonMain/kotlin/io/github/mothlight/WebSocketLifecycle.kt",),
    "websocket-trace": ("mothlight-core/src/commonMain/kotlin/io/github/mothlight/WebSocketTrace.kt",),
    "room-subscriptions": ("mothlight-core/src/commonMain/kotlin/io/github/mothlight/RoomSubscriptions.kt",),
    "http-recorder": ("mothlight-core/src/commonMain/kotlin/io/github/mothlight/NetworkInspector.kt",),
    "live-operations": ("mothlight-core/src/commonMain/kotlin/io/github/mothlight/OperationComparison.kt",),
    "sql-trace": ("mothlight-core/src/commonMain/kotlin/io/github/mothlight/SqlTraceRecorder.kt",),
    "settings": ("mothlight-core/src/commonMain/kotlin/io/github/mothlight/LocalSettings.kt",),
    "reports": (
        "mothlight-core/src/commonMain/kotlin/io/github/mothlight/ReportComparison.kt",
        "mothlight-core/src/commonMain/kotlin/io/github/mothlight/ReportImport.kt",
        "mothlight-core/src/commonMain/kotlin/io/github/mothlight/OperationReport.kt",
        "mothlight-core/src/commonMain/kotlin/io/github/mothlight/IncidentReport.kt",
    ),
}


def git(root, *args):
    return subprocess.check_output(["git", "-C", str(root), *args], text=True)


def postimage_lines(diff):
    lines = set()
    for start, count in HUNK.findall(diff):
        first, length = int(start), int(count or 1)
        if length == 0:
            # At a pure removal, still judge any surviving adjacent behavior.
            lines.update({max(first, 1), first + 1})
        else:
            lines.update(range(first, first + length))
    return lines


def source_kind(path):
    parts = PurePosixPath(path).parts
    if len(parts) < 5 or parts[1] != "src" or parts[3] not in {"kotlin", "java"}:
        return None
    module, _, source_set = parts[:3]
    if "Test" in source_set or source_set == "test":
        return None
    if source_set in PLATFORM_SOURCE_SETS or module in ANDROID_ONLY:
        return "platform"
    if source_set not in JVM_SOURCE_SETS or not path.endswith(".kt"):
        return "unknown"
    return "jvm"


def plan(root, base, head):
    fork = git(root, "merge-base", base, head).strip()
    changed = git(root, "diff", "--name-only", "-z", "--no-renames", "--diff-filter=AMT", fork, head)
    targets, platform = defaultdict(dict), []
    for path in filter(None, changed.split("\0")):
        if not path.endswith((".kt", ".java")):
            continue
        kind = source_kind(path)
        if kind == "platform":
            platform.append(path)
        elif kind == "unknown":
            raise ValueError(f"Unclassified production source; declare its test runtime: {path}")
        elif kind == "jvm":
            file = root / path
            module = file.relative_to(root).parts[0]
            text = file.read_text(encoding="utf-8")
            package = PACKAGE.search(text)
            lines = postimage_lines(git(root, "diff", "--no-ext-diff", "--no-color", "--unified=0", fork, head, "--", path))
            if not package or not lines:
                raise ValueError(f"Cannot identify the JVM package or changed lines for {path}")
            key = package.group(1), file.name
            if key in targets[module]:
                raise ValueError(f"Ambiguous source file in {module}: {key}")
            for other in (root / module / "src").rglob(file.name):
                other_path = other.relative_to(root).as_posix()
                if other != file and source_kind(other_path) == "jvm":
                    other_package = PACKAGE.search(other.read_text(encoding="utf-8"))
                    if other_package and other_package.group(1) == key[0]:
                        raise ValueError(f"Ambiguous PIT source identity: {path} and {other_path}")
            targets[module][key] = path, lines
    return targets, platform


def include_full_components(root, targets, components):
    for component in components:
        for path in FULL_COMPONENTS[component]:
            file = root / path
            package = PACKAGE.search(file.read_text(encoding="utf-8"))
            if not package or source_kind(path) != "jvm":
                raise ValueError(f"Unclassified full-component JVM source: {path}")
            module = PurePosixPath(path).parts[0]
            key = package.group(1), file.name
            scope = targets.setdefault(module, {})
            if key in scope and scope[key][0] != path:
                raise ValueError(f"Ambiguous full-component PIT source identity: {path}")
            # No line restriction: this scope is already at zero real survivors.
            scope[key] = path, None


def review_report(module, report, targets, allowances):
    root = ET.parse(report).getroot()
    mutants = root.findall("mutation")
    if root.tag != "mutations" or not mutants:
        raise ValueError(f"{module}: expected a non-empty PIT report")
    seen_files = set()
    counts = Counter()
    failures = []
    for mutant in mutants:
        cls = mutant.findtext("mutatedClass", "")
        package = cls.rpartition(".")[0]
        key = package, mutant.findtext("sourceFile", "")
        if key not in targets:
            continue
        seen_files.add(key)
        path, lines = targets[key]
        line = int(mutant.findtext("lineNumber", "0"))
        if lines is not None and line not in lines:
            continue
        parameters = mutant.findtext("methodDescription", "").partition(")")[0]
        if "Landroidx/compose/runtime/Composer;" in parameters:
            counts["COMPOSE_RENDERING_NOT_MEASURED"] += 1
            continue
        status = mutant.get("status", "UNKNOWN")
        counts[status] += 1
        if status != "KILLED":
            identity = mutation_key(mutant)
            if status == "SURVIVED" and identity in allowances:
                counts["REVIEWED_EQUIVALENT"] += 1
            else:
                failures.append(f"{path}:{line} {status} {mutant.findtext('description')}")
    for key in targets.keys() - seen_files:
        path, _ = targets[key]
        failures.append(f"{path}: PIT produced no mutants in this source file; check compilation/scope")
    return counts, failures


def runtimes(module):
    return "test" if module.startswith(("mothlight-rxjava", "sample-")) else "jvmTest"


def find_classes(class_dir, files):
    classes = defaultdict(list)
    for path in sorted(class_dir.rglob("*.class")):
        cls, source = identity(path)
        key = cls.rpartition(".")[0], source
        if key in files:
            classes[key].append(cls)
    for key in files.keys() - classes.keys():
        raise ValueError(f"No JVM class could be matched to {files[key][0]}")
    return sorted({cls for matches in classes.values() for cls in matches})


def run(root, targets):
    failures = []
    for module, files in sorted(targets.items()):
        report_dir = root / module / "build/reports/pitest-diff"
        if report_dir.is_dir():
            shutil.rmtree(report_dir)
        jvm = runtimes(module) == "jvmTest"
        cli = ["./gradlew", "--console=plain", "--no-configuration-cache"]
        compiler = "compileKotlinJvm" if jvm else "compileKotlin"
        subprocess.run(cli + [f":{module}:{compiler}"], cwd=root, check=True)
        suffix = "jvm/main" if jvm else "main"
        class_dir = root / module / "build/classes/kotlin" / suffix
        classes = find_classes(class_dir, files)
        projects = cli + [
            f":{module}:pitestDiff", f"-PmothlightMutationModule={module}",
            f"-PmothlightMutationTest={runtimes(module)}",
            "-PmothlightMutationClasses=" + ",".join(classes),
        ]
        subprocess.run(projects, cwd=root, check=True)
        allow_file = root / module / "pitest-equivalents.json"
        allowances = read_allowances(allow_file, root) if allow_file.is_file() else {}
        stats, problems = review_report(module, report_dir / "mutations.xml", files, allowances)
        print(f"{module}: {dict(stats)}; checked the selected JVM scope", flush=True)
        failures.extend(problems)
    for problem in failures:
        print(problem, flush=True)
    return 1 if failures else 0


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base")
    parser.add_argument("--full-component", action="append", choices=sorted(FULL_COMPONENTS), default=[])
    parser.add_argument("--head", default="HEAD")
    parser.add_argument("--plan", action="store_true")
    args = parser.parse_args()
    if not args.base and not args.full_component:
        parser.error("provide --base or --full-component")
    root = Path(__file__).resolve().parents[1]
    try:
        # Select the actual compiled checkout, not a stale report or a different tree.
        if git(root, "rev-parse", args.head).strip() != git(root, "rev-parse", "HEAD").strip():
            raise ValueError("--head must name the checked-out revision")
        if not args.plan and git(root, "status", "--porcelain").strip():
            raise ValueError("Commit or stash working tree changes before running the diff gate")
        targets, platform = plan(root, args.base, args.head) if args.base else ({}, [])
        if args.full_component:
            include_full_components(root, targets, args.full_component)
        for path in platform:
            print(f"Platform-only; not measured by JVM PIT: {path}")
        for module, files in sorted(targets.items()):
            for path, lines in files.values():
                scope = "full file" if lines is None else f"{len(lines)} changed lines"
                print(f"{module}: {path}: {scope}")
        if not targets:
            print("No JVM Kotlin sources selected.")
        return 0 if args.plan else run(root, targets)
    except (OSError, ValueError, KeyError, ET.ParseError, subprocess.CalledProcessError) as error:
        parser.exit(1, f"Mutation diff failed: {error}\n")


if __name__ == "__main__":
    raise SystemExit(main())
