#!/usr/bin/env python3
"""Check that each PIT mutant is killed or matches a reviewed equivalence."""

import argparse
from collections import Counter
import hashlib
import json
from pathlib import Path
import xml.etree.ElementTree as ET


# Match the bytecode site as well as the method and line; descriptions alone
# are ambiguous when multiple branches are compiled onto one source line.
IDENTITY = (
    "sourceFile",
    "mutatedClass",
    "mutatedMethod",
    "methodDescription",
    "lineNumber",
    "mutator",
    "indexes/index",
    "blocks/block",
    "description",
)


def mutation_key(mutation):
    values = tuple(tuple(child.text for child in mutation.findall(key)) for key in IDENTITY)
    if any(len(value) != 1 or not value[0] for value in values):
        raise ValueError("PIT mutation is missing a component of its identity")
    return tuple(value[0] for value in values)


def read_allowances(reviews, repo_root):
    allowances = {}
    for review in json.loads(reviews.read_text(encoding="utf-8")):
        fields = review["mutation"]
        key = tuple(fields[field] for field in IDENTITY)
        source = repo_root / review["source"]
        digest = hashlib.sha256(source.read_text(encoding="utf-8").encode("utf-8")).hexdigest()
        if source.name != fields["sourceFile"] or digest != review["source_sha256"]:
            raise ValueError(f"reviewed equivalence needs re-checking: {source}")
        if key in allowances or not review["reason"].strip():
            raise ValueError(f"duplicate or unexplained equivalence: {key}")
        allowances[key] = review["reason"]
    return allowances


def review_mutations(report, reviews, repo_root):
    root = ET.parse(report).getroot()
    mutants = root.findall("mutation")
    if root.tag != "mutations" or not mutants:
        raise ValueError("expected a non-empty PIT mutations report")

    allowances = read_allowances(reviews, repo_root)

    counts = Counter(mutant.get("status", "UNKNOWN") for mutant in mutants)
    reviewed = 0
    failures = []
    for mutant in mutants:
        status = mutant.get("status", "UNKNOWN")
        if status == "KILLED":
            continue
        key = mutation_key(mutant)
        if status == "SURVIVED" and key in allowances:
            reviewed += 1
            print(f"Reviewed equivalence: {key[0]}:{key[4]}: {allowances.pop(key)}")
        else:
            failures.append(f"{status}: {key[0]}:{key[4]} {key[2]} [{key[6]}] ({key[8]})")

    if allowances:
        failures.append(f"{len(allowances)} equivalence reviews did not match a surviving mutant")
    print(f"{counts['KILLED']}/{len(mutants)} killed; {reviewed} reviewed equivalent")
    print("PIT status counts:", ", ".join(f"{key}={value}" for key, value in sorted(counts.items())))
    for failure in failures:
        print(failure)
    return not failures


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("report", type=Path)
    parser.add_argument("equivalences", type=Path)
    args = parser.parse_args()
    try:
        return 0 if review_mutations(args.report, args.equivalences, Path(__file__).resolve().parents[1]) else 1
    except (OSError, ValueError, KeyError, TypeError, ET.ParseError) as error:
        parser.exit(1, f"Mutation report check failed: {error}\n")


if __name__ == "__main__":
    raise SystemExit(main())
