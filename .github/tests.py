"""Says how many tests the reports in a folder have, and names those that failed, with the reason, and those that were skipped, as a green job doesn't show what an old web
view left out."""

import pathlib
import sys
import xml.etree.ElementTree as ElementTree

ran, skipped, failed = 0, [], []
for report in pathlib.Path(sys.argv[1]).rglob("*.xml"):
    for test in ElementTree.parse(report).iter("testcase"):
        name = test.get("classname").split(".")[-1] + "." + test.get("name")
        if test.find("skipped") is None:
            ran += 1
        else:
            skipped.append(name)
        for failure in test.findall("failure"):
            reason = (failure.get("message") or failure.text or "").strip().split("\n")[0]
            failed.append(f"{name} after {test.get('time')} s: {reason[:300]}")
print(f"{ran} tests ran, {len(skipped)} were skipped:", *sorted(skipped), sep="\n  ")
if failed:
    print(f"{len(failed)} failed:", *failed, sep="\n  ")
