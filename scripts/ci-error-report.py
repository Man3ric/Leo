#!/usr/bin/env python3
"""Extract the interesting part of a Gradle log.

CI annotates a build failure with the base64 of this report, so the useful
lines have to survive without the full job log: compiler diagnostics, then
Gradle's own "What went wrong" block, then the tail.
"""
import re
import sys

path = sys.argv[1] if len(sys.argv) > 1 else "gradle-build.log"
with open(path, errors="replace") as handle:
    lines = handle.read().splitlines()

report = []

# 1. Compiler diagnostics.
diagnostics = [line for line in lines if re.match(r"^\s*e: ", line)]
report += diagnostics[:80]

# 2. Gradle's own explanation: everything from the FAILURE banner onwards.
start = None
for index, line in enumerate(lines):
    if line.startswith("FAILURE:") or "What went wrong" in line:
        start = index
        break

if start is not None:
    if report:
        report.append("")
    report += lines[start:start + 120]

# 3. Nothing matched: the tail is all we have.
if not report:
    report = lines[-120:]

if not report:
    report = ["(the log was empty)"]

print("\n".join(report[:220]))
