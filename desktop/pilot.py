"""Hinge Pilot: a consent-first opener assistant for the Hinge app on your phone.

How it works, one profile at a time:
  1. Reads the profile on your Discover screen (over adb, the same way you'd scroll it).
  2. Claude writes a few openers in your texting style.
  3. You choose. Nothing happens without your yes.
  4. On yes, it opens the like on that prompt/photo and types the comment.
  5. YOU tap Send on the phone. This tool never taps Send, Rose or Priority like.

Run:  py -3.13 pilot.py
Needs: adb (USB debugging on), Claude Code CLI logged in (`claude`).
"""
import json, re, subprocess, sys, time, unicodedata
import xml.etree.ElementTree as ET

ADB = "adb"
NAV_Y = 2553            # top of Hinge's bottom tab bar on this phone
DISCOVER_TAB = (126, 2642)
STYLE = (
    "Write casual Indian-English, short forms (u, ur, nd, tht, wht, thn, knw), "
    "trailing '....', light emoji (😌 😏 😅 😂). Flirty but confident, never needy. "
    "Each opener: one specific hook from HER profile + a light compliment + an easy question she can answer. "
    "Max ~25 words. No generic 'you're beautiful'. No em dashes."
)
NEVER_TAP = ("Send", "Rose", "priority", "Priority")   # safety: the tool never presses these


# ---------- adb helpers ----------
def sh(*args, text=True):
    return subprocess.run([ADB, *args], capture_output=True, text=text, encoding="utf-8" if text else None).stdout

def nodes():
    sh("shell", "uiautomator", "dump", "/sdcard/hp_ui.xml")
    raw = subprocess.run([ADB, "exec-out", "cat", "/sdcard/hp_ui.xml"], capture_output=True).stdout
    out = []
    try:
        root = ET.fromstring(raw)
    except ET.ParseError:
        return out
    for n in root.iter("node"):
        b = list(map(int, re.findall(r"\d+", n.get("bounds", "0,0,0,0"))))
        t = (n.get("text") or "").strip() or (n.get("content-desc") or "").strip()
        out.append({"t": t, "b": b, "cls": n.get("class", ""), "focused": n.get("focused") == "true"})
    return out

def tap(x, y, label=""):
    if any(w in label for w in NEVER_TAP):
        raise RuntimeError(f"refusing to tap '{label}'")
    sh("shell", "input", "tap", str(x), str(y))

def center(b):
    return (b[0] + b[2]) // 2, (b[1] + b[3]) // 2

def swipe_down_page():
    sh("shell", "input", "swipe", "632", "2000", "632", "1100", "500"); time.sleep(1.1)

def scroll_top():
    for _ in range(10):
        sh("shell", "input", "swipe", "632", "1100", "632", "2100", "250"); time.sleep(0.3)
    time.sleep(0.8)

def in_hinge():
    return "co.hinge.app" in sh("shell", "dumpsys", "activity", "activities").split("topResumedActivity", 1)[-1][:300]


# ---------- read the profile on screen ----------
def read_profile():
    sh("shell", "cmd", "statusbar", "collapse")
    scroll_top()
    seen, lines, name = set(), [], None
    for _ in range(12):
        ns = nodes()
        for n in ns:
            if n["t"] == "Show caption" and n["b"][3] < NAV_Y:
                tap(*center(n["b"]), "Show caption"); time.sleep(1); ns = nodes(); break
        for n in ns:
            t = n["t"]
            if not t or n["b"][1] > NAV_Y:
                continue
            if t.startswith("Skip ") and not name:
                name = t[5:].strip()
            if t in seen or t.startswith(("Like ", "Skip ", "Undo", "Hide caption", "Show caption")):
                continue
            seen.add(t); lines.append(t)
        before = len(seen)
        swipe_down_page()
        if len(seen) == before and _ > 2:
            break
    junk = re.compile(r"^(Discover|Standouts|Likes You|Profile Hub|Matches.*|More|Dating preferences|.*filter.*|Unmute video|With HingeX.*|Benefits)$")
    lines = [l for l in lines if not junk.match(l)]
    return name or "her", lines


# ---------- AI openers via Claude Code ----------
SCHEMA = {
    "type": "object",
    "properties": {
        "vibe": {"type": "string"},
        "openers": {"type": "array", "items": {"type": "object", "properties": {
            "target": {"type": "string", "description": "exact prompt answer text OR 'photo'"},
            "text": {"type": "string"}, "why": {"type": "string"}},
            "required": ["target", "text", "why"]}},
        "best": {"type": "integer"},
    },
    "required": ["vibe", "openers", "best"],
}

def ai_openers(name, lines, photo_note):
    prompt = (
        f"Hinge profile of {name}, read from the screen:\n" + "\n".join(lines) +
        (f"\n\nWhat the user sees in her photos: {photo_note}" if photo_note else "") +
        f"\n\nGive a one-line read of her vibe and 4 openers. {STYLE} "
        "For 'target' copy the exact answer text of the prompt the opener is attached to, or 'photo'. "
        "'best' is the 0-based index of the strongest one. Return JSON only."
    )
    # prompt goes in on stdin: on Windows a multi-line argument gets cut at the first newline
    import shutil
    exe = shutil.which("claude.cmd") or shutil.which("claude") or "claude"
    r = subprocess.run([exe, "-p", "--output-format", "json", "--json-schema", json.dumps(SCHEMA)],
                       input=prompt, capture_output=True, text=True, encoding="utf-8")
    try:
        outer = json.loads(r.stdout)
        data = outer.get("structured_output") or outer.get("result")
        return json.loads(data) if isinstance(data, str) else data
    except Exception:
        print("Claude call failed:\n", r.stdout[-800:], r.stderr[-800:]); return None


# ---------- act (only after consent) ----------
def ascii_for_adb(s):
    """adb `input text` can't type emoji. Keep plain text and escape for the device shell."""
    s = unicodedata.normalize("NFKD", s).encode("ascii", "ignore").decode()
    out = []
    for c in s:
        if c == " ": out.append("%s")
        elif c in "\\'\"`$&|;()<>*?#~!{}[]": out.append("\\" + c)
        else: out.append(c)
    return "".join(out)

def find_like_button(target):
    """Scroll to the prompt/photo and return the like button just below/inside it."""
    scroll_top()
    for _ in range(12):
        ns = nodes()
        for i, n in enumerate(ns):
            hit = (target == "photo" and n["t"].endswith("photo") and "Like" not in n["t"]) or \
                  (target != "photo" and target[:40].lower() in n["t"].lower() and n["t"].startswith(("Prompt", "Photo prompt")))
            if hit:
                for m in ns[i + 1:i + 8]:
                    if m["t"] in ("Like prompt", "Like photo", "Like photo prompt", "Like video") and m["b"][3] < NAV_Y:
                        return m
        swipe_down_page()
    return None

def type_comment(text):
    ns = nodes()
    box = next((n for n in ns if n["t"] in ("Edit comment", "Add a comment") or n["cls"].endswith("EditText")), None)
    if not box:
        return False
    tap(*center(box["b"]), "comment box"); time.sleep(1.5)
    sh("shell", "input", "text", ascii_for_adb(text)); time.sleep(0.8)
    sh("shell", "input", "keyevent", "KEYCODE_BACK")   # hide keyboard so you can see the buttons
    return True

def send_buttons():
    return [n["t"] for n in nodes() if n["cls"].endswith("Button") and ("Send" in n["t"] or "Rose" in n["t"])]


# ---------- main loop ----------
def main():
    if "\tdevice" not in sh("devices"):
        sys.exit("Phone not connected. Plug in USB (or wireless debugging) and allow it.")
    print("Hinge Pilot. Open Hinge on Discover. You approve everything; you tap Send.\n")
    while True:
        input("Press Enter to read the profile on screen (Ctrl+C to quit)... ")
        sh("shell", "input", "keyevent", "KEYCODE_WAKEUP")
        if not in_hinge() or not any(n["t"].startswith("Skip ") for n in nodes()):
            print("Hinge Discover isn't on screen (or the phone is locked). Unlock it and open Discover."); continue
        name, lines = read_profile()
        print(f"\n=== {name} ===")
        for l in lines: print("  ", l)
        note = input("\nOne detail from her best photo (optional, Enter to skip): ").strip()
        print("Asking Claude...")
        res = ai_openers(name, lines, note)
        if not res: continue
        print(f"\nVibe: {res['vibe']}\n")
        ops = res["openers"]
        for i, o in enumerate(ops):
            star = "  <- best" if i == res.get("best") else ""
            print(f"[{i+1}] on {o['target'][:50]!r}{star}\n    {o['text']}\n    ({o['why']})")
        ch = input("\nPick 1-4, 'e' to write your own, 's' to skip her, Enter to do nothing: ").strip().lower()
        if ch == "s":
            if input(f"Skip {name}? (y/n) ").lower() == "y":
                b = next((n for n in nodes() if n["t"].startswith("Skip ")), None)
                if b: tap(*center(b["b"]), "Skip"); print("Skipped.")
            continue
        if ch == "e":
            text = input("Your opener: ").strip()
            target = input("Attach to which prompt? paste a few words of it, or 'photo': ").strip() or "photo"
        elif ch.isdigit() and 1 <= int(ch) <= len(ops):
            o = ops[int(ch) - 1]; text, target = o["text"], o["target"]
            edit = input(f"Send as is? Enter = yes, or type a new version: ").strip()
            if edit: text = edit
        else:
            continue
        if input(f"\nLike {name}'s {target[:40]!r} and type:\n  {text}\nGo? (y/n) ").lower() != "y":
            continue
        btn = find_like_button(target)
        if not btn:
            print("Couldn't find that prompt's like button. Do this one by hand."); continue
        tap(*center(btn["b"]), btn["t"]); time.sleep(2)
        if not type_comment(text):
            print("Comment box not found. Type it by hand:\n  " + text); continue
        btns = send_buttons()
        print("\nTyped (emoji dropped, add them on the phone if you want).")
        print("Buttons on screen:", ", ".join(btns) or "?")
        if btns and all(("priority" in b.lower() or "Rose" in b) for b in btns):
            print("!! Only PAID options showing (Rose / priority like). You may be out of free likes.")
        print(">> Check it on your phone and tap Send yourself, or press Back to cancel.\n")


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        print("\nBye.")
