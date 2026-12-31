#!/usr/bin/env python3
"""Judges tools/key-test.sh: table of the states, then what must hold for the new version."""
import re
import statistics
import sys

states, power, load, service, cur = {}, {}, {}, {}, None
for l in open(sys.argv[1], encoding="utf-8", errors="replace"):
    w = l.split()
    if l.startswith("STATE "):
        cur = states[w[1]] = {"vol": [int(x) for x in w[3:] if x.lstrip("-").isdigit()], "keys": []}
    elif l.startswith("MOCKKEY ") and cur is not None:
        m = re.match(r"MOCKKEY (\w+) action=(\d) repeat=(\d+) late=(-?\d+)", l)
        if m:
            cur["keys"].append((m[1], int(m[2]), int(m[3]), int(m[4])))
    elif l.startswith("POWER "):
        power[w[1]] = w[2:]
    elif l.startswith("LOAD "):
        load[w[1]] = " ".join(w[2:])
    elif l.startswith("SERVICE "):
        service[w[1]] = l.strip()
    elif l.startswith("RUNNING "):
        print(l.strip())

bad = 0


def need(ok, what):
    global bad
    bad += not ok
    print("  ✅" if ok else "  ❌", what)


print(f"{'state':14} {'presses':>7} {'median':>7} {'max':>6} {'repeats':>7}  volume")
for n, s in states.items():
    first = [k for k in s["keys"] if k[2] == 0]
    late = [k[3] for k in first] or [-1]
    s["presses"] = len([k for k in first if k[1] == 0])
    s["median"], s["max"] = statistics.median(late), max(late)
    s["repeats"] = len([k for k in s["keys"] if k[2] > 0])
    print(f"{n:14} {s['presses']:7} {s['median']:5.0f}ms {s['max']:4}ms {s['repeats']:7}  {s['vol']}")
for d in (power, load, service):
    for k, v in d.items():
        print("  ", k, v)

base = states["off"]
need(base["presses"] == 12 and base["repeats"] == 0, "measured without the service: 12 presses, no repeats")
need(states["old-frozen"]["median"] >= 400, "1.3.1, resting and frozen: every key about half a second late (the fault, reproduced)")
print("   1.3.1, frozen between press and release: ", states["old-stutter"]["repeats"], "repeats, volume", states["old-stutter"]["vol"])
for n in ("new-idle", "new-frozen", "new-working", "new-after"):
    s = states[n]
    # Android itself may use the first press only to show the volume panel, so the measure is the tablet without the service
    need(s["presses"] == 12 and s["repeats"] == 0 and s["vol"] == base["vol"], f"{n}: 12 presses, no repeats, the same steps as without the service {s['vol']}")
    need(s["median"] <= base["median"] + 25, f"{n}: as quick as without the service ({s['median']:.0f} ms, without {base['median']:.0f} ms)")
s = states["new-stutter"]
need(s["presses"] == 3 and s["repeats"] == 0 and s["vol"][0] - s["vol"][1] in (2, 3), "new-stutter: 3 presses, never more steps than presses")
for n in ("new-idle", "new-working"):
    need(power.get(n, [""])[0] in ("Asleep", "Dozing") and power[n][-1] == "Awake", f"{n}: power key switches the screen off and on {power.get(n)}")
need("RETRIEVE_INTERACTIVE_WINDOWS" in service["new-working"].upper() or "eventTypes=TYPE_WINDOW_STATE_CHANGED" in service["new-working"], "working state on during a run")
for n in ("new-idle", "new-after"):
    need("TYPE_WINDOW_STATE_CHANGED" not in service[n], f"{n}: resting state, no events asked for")
print("RESULT:", "PASS" if not bad else f"FAIL ({bad})")
sys.exit(bool(bad))
