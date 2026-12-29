# Sovereign RESCUE: Music & Sound Design Production Plan

**Target duration:** exactly 02:00 (120.000 s)
**Style:** cinematic hybrid — orchestral bed under technological percussion
**Pacing curve:** silence → collapse → false reassurance → failure → investigation → precision → resolution

Cue timings below are keyed to the 12-scene cut. If the cut changes, re-derive them
from `deliverables/storyboard/timecoded-storyboard.md`.

---

## 1. Musical progression (3-act arc)

### Act I — False confidence (00:00 - 00:42)

- **Tempo:** 72 BPM, fluid and atmospheric. No percussion at all until 00:42.
- **00:00 - 00:02** — **Absolute silence over absolute black.** Nothing. This is the most
  important two seconds in the film; the first voice-over line lands in a vacuum.
- **00:02 - 00:10** — A single low analog drone at 42 Hz fades up as the two nations resolve.
  A soft cyan shimmer marks each global route as it draws.
- **00:10 - 00:21** — The drone detunes. Routes sever on discrete beats. Each distant site
  losing power drops one voice out of the pad, so the bed audibly thins.
- **00:21 - 00:31** — **False reassurance.** Warm major-third pad, clean and settled. The
  music sounds like everything is fine, because on screen everything is. Hold it honestly;
  do not telegraph the turn.
- **00:31 - 00:42** — Sub-bass drops out entirely on "Then recovery begins." A cold sine at
  3.2 kHz enters. Three muted dissonances mark the three failed external requests.

### Act II — Moment of truth and the product (00:42 - 01:25)

- **Tempo:** steps cleanly to 112 BPM at the title reveal.
- **00:42** — Title hit. Riser resolves into a bright chime; percussion enters here for the
  first time in the film.
- **00:53 - 01:12** — Dry hi-hat and a D-minor arpeggio under the product sequence. Sub-kick
  on each onboarding step and each dependency snap. Methodical, not frantic.
- **01:12** — **Boundary closes.** Heavy filtered impact, then the arpeggio is high-passed so
  the low end disappears for the whole isolation test. The mix itself feels cut off.
- **01:19 - 01:22** — `ImagePullBackOff`. Two low discordant pulses. Let the log breathe.

### Act III — Evidence and resolution (01:25 - 02:00)

- **01:25 - 01:36** — Low end returns under the gauges. Mechanical ratchets settle on 58 and
  88. Metallic stamp on each evidence card.
- **01:36 - 01:44** — Soft synthetic key-clatter under the AI advisor. Two rising tones
  (C5 to G5) on the human approval gate.
- **01:44 - 01:52** — Strings enter on the retest. Ascending arpeggio as the scores move.
- **01:52 - 02:00** — Broad D-major resolution as the boundary seals. Final chime and a sub
  tail decaying into silence exactly at 02:00.

---

## 2. SFX cue sheet

| Timecode | Scene | Visual event | Cue | Character |
| :--- | ---: | :--- | :--- | :--- |
| `00:02.0` | 01 | First light on Altheria and Verensk | `sfx_world_wake` | Sub-bass swell from silence, 42 Hz, very slow attack. |
| `00:07.5` | 01 | Routes flicker on "the world changed" | `sfx_route_flicker` | Faint high-frequency static, barely present. |
| `00:10.5` | 02 | International routes snap | `sfx_route_sever` | Low-pass whoosh into a digital crackle burst. |
| `00:13.0` | 02 | Distant sites lose power (x4) | `sfx_site_dark` | Four descending clunks, one per site, roughly 0.9 s apart. |
| `00:18.0` | 02 | Isolation mode engaged | `sfx_isolation_seal` | Pneumatic door hiss into a 60 Hz room tone. |
| `00:22.0` | 03 | Posture dashboard resolves green | `sfx_posture_settle` | Four soft affirmative ticks, one per row. |
| `00:31.5` | 04 | Recovery attempt begins | `sfx_optical_drop` | Reverse swell into a sharp sub-drop. |
| `00:34.0` | 04 | External image request fails | `sfx_request_fail` | Muted discordant pulse. Repeat at `00:36.5` and `00:39.0`. |
| `00:40.0` | 04 | Posture fractures to red | `sfx_fracture` | Brittle glass-stress crack, no impact transient. |
| `00:42.0` | 05 | SOVEREIGN RESCUE title reveal | `sfx_logo_whoosh` | Cinematic riser into a bright cyan chime. Percussion enters. |
| `00:49.0` | 05 | Title dissolves into the product shell | `sfx_ui_wake` | Soft interface power-on, wide stereo. |
| `00:55.0` | 06 | Onboarding steps complete (x5) | `sfx_step_commit` | Crisp haptic click with micro-reverb, one per step. |
| `01:03.0` | 07 | Dependency nodes snap into the graph | `sfx_node_snap` | Dry clicks; sovereign nodes left, external nodes right. |
| `01:08.0` | 07 | AI advisor annotates the chain | `sfx_ai_reasoning` | Fast soft key-clatter and data-stream flutter. |
| `01:12.5` | 08 | Boundary closes on the replica | `sfx_boundary_lockdown` | Hydraulic clamp with electric discharge. Low end ducks out. |
| `01:19.5` | 08 | `ImagePullBackOff` detected | `sfx_k8s_failure` | Muted warning chime, two low discordant synth pulses. |
| `01:26.0` | 09 | Gauges ratchet to 58 and 88 | `sfx_gauge_ratchet` | Mechanical dial ticks decelerating into place. |
| `01:30.0` | 09 | Evidence cards seal (x4) | `sfx_evidence_seal` | Metallic stamp, 1760 Hz sine ping. Signed, legal, certain. |
| `01:37.0` | 10 | Advisor cites evidence | `sfx_citation` | Two quick UI confirms as the EV references highlight. |
| `01:42.5` | 10 | Human operator approves | `sfx_operator_approve` | Rising C5 to G5. Warm, deliberate, unmistakably human. |
| `01:45.0` | 11 | Digest resolves locally in 42 ms | `sfx_fast_pull` | High-speed digital zip, zero friction. |
| `01:49.0` | 11 | Scores move 58 to 94 and 88 to 93 | `sfx_score_surge` | Multi-octave ascending arpeggio into a bell strike. |
| `01:53.0` | 12 | Sovereign perimeter seals | `sfx_sovereign_lock` | Resonant forcefield hum, emerald harmonic sustain. |
| `01:57.5` | 12 | Brand lockup and fade | `sfx_brand_resolve` | 35 Hz sub boom decaying over 2.5 s into silence. |

---

## 3. Mixing and voice-over ducking

- **Master true peak:** -1.0 dBTP
- **Integrated loudness:** -14 LUFS (web / broadcast standard)
- **Dialogue:** -18 LUFS isolated
- **Ducking:** music -4.5 dB under voice-over; 40 ms attack, 250 ms release, so the bed
  swells naturally in the gaps between sentences.
- **Panning:**
  - Voice-over: centre, mono-compatible, gentle proximity EQ.
  - Pads and strings: 120% stereo spread.
  - UI cues: pan-matched to screen position. External dependencies sit 35% right;
    sovereign resources sit 25% left. This is consistent across scenes 04, 07 and 08,
    so the audience learns that "outside the boundary" is audibly to the right.

---

## 4. Silence budget

The film has three deliberate silences. Protect all of them in the mix:

| Window | Length | Purpose |
| :--- | ---: | :--- |
| `00:00.0 - 00:02.0` | 2.0 s | The cold open. Black screen, no sound, then one voice. |
| `00:29.0 - 00:31.0` | 2.0 s | After "Sovereignty posture green." The pause is the argument. |
| `01:22.0 - 01:25.0` | 3.0 s | After the rebuild fails. Let the failure sit before the scoring begins. |
