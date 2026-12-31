#!/usr/bin/env python3
"""Pass/fail for tools/emulator-test.sh: reads history.json, logcat and the evidence archive."""
import json
import re
import sys
import tarfile

out = sys.argv[1]
fails = []


def need(cond, msg):
    print(("  ✅ " if cond else "  ❌ ") + msg)
    if not cond:
        fails.append(msg)


try:
    runs = json.load(open(f"{out}/history.json", encoding="utf-8"))
except Exception as e:
    print("history.json missing or broken:", e)
    sys.exit(1)
runs.reverse()  # oldest first
log = open(f"{out}/logcat.txt", encoding="utf-8", errors="replace").read()
marks = re.findall(r"MOCK (\S+)", log)
print("mock taps in order:", " ".join(marks))
crash = re.findall(r"FATAL EXCEPTION.*\n.*Process: com\.siyuan\.gift\w+", log)

print("run 1")
need(len(runs) >= 1, "run 1 recorded")
if runs:
    r1 = {p["id"]: p for p in runs[0]["platforms"]}
    m = r1.get("mock", {})
    print("   mock:", m.get("status"), m.get("notes"), m.get("error"))
    need(m.get("status") == "OK", "mock platform OK")
    # Android itself may relaunch the page right after the first boot, which shows its ad once more
    ads = marks[:marks.index("image")].count("ad-closed") if "image" in marks else 1
    need(1 <= ads <= 2, f"opening ad popup closed ({ads})")
    for want in (f"关掉了 {ads} 个弹窗", "截图识别点击成功", "选中了正确的游戏", "图片入口已点", "一键领取成功", "帖子已打开", "领取 3 次", "宝箱60已开"):
        need(want in m.get("notes", []), f"note: {want}")
    need("ad-clicked" not in marks, "the ad's 立即前往 was never tapped")
    need("chip-naruto" in marks and "chip-other" not in marks, "moving game row: 火影忍者 tapped, never 异人之下")
    need("agree" not in marks, "同意 was never tapped")
    sf = r1.get("safety", {})
    print("   safety:", sf.get("status"), sf.get("error"))
    need(sf.get("status") == "FAIL" and "为了安全没有点" in sf.get("error", ""), "a rule asking to tap 同意 is refused")
    for tap in ("ad-closed", "ocr-tap", "image", "gift-entry", "one-click", "go-detail", "detail-open", "claim1", "claim2", "claim3",
                "chest60", "chest-confirm60", "chest-ok60"):
        need(tap in marks, f"tap landed: {tap}")
    need("chest40" not in marks and "chest100" not in marks, "only the 60 chest was tapped (rightmost/sameRow pick)")
    bn = r1.get("banner", {})
    print("   banner:", bn.get("status"), bn.get("notes"), [x for x in bn.get("log", []) if "横幅" in x])
    need("banner-posted" in marks, "message banner was posted")
    need("top-button" in marks and "banner-opened" not in marks, "tap under a message banner reached the app, not the message")
    print("   waited for the banner:", any("横幅" in x for x in bn.get("log", [])))
    sp = r1.get("speed", {})
    print("   speed:", sp.get("status"), sp.get("notes"), sp.get("error"))
    need("等到了慢加载" in sp.get("notes", []), "a page that says 加载中 for 6 s is waited for")

    def at(word):
        for x in sp.get("log", []):
            if word in x:
                h, mi, se = x[:8].split(":")
                return int(h) * 3600 + int(mi) * 60 + int(se)
        return None
    t0, t1, t2 = at("慢速礼包到了"), at("没有这个甲"), at("没有这个乙")
    print("   seconds to decide 'not there':", None if None in (t0, t1, t2) else (t1 - t0, t2 - t1))
    need(None not in (t0, t1, t2) and t1 - t0 <= 6 and t2 - t1 <= 2, "missing text (20 s timeout) decided within 6 s, the next one within 2 s")
    ad = r1.get("ads", {})
    print("   ads:", ad.get("status"), ad.get("notes"), ad.get("error"))
    need("两个广告都关了" in ad.get("notes", []) and "skip" in marks and "ring-closed" in marks, "opening ad skipped, cut-off close ring tapped")
    need("popup-clicked" not in marks, "the popup's picture was never tapped")
    gd = r1.get("guide", {})
    print("   guide:", gd.get("status"), gd.get("notes"), gd.get("error"))
    need(gd.get("status") == "OK" and marks.count("next") == 3 and "guide-back" not in marks, "new-feature guide: 下一步 tapped through all 3 pages, no Back")
    need("real-button" in marks and "page-centre" not in marks, "page-sized 一键领取 ignored, the drawn button at the bottom tapped")
    lt = r1.get("late", {})
    print("   late:", lt.get("status"), lt.get("notes"), lt.get("error"))
    need("第二次点进去了" in lt.get("notes", []) and marks.count("late-popup-closed") == 1, "a popup swallowed the first tap: closed, entry tapped again")
    need("late-back" not in marks, "数据加载中 was waited for, no Back")
    need(marks.count("late-grey-back") == 1 and "late-ad-closed" not in marks, "grey layer closed with Back before its popup had loaded")
    st = r1.get("station", {})
    print("   station:", st.get("status"), st.get("notes"), st.get("error"))
    notes = st.get("notes", [])
    need(st.get("status") == "OK" and any(n.startswith("活跃度 1") for n in notes), "福利站: the real steps reached 活跃度 100")
    need(all(any(m.startswith(f"st-chest{c}-") for m in marks) for c in (40, 60, 100)), "all three chests opened")
    need(not [m for m in marks if m.startswith("st-wrong") or m in ("station-exit", "st-collapse")],
         "no wrong 去完成 tapped although the list moved, mini program never closed")
    log = "\n".join(st.get("log", []))
    first = log.split("点开就返回")[0]
    print("   station moves before the first task:", first.count("移到顶部"), "up,", first.count("往回拖") + first.count("滑动 "), "other; flings", marks.count("st-fling"))
    need(first.count("移到顶部") <= 2 and first.count("往回拖") + first.count("滑动 ") <= 3, "活跃度 put to the top without going up and down (12-30)")
    print("   station sign-in:", [m for m in marks if re.match(r"st-(sign|role)", m)])
    need("st-role-user" in marks and not {"st-role-closed", "st-role-tapped"} & set(marks) and "签到成功" in notes,
         "签到 without effect tapped again; 选择区服角色 left to the user, not closed as an ad (12-31)")
    need("first-later" in marks and not {"first-default", "first-cancel"} & set(marks) and "first-detail" not in marks,
         "下次再说 tapped, 设为默认 never; 火影忍者 first in the row is not tapped again (12-31)")
    need(not [m for m in marks if m.endswith("-refreshed")], "the list of gifts is never left with Back (01-01: it only refreshes)")
    need("tapped-detail" in marks, "opened the game's page by mistake: went back to the list")
    for d in ("desk", "desk2"):
        print(f"   {d}:", r1.get(d, {}).get("status"), r1.get(d, {}).get("notes"), r1.get(d, {}).get("error"))
        need(r1.get(d, {}).get("status") == "OK", f"{d}: mini program icon found in its folder")
    home = [m for m in marks if m.startswith("home-")]
    print("   home:", home)
    need(home[:2] == ["home-folder", "home-icon"], "desktop left on the right page: only the folder is opened, no page turned (12-30)")
    need(home[2:] == ["home-main", "home-swipe1", "home-swipe2", "home-folder", "home-icon"], "another page: looked through from the first one")
    ro = r1.get("role", {})
    print("   role:", ro.get("status"), ro.get("notes"), ro.get("error"))
    need(ro.get("status") == "OK" and "一键领取成功" in ro.get("notes", []) and marks.count("role-claimed") == 1
         and marks.count("role-oneclick") == 1, "一键领取: grey loading layer waited for 12 s, 领取 until it worked, result read")
    lo = r1.get("lost", {})
    print("   lost:", lo.get("status"), lo.get("notes"), lo.get("error"))
    need(lo.get("status") == "OK" and marks.count("lost-oneclick") == 2 and marks.count("lost-claimed") == 1, "一键领取 without any effect is tapped again")
    need("role-confirmed" in marks and "lost-confirmed" in marks and not [m for m in marks if re.match(r"(role|lost)-(cancelled|sign|game|return)$", m)],
         "loading never interrupted, 签到 never tapped, result closed with 确认")
    cs, rf = r1.get("consent", {}), r1.get("refuse", {})
    print("   consent:", cs.get("status"), cs.get("notes"), cs.get("error"))
    print("   refuse:", rf.get("status"), rf.get("notes"), rf.get("error"))
    need(cs.get("status") == "OK" and "一键领取成功" in cs.get("notes", []) and marks.count("consent-oneclick") == 1 and "consent-user" in marks
         and "consent-confirmed" in marks, "角色绑定授权: waited for the user, then went on and claimed")
    need(rf.get("status") == "WARN" and any("授权" in n for n in rf.get("notes", [])) and marks.count("refuse-oneclick") == 1,
         "no consent given: said so, not run again")
    need(not [m for m in marks if re.match(r"(consent|refuse)-(tapped-by-helper|closed|grey)$", m)], "确认授权 never tapped by the helper, its window left alone")
    for g in ("games", "reset", "first", "tapped"):
        gm = r1.get(g, {})
        print(f"   {g}:", gm.get("status"), gm.get("notes"), gm.get("error"))
        need(gm.get("status") == "OK" and "领取成功" in gm.get("notes", []) and marks.count(g + "-right") == 1
             and not {g + "-agreed", g + "-refused", g + "-ad-clicked"} & set(marks), f"{g}: ended up at 火影忍者 and claimed there")
    need("games-wrong" not in marks and "games-ad-closed" in marks and "reset-wrong" in marks,
         "choice made again after the ad; wrong game without an ad: went back and chose again")
    fl = r1.get("flaky", {})
    print("   flaky:", fl.get("status"), fl.get("notes"), fl.get("error"))
    need(fl.get("status") == "OK" and "自动补跑了一次" in fl.get("notes", []), "a platform that did not work out is run once more")
    need(marks.count("st-ad-shown") == 1 and marks.count("st-ad-closed") == 1 and "st-ad-clicked" not in marks,
         "福利站: the ad that came up in between was closed with its ×")
    co = r1.get("cover", {})
    print("   cover:", co.get("status"), co.get("notes"), co.get("error"))
    need(co.get("status") == "OK" and marks.count("cover-grey-back") == 1 and not {"cover-ad-opened", "cover-back"} & set(marks), "picture ad without a close button: one Back")
    miss = r1.get("missing", {})
    print("   missing:", miss.get("status"), miss.get("error"))
    need(miss.get("status") == "FAIL" and "这个应用不存在" in miss.get("error", ""), "missing app → FAIL with a clear reason")
    need(any(f.endswith(".txt") for f in miss.get("files", [])), "missing app → screen text saved")

print("run 2")
need(len(runs) >= 2, "run 2 recorded")
if len(runs) >= 2:
    p = runs[1]["platforms"][0] if runs[1]["platforms"] else {}
    print("   slow:", p.get("status"), runs[1].get("stop"))
    need(p.get("status") == "OK" and not runs[1].get("stop"), "volume-down does not stop a run (12-29)")

print("run 3")
need(len(runs) >= 3, "run 3 recorded")
if len(runs) >= 3:
    p = runs[2]["platforms"][0] if runs[2]["platforms"] else {}
    print("   slow:", p.get("status"), runs[2].get("stop"))
    need(p.get("status") == "STOPPED" and "停止" in runs[2].get("stop", ""), "on-screen 停止 button stopped the run")
    need(any("stopped" in f for f in p.get("files", [])), "the screen at the moment of stopping was saved")

try:
    names = tarfile.open(f"{out}/diag.tar").getnames()
    print("evidence files:", [n for n in names if "." in n.split("/")[-1]])
    need(any(n.endswith(".txt") for n in names), "evidence saved on the device")
except Exception as e:
    print("no evidence archive:", e)
need(not crash, "no app crash in logcat")

print("\nRESULT:", "PASS" if not fails else f"FAIL ({len(fails)})")
sys.exit(1 if fails else 0)
