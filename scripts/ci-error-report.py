#!/usr/bin/env python3
"""Extract the interesting part of a Gradle log.

CI annotates a build failure with the base64 of this report, so the useful
lines have to survive without the full job log: compiler diagnostics, then
Gradle's own "What went wrong" block, then the tail.
"""
import os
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

# 3. Lint writes its findings to a separate file; fold the first errors in.
lint_report = (
    "app/build/intermediates/lint_intermediate_text_report/debug/"
    "lintReportDebug/lint-results-debug.txt"
)
if os.path.exists(lint_report):
    with open(lint_report, errors="replace") as handle:
        lint_lines = handle.read().splitlines()
    errors = [line for line in lint_lines if ": Error:" in line]
    if errors:
        report.append("")
        report.append("--- lint errors ---")
        report += errors[:40]

# 4. Failing unit tests: pull the failures out of the JUnit XML.
import glob
import xml.etree.ElementTree as ET

for xml_path in glob.glob("app/build/test-results/**/*.xml", recursive=True):
    try:
        root = ET.parse(xml_path).getroot()
    except Exception:
        continue
    for case in root.iter("testcase"):
        for failure in list(case.findall("failure")) + list(case.findall("error")):
            report.append("")
            report.append(f"--- test failed: {case.get('name')} ---")
            report.append((failure.text or failure.get("message") or "")[:1500])

# 4. Nothing matched: the tail is all we have.
if not report:
    report = lines[-120:]

if not report:
    report = ["(the log was empty)"]

print("\n".join(report[:240]))
