"""Says how many tests ran, and names those that failed, with the reason, and those that were skipped, as a green job doesn't show what an old web view left out. Fails if one failed, if the
run broke off, or if fewer passed than tests.properties says: Gradle calls it a success if the app ends before its first test.

tests.py <folder with JUnit's reports, or the summary of an Xcode result> <what tests.properties calls the run>"""

import json
import pathlib
import sys
import xml.etree.ElementTree as ElementTree

source, run = pathlib.Path(sys.argv[1]), sys.argv[2]
passed, skipped, failed = 0, [], []
if source.suffix == ".json":
    summary = json.loads(source.read_text())
    passed, skipped = summary["passedTests"], [f"{summary['skippedTests']} that Xcode names"] if summary["skippedTests"] else []
    failed = [f"{it['testName']}: {it['failureText'][:300]}" for it in summary["testFailures"]]
else:
    for report in source.rglob("*.xml"):
        for test in ElementTree.parse(report).iter("testcase"):
            name = test.get("classname").split(".")[-1] + "." + test.get("name")
            # what went wrong outside of a test is there as one too, such as android-test.testRunFailed
            failures = test.findall("failure") + test.findall("error")
            for failure in failures:
                reason = (failure.get("message") or failure.text or "").strip().split("\n")[0]
                failed.append(f"{name} after {test.get('time')} s: {reason[:300]}")
            if test.find("skipped") is not None:
                skipped.append(name)
            elif not failures:
                passed += 1

print(f"{passed} tests passed, {len(skipped)} were skipped:", *sorted(skipped), sep="\n  ")
if failed:
    print(f"{len(failed)} failed:", *failed, sep="\n  ")
lines = (pathlib.Path(__file__).parent / "tests.properties").read_text().splitlines()
known = dict(line.split("=") for line in lines if line and not line.startswith("#"))
least = int(known[run])
if passed < least:
    print(f"::error::Only {passed} tests passed in {run}, and tests.properties says {least}. If it's right that there are fewer, change it there.")
elif passed > least:
    print(f"tests.properties says {least} for {run}, and could say {passed}.")
sys.exit(1 if failed or passed < least else 0)
