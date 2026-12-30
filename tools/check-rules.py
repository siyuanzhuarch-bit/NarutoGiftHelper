#!/usr/bin/env python3
"""Checks rules/rules.json before every build and before a rules update is pushed.

The app refuses rules it cannot run, but this catches mistakes earlier: unknown step types,
missing required fields, bad regexes, wrong region ranges and duplicate platform ids.
Usage: python3 tools/check-rules.py [rules.json]
"""
import json
import re
import sys

OPS = {
    "launch": ["app"], "desktop": ["icon"], "home": [], "back": [], "wait": ["ms"],
    "tap": ["t"], "tapRow": ["row", "btn"], "tapNear": ["anchor"], "tapAll": ["t"],
    "if": ["exists"], "scrollTo": ["t"], "swipe": [], "backTo": ["t"], "note": ["msg"], "stop": [],
    "clearPopups": ["t"], "tapSeq": ["ts"], "tasks": ["rows", "btn", "t", "tab", "tabRegion", "score", "goal"],
}
KNOWN = {"op", "t", "exact", "region", "timeout", "after", "optional", "fail", "ok", "then", "else", "each",
         "app", "packages", "wait", "fresh", "homeFirst", "icon", "folder", "pages", "ms", "row", "btn", "btnExact",
         "anchor", "sameRowAs", "refExact", "rowTol", "pick", "dx", "dy", "max", "scroll", "guard", "report",
         "dir", "times", "exists", "not", "tab", "tabRegion", "msg", "level", "evidence", "closers", "adCues", "nexts", "behind", "guard", "leave", "ts", "gap", "again", "rows",
         "score", "goal", "expand", "alt", "extra", "reopen",
         "ring", "sign", "unlessFirst", "sticky", "ask", "patient", "still", "calm", "fx", "fy"}
TEXT_KEYS = ("t", "row", "anchor", "exists", "sameRowAs", "tab", "btn", "score")
errors = []


def err(where, msg):
    errors.append(f"{where}: {msg}")


def check_steps(steps, where):
    if not isinstance(steps, list):
        err(where, "steps 必须是数组")
        return
    for i, st in enumerate(steps):
        w = f"{where}[{i}]"
        if not isinstance(st, dict) or "op" not in st:
            err(w, "缺少 op")
            continue
        op = st["op"]
        if op not in OPS:
            err(w, f"未知步骤 {op}")
            continue
        for k in OPS[op]:
            if k not in st or st[k] in ("", None):
                err(w, f"{op} 缺少 {k}")
        for k in st:
            if k not in KNOWN:
                err(w, f"不认识的字段 {k}（拼错了？）")
        for k in TEXT_KEYS:
            v = st.get(k)
            if isinstance(v, str) and v.startswith("re:"):
                try:
                    re.compile(v[3:])
                except re.error as e:
                    err(w, f"{k} 的正则写错了：{e}")
        if "ask" in st:
            a = st["ask"]
            if not isinstance(a, dict) or not a.get("exists") or not a.get("msg") or set(a) - {"exists", "exact", "region", "msg", "wait", "fail"}:
                err(w, "ask 要写 exists 和 msg（可选 exact/region/wait/fail）")
            elif a["exists"].startswith("re:"):
                re.compile(a["exists"][3:])
        for k in ("region", "tabRegion"):
            if k in st:
                r = st[k]
                if not (isinstance(r, list) and len(r) == 2 and 0 <= r[0] < r[1] <= 1):
                    err(w, f"{k} 必须是 [上, 下]，0~1 之间")
        if st.get("level", "ok") not in ("ok", "warn", "fail"):
            err(w, "level 只能是 ok / warn / fail")
        if st.get("dir", "up") not in ("up", "down", "left", "right"):
            err(w, "dir 只能是 up / down / left / right")
        if st.get("pick", "first") not in ("first", "rightmost"):
            err(w, "pick 只能是 first / rightmost")
        for k in ("then", "else", "each", "extra", "reopen"):
            if k in st:
                check_steps(st[k], f"{w}.{k}")
        for k, v in st.get("alt", {}).items():
            if not k.isdigit() or int(k) >= len(st.get("rows", [])):
                err(w, f"alt 的 {k} 不是 rows 里的序号")
            check_steps(v, f"{w}.alt.{k}")


def main():
    path = sys.argv[1] if len(sys.argv) > 1 else "rules/rules.json"
    with open(path, encoding="utf-8") as f:
        data = json.load(f)
    for k in ("version", "minApp", "platforms"):
        if k not in data:
            err("根", f"缺少 {k}")
    seen = set()
    for i, p in enumerate(data.get("platforms", [])):
        w = f"platforms[{i}]"
        for k in ("id", "name", "steps"):
            if k not in p:
                err(w, f"缺少 {k}")
        if p.get("id") in seen:
            err(w, f"id 重复：{p.get('id')}")
        seen.add(p.get("id"))
        check_steps(p.get("steps", []), f"{w}({p.get('name')}).steps")
    if errors:
        print("规则检查没通过：")
        for e in errors:
            print("  -", e)
        sys.exit(1)
    print(f"规则检查通过：v{data['version']}，{len(seen)} 个平台")


if __name__ == "__main__":
    main()
