#!/usr/bin/env python3
"""Summarise JUnit XML results: per-class time, counts, skipped. Usage: test_times.py <results-dir> [out.json]"""
import sys, json, glob, os
import xml.etree.ElementTree as ET
d = sys.argv[1]
rows = []
tot = {"tests": 0, "skipped": 0, "failures": 0, "errors": 0, "time": 0.0}
for f in glob.glob(os.path.join(d, "*.xml")):
    r = ET.parse(f).getroot()
    t, s, fl, e, tm = int(r.get("tests")), int(r.get("skipped")), int(r.get("failures")), int(r.get("errors")), float(r.get("time"))
    cases = [(c.get("name"), float(c.get("time")), c.find("skipped") is not None) for c in r.findall("testcase")]
    rows.append({"class": r.get("name"), "tests": t, "skipped": s, "failures": fl, "errors": e, "time": tm, "cases": cases})
    for k, v in zip(["tests", "skipped", "failures", "errors", "time"], [t, s, fl, e, tm]):
        tot[k] += v
rows.sort(key=lambda x: -x["time"])
print(f"classes={len(rows)} tests={tot['tests']} skipped={tot['skipped']} failures={tot['failures']} errors={tot['errors']} sum_time={tot['time']:.1f}s")
for r in rows[:40]:
    print(f"{r['time']:8.2f}s {r['tests']:4d} tests {r['skipped']:3d} skip  {r['class']}")
if len(sys.argv) > 2:
    json.dump({"total": tot, "classes": rows}, open(sys.argv[2], "w"), indent=1)
