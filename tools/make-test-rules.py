#!/usr/bin/env python3
"""Writes the rules of the emulator test: test/mock-rules.json, where a platform with "appendFrom" also runs the
real steps of that platform from rules/rules.json (everything after opening the app).
Usage: python3 tools/make-test-rules.py <output.json>
"""
import json
import sys

real = {p["id"]: p for p in json.load(open("rules/rules.json", encoding="utf-8"))["platforms"]}
test = json.load(open("test/mock-rules.json", encoding="utf-8"))
for p in test["platforms"]:
    source = p.pop("appendFrom", None)
    if source:
        p["steps"] += real[source]["steps"][1:]
json.dump(test, open(sys.argv[1], "w", encoding="utf-8"), ensure_ascii=False, indent=1)
