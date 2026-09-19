#!/usr/bin/env python3
"""
Parses JUnit test results (unit & integration) and JaCoCo coverage reports across all Gradle submodules.
Generates an aggregated Markdown report for GITHUB_STEP_SUMMARY and PR comments.
"""
import glob
import os
import re
import xml.etree.ElementTree as ET


def discover_modules():
    modules = []
    settings_file = "settings.gradle.kts"
    if os.path.exists(settings_file):
        try:
            with open(settings_file, "r", encoding="utf-8") as f:
                content = f.read()
            include_blocks = re.findall(r'include\s*\(([^)]+)\)', content, re.DOTALL)
            for block in include_blocks:
                for mod in re.findall(r'"([^"]+)"', block):
                    cleaned_mod = mod.lstrip(":")
                    if cleaned_mod:
                        modules.append(cleaned_mod)
        except Exception as e:
            print(f"Warning reading settings.gradle.kts: {e}")

    if not modules:
        for entry in sorted(os.listdir(".")):
            if os.path.isdir(entry) and entry not in [".gradle", "buildSrc", ".github", ".agents", ".vscode"]:
                if os.path.exists(os.path.join(entry, "build.gradle.kts")):
                    modules.append(entry)
    return modules


MODULES = discover_modules()


def collect_test_statistics(modules):
    total_tests = 0
    total_failures = 0
    total_errors = 0
    total_skipped = 0
    total_duration = 0.0
    processed_files = set()

    def process_xml_file(xml_file):
        nonlocal total_tests, total_failures, total_errors, total_skipped, total_duration
        abs_path = os.path.abspath(xml_file)
        if abs_path in processed_files:
            return
        processed_files.add(abs_path)
        try:
            tree = ET.parse(xml_file)
            root = tree.getroot()
            # Handles both <testsuite> and <testsuites>
            suites = [root] if root.tag == "testsuite" else root.findall("testsuite")
            for suite in suites:
                total_tests += int(suite.attrib.get("tests", 0))
                total_failures += int(suite.attrib.get("failures", 0))
                total_errors += int(suite.attrib.get("errors", 0))
                total_skipped += int(suite.attrib.get("skipped", 0))
                try:
                    total_duration += float(suite.attrib.get("time", 0.0))
                except ValueError:
                    pass
        except Exception as e:
            print(f"Warning reading test report {xml_file}: {e}")

    for module_name in modules:
        search_patterns = [
            os.path.join(module_name, "build", "test-results", "**", "TEST-*.xml"),
            os.path.join("**", module_name, "build", "test-results", "**", "TEST-*.xml"),
        ]
        for pattern in search_patterns:
            for xml_file in glob.glob(pattern, recursive=True):
                process_xml_file(xml_file)

    # Scan for downloaded CI test result artifacts once outside the module loop
    for xml_file in glob.glob(os.path.join("**", "test-results-*", "**", "TEST-*.xml"), recursive=True):
        process_xml_file(xml_file)

    total_failed = total_failures + total_errors
    total_passed = max(0, total_tests - total_failed - total_skipped)

    return {
        "total": total_tests,
        "passed": total_passed,
        "failed": total_failed,
        "skipped": total_skipped,
        "duration": total_duration,
    }


def calculate_coverage(counter):
    if counter is None:
        return None
    covered = int(counter.attrib.get("covered", 0))
    missed = int(counter.attrib.get("missed", 0))
    total = covered + missed
    percentage = (covered / total * 100) if total > 0 else 100.0
    return percentage, covered, total


# 1. Collect JUnit Test Statistics (Unit + Integration)
stats = collect_test_statistics(MODULES)
test_stats_lines = [
    "### Test Execution Statistics",
    "",
    "| Total Tests | Passed | Failed | Skipped | Duration |",
    "| :---: | :---: | :---: | :---: | :---: |",
    f"| **{stats['total']}** | {stats['passed']} | {stats['failed']} | {stats['skipped']} | {stats['duration']:.2f}s |",
    "",
]

# 2. Collect JaCoCo Coverage Rows
coverage_rows = []
for module_name in MODULES:
    possible_paths = [
        os.path.join(module_name, "build", "reports", "jacoco", "test", "jacocoTestReport.xml"),
        os.path.join("jacoco-coverage-reports", module_name, "build", "reports", "jacoco", "test", "jacocoTestReport.xml"),
        os.path.join("**", module_name, "build", "reports", "jacoco", "test", "jacocoTestReport.xml"),
    ]
    xml_path = None
    for p in possible_paths:
        matches = glob.glob(p, recursive=True)
        if matches:
            xml_path = matches[0]
            break

    if not xml_path or not os.path.exists(xml_path):
        coverage_rows.append((module_name, "No tests yet", "-", "Baseline"))
        continue

    try:
        tree = ET.parse(xml_path)
        root = tree.getroot()
        line_counter = None
        branch_counter = None
        for counter in root.findall("counter"):
            counter_type = counter.attrib.get("type")
            if counter_type == "LINE":
                line_counter = counter
            elif counter_type == "BRANCH":
                branch_counter = counter

        line_result = calculate_coverage(line_counter)
        if line_result is not None:
            line_pct, covered_lines, total_lines = line_result
            line_str = f"**{line_pct:.1f}%** ({covered_lines}/{total_lines})"
            status = "Good" if line_pct >= 80 else ("Acceptable" if line_pct >= 50 else "Low")
        else:
            line_str = "N/A (No classes)"
            status = "Baseline"

        branch_result = calculate_coverage(branch_counter)
        if branch_result is not None:
            branch_pct, covered_branches, total_branches = branch_result
            branch_str = f"**{branch_pct:.1f}%** ({covered_branches}/{total_branches})"
        else:
            branch_str = "-"

        coverage_rows.append((module_name, line_str, branch_str, status))
    except Exception as e:
        coverage_rows.append((module_name, "Error parsing", "-", "Error"))

coverage_table_lines = [
    "### Code Coverage Summary (JaCoCo)",
    "",
    "| Module | Line Coverage | Branch Coverage | Status |",
    "| :--- | :---: | :---: | :---: |",
]
for module_name, line_coverage, branch_coverage, status_icon in coverage_rows:
    coverage_table_lines.append(f"| `{module_name}` | {line_coverage} | {branch_coverage} | {status_icon} |")

markdown_content = "\n".join(test_stats_lines + coverage_table_lines)
print(markdown_content)

# Write to GITHUB_STEP_SUMMARY if available
step_summary = os.environ.get("GITHUB_STEP_SUMMARY")
if step_summary:
    dirname = os.path.dirname(step_summary)
    if not dirname or os.path.exists(dirname):
        try:
            with open(step_summary, "a", encoding="utf-8") as f:
                f.write("\n" + markdown_content + "\n")
        except Exception as e:
            print(f"Warning writing to GITHUB_STEP_SUMMARY: {e}")

# Write to coverage_summary.md for downstream jobs (e.g. pr-summary)
with open("coverage_summary.md", "w", encoding="utf-8") as f:
    f.write(markdown_content)
