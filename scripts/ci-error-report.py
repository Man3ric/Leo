#!/usr/bin/env python3
"""Extract the interesting part of a Gradle log.

CI annotates a build failure with the base64 of this report, so the useful
lines have to survive without the full job log: compile errors first, then
the "What went wrong" block, then a short tail.
"""
import re
import sys

path = sys.argv[1] if len(sys.argv) > 1 else "gradle-build.log"
with open(path, errors="replace") as handle:
    lines = handle.read().splitlines()

report = []

# 1. Compiler diagnostics are the reason we are here.
error_lines = [
    line for line in lines
    if re.match(r"^\s*e: ", line)
    or re.search(r"\berror:\s", line)
    or re.match(r"^\s*(FAILURE|.*FAILED)\b", line)
]
report += error_lines[:60]

# 2. Gradle's own explanation.
if not report:
    for index, line in enumerate(lines):
        if line.startswith("FAILURE:") or "What went wrong" in line:
            report += lines[index:index + 45]
            break

# 3. Otherwise, the tail of the log.
if not report:
    report = lines[-60:]

if not report:
    report = ["(the log was empty)"]

print("\n".join(report[:120]))
