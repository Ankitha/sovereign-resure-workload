# Sovereign RESCUE — Cinematic Package

Everything needed to present, narrate, edit and re-cut the 2-minute Sovereign RESCUE
executive film, plus the companion 6-slide leadership deck.

**RESCUE** — Recovery Evidence for Sovereign Continuity Under Exclusion
**Subtitle** — Evidence-backed recovery assurance under exclusion.
**Tagline** — Deployed sovereignly. But can it recover sovereignly?

---

## Start here

| I want to... | Open |
| :--- | :--- |
| **Watch the film** | `video/sovereign-rescue-player.html` — press Play |
| **Present it live** | Same file, set `Presenter mode: ON`, read from the teleprompter |
| **Read the script** | `scripts/voiceover-transcript.md` |
| **Show the deck** | `presentation/Sovereign-RESCUE-Executive-Presentation.pptx` |
| **Pitch the idea** | `presentation/sovereign-rescue-idea.pptx` — edit it, or send `sovereign-rescue-idea.pdf` |
| **Hand it to an editor** | `storyboard/timecoded-storyboard.md` + `video/shot-list.md` |

---

## The story

Three acts. Evidence is the hero, not the dashboard.

| Act | Window | What happens |
| :--- | :--- | :--- |
| **I — False confidence** | 00:00 – 00:42 | The world fragments. One sovereign environment survives and every indicator reads green. Then recovery is attempted, and three external requests fail. Healthy did not mean recoverable. |
| **II — Moment of truth** | 00:42 – 01:25 | Sovereign RESCUE onboards the workload, maps the recovery graph, closes the boundary in an isolated replica, and the rebuild fails on a digest that exists only outside the boundary. |
| **III — Proof** | 01:25 – 02:00 | Rules score recoverability, signed evidence proves it, AI explains and proposes, a human approves, and the identical scenario is rerun. Recovery is observed, not claimed. |

The product name does not appear until **00:42**. The problem earns the product.

---

## Contents

```
deliverables/
├── video/
│   ├── sovereign-rescue-player.html    The film. Self-contained, no build, no network.
│   ├── captions.vtt / captions.srt     36 caption cues, generated from the cut.
│   ├── shot-list.md                    24 shots with timecodes and motion grammar.
│   ├── music-and-sound-design.md       Score arc, 24 SFX cues, mix spec, silence budget.
│   ├── capture-frames.js               Playwright frame capture + layout regression check.
│   └── frames/                         One reference still per scene.
├── storyboard/
│   └── timecoded-storyboard.md         12 scenes, frame description and direction.
├── scripts/
│   ├── voiceover-transcript.md         Master narration, per-scene pace, caption cue sheet.
│   ├── live-narration-script.md        Presenter read with stage direction and Q&A.
│   ├── teaser-20s.md                   20-second cut assembled from existing frames.
│   ├── validate_cut.py                 Quality gates. Exits non-zero on failure.
│   └── build_artifacts.py              Regenerates every derived document from the cut.
├── presentation/
│   ├── Sovereign-RESCUE-Executive-Presentation.pptx   8 slides, 16:9.
│   ├── sovereign-rescue-idea.pptx      13 slides, 16:9. The Pitch Fest idea deck.
│   ├── sovereign-rescue-idea.pdf       The same deck, fixed layout, for sending on.
│   ├── generate_presentation.py        Edit here, never the .pptx directly.
│   └── preview_deck.py                 Layout, contrast and colour QA for the deck.
└── assets/
    ├── title-card.png                  1920x1080 title card.
    ├── thumbnail-16x9.png              1280x720 thumbnail.
    └── generate_visual_assets.py
```

---

## The cut

12 scenes, exactly 120.000 seconds, 217 spoken words.

| # | Window | Scene | Beat |
| ---: | :--- | :--- | :--- |
| 01 | 00:00–00:10 | Cold open | Sovereignty meant location |
| 02 | 00:10–00:21 | Global collapse | Routes sever, isolation engages |
| 03 | 00:21–00:31 | Sovereign posture | Everything reads green |
| 04 | 00:31–00:42 | The recovery attempt | Three external requests fail |
| 05 | 00:42–00:53 | Title reveal | **Sovereign RESCUE** |
| 06 | 00:53–01:01 | Onboard | Any Kubernetes workload |
| 07 | 01:01–01:12 | Discover | The recovery graph |
| 08 | 01:12–01:25 | Isolate | `ImagePullBackOff` |
| 09 | 01:25–01:36 | Score | Recovery 58 · Evidence 88 |
| 10 | 01:36–01:44 | Explain & remediate | AI cites, humans approve |
| 11 | 01:44–01:52 | Retest | 58 → 94, 88 → 93 |
| 12 | 01:52–02:00 | Declaration | Proven to recover sovereignly |

---

## Regenerating the package

The player HTML is the single source of truth for scene timing and narration.
Every other document is derived from it, so they cannot drift apart.

```powershell
python deliverables\scripts\validate_cut.py       # quality gates, exits non-zero on failure
python deliverables\scripts\build_artifacts.py    # captions, transcript, storyboard, shot list
python deliverables\presentation\generate_presentation.py
python deliverables\assets\generate_visual_assets.py
```

To re-capture the reference stills and re-run the layout regression check:

```powershell
cd deliverables\video
npm install playwright --no-save
node capture-frames.js
```

---

## Verified quality gates

`validate_cut.py` and `capture-frames.js` both pass:

| Gate | Requirement | Measured | Status |
| :--- | :--- | :--- | :--- |
| Runtime | Exactly 120.000 s | 120.000 s | PASS |
| Scene continuity | No gaps or overlaps | 12 contiguous scenes | PASS |
| Narration length | 210–230 words | 217 words | PASS |
| Narration pace | Deliverable at natural speed | 78–128 wpm, avg 108 | PASS |
| Product reveal | By 00:42 | 00:42 | PASS |
| Product screen time | At least 45 s | 78 s | PASS |
| Geopolitical safety | Fictional nations only | Altheria, Verensk | PASS |
| Render integrity | No errors across the timeline | 240 frames sampled, 0 errors | PASS |
| Caption safe area | No content below y=900 | All 12 scenes clear | PASS |
| Responsive layout | No horizontal overflow | 0 px at 1280 px and 390 px | PASS |
| Deck encoding | ASCII-clean text extraction | 0 non-ASCII characters | PASS |
| Subtitle readability | <= 21 chars/sec, <= 2 x 42 chars, no overlap | 36 cues, 0 violations | PASS |

---

## Ground rules held throughout

These are product-integrity constraints, not stylistic preferences. Keep them in any re-cut.

- **Rules decide status. Evidence proves it. AI explains it. Humans approve it.**
  AI is never shown inventing a score or applying a production change on its own.
- **Production is never touched.** Every disruption runs in an isolated replica namespace
  and is reversible. The film says so out loud, in scene 08.
- **The retest is not weakened.** Scene 11 reruns the identical scenario. The dependency
  changed, not the test. That distinction is the entire proof.
- **Scores are illustrative.** 58/88 → 94/93 are demonstration values for a repeatable cut,
  not benchmark claims.
- **No real nations, leaders, agencies or conflicts.** Altheria and Verensk are invented.

---

## Known limitations

This machine has no `ffmpeg`, LibreOffice or `pdftoppm`, so the film could not be encoded
to `.mp4` here. It is delivered as a deterministic, self-contained HTML5 canvas player that
runs offline at exactly 120 seconds, plus a complete editor-ready package — storyboard,
shot list, captions, transcript and sound design — so a video team can conform it to a
timeline without re-deriving anything. To capture an encode, screen-record the player in
fullscreen at 1920x1080; it is frame-deterministic and will run identically every time.

**Audio is unverified.** The voice-over and the sound cues have never been heard — headless
capture proves pixels, not sound. Caption timing is likewise derived arithmetically from
word and character counts rather than from a real read. The subtitle track is now gated on
readability (reading rate, line length, duration, overlap), so it is guaranteed legible, but
it is not guaranteed to land exactly on a particular narrator's phrasing. Listen once end to
end before this goes in front of an audience, and nudge `LEAD_IN` / `TAIL` in
`build_artifacts.py` if the read drifts.
