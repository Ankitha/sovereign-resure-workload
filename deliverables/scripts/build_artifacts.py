"""Generate captions and the voice-over transcript directly from the cinematic cut.

The player HTML is the single source of truth for scene timing and narration, so
every derived artifact is regenerated from it rather than maintained by hand.
"""
import pathlib
import re
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
from validate_cut import parse_scenes  # noqa: E402

ROOT = pathlib.Path(__file__).resolve().parents[1]
PLAYER = ROOT / "video" / "sovereign-rescue-player.html"

LEAD_IN = 0.4   # seconds of silence before a scene's narration starts
TAIL = 0.6      # seconds of held silence after the last sentence of a scene

# Subtitle readability limits. A cue is at most two lines, each line at most
# MAX_LINE_CHARS, so a long sentence becomes several cues rather than one
# unreadable block. MAX_CPS is the conventional broadcast ceiling for how fast
# a viewer can comfortably read.
MAX_LINE_CHARS = 42
MAX_CUE_CHARS = MAX_LINE_CHARS * 2
MAX_CPS = 21


def split_sentences(line: str):
    parts = [p.strip() for p in re.split(r"(?<=[.!?])\s+", line) if p.strip()]
    return parts or [line]


def chunk_text(sentence: str, max_chars: int = MAX_CUE_CHARS):
    """Break one sentence into cue-sized pieces, preferring clause boundaries."""
    sentence = sentence.strip()
    if len(sentence) <= max_chars:
        return [sentence]

    words = sentence.split()
    best_index, best_score = None, None
    for i in range(1, len(words)):
        left = " ".join(words[:i])
        if len(left) > max_chars:
            break
        right = " ".join(words[i:])
        # Prefer a break that follows punctuation, then the most even split.
        after_punctuation = 0 if words[i - 1].endswith((",", ";", ":", "--")) else 1
        score = (after_punctuation, abs(len(left) - len(right)))
        if best_score is None or score < best_score:
            best_score, best_index = score, i

    if best_index is None:
        return [sentence]
    return (chunk_text(" ".join(words[:best_index]), max_chars)
            + chunk_text(" ".join(words[best_index:]), max_chars))


def wrap_cue(text: str, max_line: int = MAX_LINE_CHARS):
    """Lay a cue out over at most two balanced lines."""
    if len(text) <= max_line:
        return text
    words = text.split()
    best_index, best_diff = None, None
    for i in range(1, len(words)):
        left = " ".join(words[:i])
        right = " ".join(words[i:])
        if len(left) > max_line or len(right) > max_line:
            continue
        diff = abs(len(left) - len(right))
        if best_diff is None or diff < best_diff:
            best_diff, best_index = diff, i
    if best_index is None:
        return text
    return " ".join(words[:best_index]) + "\n" + " ".join(words[best_index:])


def cue_windows(scenes):
    """Distribute each scene's narration across its window, weighted by length.

    Time is shared by character count rather than word count so that a dense
    clause is given proportionally more screen time, which is what keeps every
    cue under the reading-rate ceiling.
    """
    cues = []
    for sc in scenes:
        start, end = float(sc["start"]), float(sc["end"])
        window_start = start + LEAD_IN
        window_end = max(window_start + 0.5, end - TAIL)
        span = window_end - window_start
        chunks = [c for s in split_sentences(sc["vo"]) for c in chunk_text(s)]
        weights = [len(c) for c in chunks]
        total = sum(weights) or 1
        cursor = window_start
        for chunk, weight in zip(chunks, weights):
            length = span * weight / total
            cues.append((cursor, cursor + length, chunk, int(sc["n"])))
            cursor += length
    return cues


def stamp(sec, sep):
    h = int(sec // 3600)
    m = int((sec % 3600) // 60)
    s = int(sec % 60)
    ms = int(round((sec - int(sec)) * 1000))
    if ms == 1000:
        ms, s = 0, s + 1
    return f"{h:02d}:{m:02d}:{s:02d}{sep}{ms:03d}"


def write_vtt(cues, path):
    out = ["WEBVTT", "", "NOTE Sovereign RESCUE - 2:00 cinematic cut. Generated from the scene timeline.", ""]
    for i, (a, b, txt, n) in enumerate(cues, 1):
        out.append(f"{i}")
        out.append(f"{stamp(a, '.')} --> {stamp(b, '.')}")
        out.append(wrap_cue(txt))
        out.append("")
    path.write_text("\n".join(out), encoding="utf-8")


def write_srt(cues, path):
    out = []
    for i, (a, b, txt, n) in enumerate(cues, 1):
        out.append(str(i))
        out.append(f"{stamp(a, ',')} --> {stamp(b, ',')}")
        out.append(wrap_cue(txt))
        out.append("")
    path.write_text("\n".join(out), encoding="utf-8")


def write_transcript(scenes, cues, path):
    words = sum(len(s["vo"].split()) for s in scenes)
    lines = [
        "# Sovereign RESCUE — Master Voice-Over Transcript",
        "",
        "**Full name:** Recovery Evidence for Sovereign Continuity Under Exclusion  ",
        "**Tagline:** Deployed sovereignly. But can it recover sovereignly?  ",
        "**Subtitle:** Evidence-backed recovery assurance under exclusion.  ",
        "**Runtime:** exactly 02:00.00 (120.000 s)  ",
        f"**Spoken words:** {words} (specification: 210–230)  ",
        f"**Average pace:** {words / 2:.0f} words per minute  ",
        "**Delivery:** calm, authoritative, urgent, credible. Short sentences. No marketing language.",
        "",
        "> This file is generated from `deliverables/video/sovereign-rescue-player.html`.",
        "> Edit the narration there and rerun `python deliverables/scripts/build_artifacts.py`.",
        "",
        "---",
        "",
        "## Scene-by-scene narration",
        "",
        "| Timecode | Scene | Narration | Words | Pace | Direction |",
        "| :--- | :--- | :--- | ---: | ---: | :--- |",
    ]
    running = 0
    for sc in scenes:
        start, end = float(sc["start"]), float(sc["end"])
        wc = len(sc["vo"].split())
        running += wc
        pace = wc / (end - start) * 60
        lines.append(
            f"| **{mmss(start)}–{mmss(end)}** | {int(sc['n']):02d} {sc['tag']} | {sc['vo']} "
            f"| {wc} ({running}) | {pace:.0f} wpm | {sc['dir']} |"
        )

    lines += [
        "",
        "---",
        "",
        "## Continuous read (for the booth)",
        "",
    ]
    for sc in scenes:
        lines.append(f"**{mmss(float(sc['start']))}**  {sc['vo']}")
        lines.append("")

    lines += [
        "---",
        "",
        "## Caption cue sheet",
        "",
        "| # | In | Out | Scene | Caption |",
        "| ---: | :--- | :--- | ---: | :--- |",
    ]
    for i, (a, b, txt, n) in enumerate(cues, 1):
        lines.append(f"| {i} | {stamp(a, '.')} | {stamp(b, '.')} | {n:02d} | {txt} |")
    lines.append("")

    path.write_text("\n".join(lines), encoding="utf-8")


def mmss(sec):
    return f"{int(sec // 60):02d}:{int(sec % 60):02d}"


def write_storyboard(scenes, path):
    words = sum(len(s["vo"].split()) for s in scenes)
    lines = [
        "# Sovereign RESCUE — Time-Coded Storyboard",
        "",
        "**Runtime:** 02:00.00 · **Scenes:** 12 · **Aspect:** 16:9 (1920x1080) · **Frame rate:** 60 fps target",
        "**Product reveal:** 00:42 · **Product and UI screen time:** 78 s",
        "",
        "> Generated from `deliverables/video/sovereign-rescue-player.html`.",
        "> Rerun `python deliverables/scripts/build_artifacts.py` after changing the cut.",
        "",
        "---",
        "",
    ]
    act = None
    for sc in scenes:
        if sc["act"] != act:
            act = sc["act"]
            lines += [f"## {act}", ""]
        start, end = float(sc["start"]), float(sc["end"])
        lines += [
            f"### Scene {int(sc['n']):02d} · {sc['tag']} — {mmss(start)} to {mmss(end)} ({end - start:.0f} s)",
            "",
            f"**On-screen title:** {sc['hud']}",
            "",
            f"**Frame:** {sc['desc']}",
            "",
            f"**Narration:** \"{sc['vo']}\"",
            "",
            f"**Direction:** {sc['dir']}",
            "",
            "---",
            "",
        ]

    lines += [
        "## Cutting notes",
        "",
        "- Scene boundaries are hard cuts except 04 to 05, which is a one-second dissolve through the title card.",
        "- Scene 01 opens on two seconds of true black. Do not trim it; the darkness is the shot.",
        "- Scene 05 is the only full-screen title card. Every other scene is either the world or the product.",
        "- Scene 12 fades the final 0.8 s to black under the brand lockup.",
        "",
        f"**Total narration:** {words} words across 12 scenes.",
        "",
    ]
    path.write_text("\n".join(lines), encoding="utf-8")


def write_narration_script(scenes, path):
    lines = [
        "# Sovereign RESCUE — Live Narration Script",
        "",
        "For presenting the film live with `Presenter mode: ON`, which mutes the synthesized",
        "voice-over and surfaces the teleprompter. Read the bold line; the italics are stage",
        "direction, not spoken.",
        "",
        "**Runtime:** 02:00 · **Pace:** roughly 109 words per minute · keep it calm and unhurried.",
        "",
        "> Generated from `deliverables/video/sovereign-rescue-player.html`.",
        "",
        "---",
        "",
    ]
    act = None
    for sc in scenes:
        if sc["act"] != act:
            act = sc["act"]
            lines += [f"## {act}", ""]
        lines += [
            f"### {mmss(float(sc['start']))} — Scene {int(sc['n']):02d} · {sc['tag']}",
            "",
            f"**\"{sc['vo']}\"**",
            "",
            f"*{sc['dir']}*",
            "",
        ]

    lines += [
        "---",
        "",
        "## If a judge interrupts",
        "",
        "| Question | Answer |",
        "| :--- | :--- |",
        "| \"Is this real or mocked?\" | The flow is real against a cluster. In the film the values are illustrative so the timing is repeatable. |",
        "| \"Does the AI decide the score?\" | No. Rules decide status, evidence proves it, AI explains it, and a human approves every change. |",
        "| \"Do you break production?\" | No. The exercise runs in an isolated replica namespace and is reversible. |",
        "| \"What is the actual proof?\" | Signed observations with source, hash and timestamp. The kubelet's own ImagePullBackOff event is the finding. |",
        "",
        "## Closing line",
        "",
        "> We did not claim resilience. We proved recovery with evidence.",
        "",
    ]
    path.write_text("\n".join(lines), encoding="utf-8")


def write_shot_list(scenes, path):
    lines = [
        "# Sovereign RESCUE — Shot List",
        "",
        "One row per distinct visual beat. Timecodes are the moment the beat begins.",
        "",
        "> Generated from `deliverables/video/sovereign-rescue-player.html`.",
        "",
        "| # | In | Scene | Beat | Motion | Key visual |",
        "| ---: | :--- | ---: | :--- | :--- | :--- |",
    ]
    # Two beats per scene: the establishing frame and the turn inside it.
    shot = 0
    for sc in scenes:
        start, end = float(sc["start"]), float(sc["end"])
        mid = start + (end - start) * 0.55
        sentences = split_sentences(sc["vo"])
        shot += 1
        lines.append(
            f"| {shot} | {mmss(start)} | {int(sc['n']):02d} | Establish — {sc['title']} "
            f"| Slow reveal, no camera move | {sc['desc'].split('.')[0]}. |"
        )
        shot += 1
        turn = sentences[-1] if len(sentences) > 1 else sc["vo"]
        lines.append(
            f"| {shot} | {mmss(mid)} | {int(sc['n']):02d} | Turn — {sc['hud']} "
            f"| Element-level animation only | Lands on: \"{turn}\" |"
        )

    lines += [
        "",
        f"**Total shots:** {shot}",
        "",
        "## Grammar",
        "",
        "- No camera moves. Nothing pans, zooms or shakes. The frame is a console, not a handheld.",
        "- Motion is confined to elements resolving, lines drawing, and values settling.",
        "- Colour carries state: cyan is nominal, green is sovereign and proven, amber is in progress, red is failure.",
        "- Nothing appears without a reason. Every element that animates in corresponds to a spoken clause.",
        "",
    ]
    path.write_text("\n".join(lines), encoding="utf-8")


def verify_cues(cues):
    """Assert every subtitle is physically readable. Returns a list of problems.

    Captions are generated arithmetically rather than timed against a real read,
    so these limits are what stand in for a human checking the subtitle track.
    """
    problems = []
    for i, (start, end, text, _scene) in enumerate(cues):
        number = i + 1
        duration = end - start
        lines = wrap_cue(text).split("\n")

        if duration < 1.0:
            problems.append(f"cue {number}: on screen for only {duration:.2f}s (minimum 1.0s)")
        if duration > 0 and len(text) / duration > MAX_CPS:
            rate = len(text) / duration
            problems.append(f"cue {number}: reads at {rate:.1f} chars/sec (maximum {MAX_CPS})")
        if len(lines) > 2:
            problems.append(f"cue {number}: {len(lines)} lines (maximum 2)")
        for line in lines:
            if len(line) > MAX_LINE_CHARS:
                problems.append(f"cue {number}: line of {len(line)} chars (maximum {MAX_LINE_CHARS})")
        if i + 1 < len(cues) and end > cues[i + 1][0] + 1e-6:
            problems.append(f"cue {number}: overlaps cue {number + 1}")
    return problems


def main():
    scenes = parse_scenes(PLAYER.read_text(encoding="utf-8"))
    cues = cue_windows(scenes)

    problems = verify_cues(cues)
    if problems:
        print("Subtitle readability check FAILED:")
        for problem in problems:
            print(f"  - {problem}")
        return 1

    write_vtt(cues, ROOT / "video" / "captions.vtt")
    write_srt(cues, ROOT / "video" / "captions.srt")
    write_transcript(scenes, cues, ROOT / "scripts" / "voiceover-transcript.md")
    write_storyboard(scenes, ROOT / "storyboard" / "timecoded-storyboard.md")
    write_narration_script(scenes, ROOT / "scripts" / "live-narration-script.md")
    write_shot_list(scenes, ROOT / "video" / "shot-list.md")

    words = sum(len(s["vo"].split()) for s in scenes)
    print(f"Scenes:   {len(scenes)}")
    print(f"Cues:     {len(cues)}")
    print(f"Words:    {words}")
    print(f"Subtitles: {len(cues)} cues, all within {MAX_CPS} chars/sec "
          f"and 2 x {MAX_LINE_CHARS} chars")
    print("Written:  captions.vtt, captions.srt, voiceover-transcript.md,")
    print("          timecoded-storyboard.md, live-narration-script.md, shot-list.md")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
