#!/usr/bin/env python3
"""Compares two JaCoCo XML reports (docs/testing.md "Evidence").

Prints the totals of both, then every line covered before and not after and every line that lost covered branches.
Exits 1 when anything was lost, so it can gate a test removal.

    python3 scripts/tests/coverage_diff.py before.xml after.xml
"""
import sys
import xml.etree.ElementTree as ET


def load(path):
    root = ET.parse(path).getroot()
    lines, totals = {}, {}
    for counter in root.findall("counter"):
        covered, missed = int(counter.get("covered")), int(counter.get("missed"))
        totals[counter.get("type")] = (covered, covered + missed)
    for package in root.iter("package"):
        for source in package.iter("sourcefile"):
            key = package.get("name") + "/" + source.get("name")
            lines[key] = {int(l.get("nr")): (int(l.get("ci")), int(l.get("cb"))) for l in source.iter("line")}
    return lines, totals


def main():
    before, before_totals = load(sys.argv[1])
    after, after_totals = load(sys.argv[2])
    for kind in ("LINE", "BRANCH", "INSTRUCTION"):
        (c1, t1), (c2, t2) = before_totals[kind], after_totals[kind]
        print(f"{kind:12s} {c1}/{t1} ({100 * c1 / t1:.2f}%) -> {c2}/{t2} ({100 * c2 / t2:.2f}%)  {c2 - c1:+d}")
    lost = 0
    for source in sorted(before):
        entries = []
        for number, (instructions, branches) in sorted(before[source].items()):
            instructions_after, branches_after = after.get(source, {}).get(number, (0, 0))
            if instructions > 0 and instructions_after == 0:
                entries.append(f"{number}:line")
            elif branches_after < branches:
                entries.append(f"{number}:branch{branches}->{branches_after}")
        if entries:
            lost += len(entries)
            print(source, " ".join(entries))
    print(f"{lost} lines lost coverage")
    sys.exit(1 if lost else 0)


if __name__ == "__main__":
    main()
