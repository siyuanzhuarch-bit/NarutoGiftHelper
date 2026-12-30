#!/usr/bin/env python3
"""Writes the rules of the emulator test: test/mock-rules.json, where a platform with "appendFrom" also runs the
real steps of that platform from rules/rules.json: everything after opening the app, or from the step whose text is
"appendAt" on. "askWait" shortens the wait for the user's consent.
Usage: python3 tools/make-test-rules.py <output.json>
"""
import json
import sys

real = {p["id"]: p for p in json.load(open("rules/rules.json", encoding="utf-8"))["platforms"]}
test = json.load(open("test/mock-rules.json", encoding="utf-8"))
for p in test["platforms"]:
    source = p.pop("appendFrom", None)
    if source:
        steps, at = real[source]["steps"], p.pop("appendAt", None)
        if "ask" in real[source]:
            p["ask"] = real[source]["ask"]
        p["steps"] += steps[next(i for i, s in enumerate(steps) if s.get("t") == at):] if at else steps[1:]
    wait = p.pop("askWait", None)
    if wait:
        text = json.dumps(p["steps"], ensure_ascii=False)
        p["steps"] = json.loads(text.replace('"ask": {', '"ask": {"wait": %d, ' % wait))
json.dump(test, open(sys.argv[1], "w", encoding="utf-8"), ensure_ascii=False, indent=1)
