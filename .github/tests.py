"""Says how many tests the reports in a folder have, and names those that were skipped, as a green job doesn't show what an old web view left out."""

import pathlib
import sys
import xml.etree.ElementTree as ElementTree

ran, skipped = 0, []
for report in pathlib.Path(sys.argv[1]).rglob("*.xml"):
    for test in ElementTree.parse(report).iter("testcase"):
        if test.find("skipped") is None:
            ran += 1
        else:
            skipped.append(test.get("classname").split(".")[-1] + "." + test.get("name"))
print(f"{ran} tests ran, {len(skipped)} were skipped:", *sorted(skipped), sep="\n  ")
