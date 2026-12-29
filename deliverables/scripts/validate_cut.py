"""Validate the Sovereign RESCUE cinematic cut against its production quality gates."""
import json
import pathlib
import re
import sys

PLAYER = pathlib.Path(__file__).resolve().parents[1] / "video" / "sovereign-rescue-player.html"

FIELD = re.compile(r'^\s*(n|start|end|vo|tag|title|hud|desc|dir|act):\s*(.+?),?\s*$')


def parse_scenes(html: str):
    block = html.split("const SCENES = [", 1)[1].split("\n];", 1)[0]
    scenes, current = [], {}
    for raw in block.splitlines():
        line = raw.strip()
        if line.startswith("{"):
            current = {}
            line = line[1:].strip()
        if line.startswith("}"):
            if current:
                scenes.append(current)
                current = {}
            continue
        for part in re.split(r",\s*(?=[a-z]+:)", line):
            m = FIELD.match(part)
            if not m:
                continue
            key, value = m.group(1), m.group(2).strip().rstrip(",")
            if value.startswith('"') and value.endswith('"'):
                value = json.loads(value)
            elif value.startswith('"'):
                value = value[1:]
            current[key] = value
    if current:
        scenes.append(current)
    return scenes


def check(label, condition, detail):
    status = "PASS" if condition else "FAIL"
    print(f"[{status}] {label}: {detail}")
    return condition


def main() -> int:
    html = PLAYER.read_text(encoding="utf-8")
    scenes = parse_scenes(html)
    ok = True

    ok &= check("Scene count", len(scenes) == 12, f"{len(scenes)} scenes parsed")

    starts = [float(s["start"]) for s in scenes]
    ends = [float(s["end"]) for s in scenes]
    ok &= check("Timeline starts at 0", starts[0] == 0, f"first start = {starts[0]}")
    ok &= check("Timeline ends at 120", ends[-1] == 120, f"last end = {ends[-1]}")

    contiguous = all(ends[i] == starts[i + 1] for i in range(len(scenes) - 1))
    ok &= check("No gaps or overlaps", contiguous, "every scene end equals the next scene start")

    words = sum(len(s["vo"].split()) for s in scenes)
    ok &= check("Voice-over word count", 210 <= words <= 230, f"{words} words (target 210-230)")

    # product/title reveal must land by 00:42
    reveal = next(s for s in scenes if s["tag"] == "TITLE REVEAL")
    ok &= check("Product revealed by 00:42", float(reveal["start"]) <= 42,
                f"title reveal at {float(reveal['start']):.0f}s")

    ui_start = float(reveal["start"])
    ok &= check("Meaningful UI >= 45s", (120 - ui_start) >= 45, f"{120 - ui_start:.0f}s of product/UI time")

    print("\nPer-scene delivery rate (words per minute):")
    pace_ok = True
    for s in scenes:
        dur = float(s["end"]) - float(s["start"])
        wc = len(s["vo"].split())
        wpm = wc / dur * 60
        flag = "" if wpm <= 150 else "  <-- too fast"
        if wpm > 150:
            pace_ok = False
        print(f"  Scene {int(s['n']):02d}  {dur:5.1f}s  {wc:3d}w  {wpm:6.1f} wpm{flag}")
    ok &= check("Deliverable pace (<=150 wpm)", pace_ok, "all scenes within natural narration pace")

    forbidden = ["Russia", "Ukraine", "China", "NATO", "USA", "United States"]
    hits = [w for w in forbidden if re.search(rf"\b{w}\b", html)]
    ok &= check("Fictional nations only", not hits, hits or "no real nations, leaders or conflicts referenced")

    print(f"\nTotal runtime: {ends[-1] - starts[0]:.1f}s   Voice-over: {words} words")
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
