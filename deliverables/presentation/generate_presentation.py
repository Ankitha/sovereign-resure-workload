"""Generates the Sovereign Rescue executive deck.

Edit this file, never the .pptx - the .pptx is a build artifact.

Design rules this deck follows, because the previous version broke all of them:
  * One idea per slide, stated in the title. The body supports it, never repeats it.
  * The number is the hero. If a slide exists to show 58 -> 94, that has to be
    the biggest thing on it, not a line of 10pt body text.
  * Draw the concept. A boundary should be drawn as a boundary, not listed as
    two bulleted columns.
  * Vary the layout. Six identical grids of outlined rectangles reads as a
    document, not a presentation.
  * Every glyph stays ASCII. python-pptx writes bullets, arrows and curly
    quotes as mojibake in this toolchain, so "->" and "-" are used deliberately.

Run preview_deck.py afterwards to check the result visually.
"""
import sys
from pptx import Presentation
from pptx.util import Inches, Pt
from pptx.dml.color import RGBColor
from pptx.enum.text import PP_ALIGN, MSO_ANCHOR
from pptx.enum.shapes import MSO_SHAPE

# Palette is deliberately identical to the product UI and the film, so the
# three artifacts read as one brand.
BG = RGBColor(0x06, 0x09, 0x12)
CARD = RGBColor(0x0E, 0x17, 0x28)
CARD_DEEP = RGBColor(0x0A, 0x12, 0x20)
BORDER = RGBColor(0x1F, 0x2E, 0x4A)
CYAN = RGBColor(0x22, 0xD3, 0xEE)
GREEN = RGBColor(0x00, 0xE5, 0x99)
RED = RGBColor(0xFF, 0x3F, 0x6C)
AMBER = RGBColor(0xFF, 0xB0, 0x20)
WHITE = RGBColor(0xE8, 0xEE, 0xFC)
MUTED = RGBColor(0x8E, 0xA1, 0xC4)
DIM = RGBColor(0x5A, 0x6B, 0x8C)

FONT = "Segoe UI"
W, H = 13.333, 7.5
MARGIN = 0.75


class Deck:
    def __init__(self):
        self.prs = Presentation()
        self.prs.slide_width = Inches(W)
        self.prs.slide_height = Inches(H)
        self.blank = self.prs.slide_layouts[6]

    # -- primitives --------------------------------------------------------

    def slide(self):
        slide = self.prs.slides.add_slide(self.blank)
        bg = slide.shapes.add_shape(MSO_SHAPE.RECTANGLE, 0, 0, self.prs.slide_width, self.prs.slide_height)
        bg.fill.solid()
        bg.fill.fore_color.rgb = BG
        bg.line.fill.background()
        bg.shadow.inherit = False
        return slide

    @staticmethod
    def _format(para, size, colour, bold):
        """Write the formatting onto every run, not just the paragraph.

        ``paragraph.font`` writes to <a:pPr><a:defRPr>, which is only the
        default for text typed later. A renderer resolves an existing run from
        its own <a:rPr>, then the placeholder and master - so a run without an
        <a:rPr> falls back to the theme text colour, which is black, and
        vanishes against this deck's dark background. PowerPoint on Windows
        happens to read defRPr as a fallback; PowerPoint Online, Google Slides
        and Keynote do not. A paragraph carrying a line break holds several
        runs, so every one of them has to be set.
        """
        for run in para.runs:
            run.font.name = FONT
            run.font.size = Pt(size)
            run.font.bold = bold
            run.font.color.rgb = colour

    def text(self, slide, x, y, w, h, lines, size=12, colour=WHITE, bold=False,
             align=PP_ALIGN.LEFT, spacing=1.0):
        """lines: a string, or a list of (text, size, colour, bold) tuples."""
        box = slide.shapes.add_textbox(Inches(x), Inches(y), Inches(w), Inches(h))
        frame = box.text_frame
        frame.word_wrap = True
        frame.margin_left = frame.margin_right = frame.margin_top = frame.margin_bottom = 0
        if isinstance(lines, str):
            lines = [(lines, size, colour, bold)]
        for index, item in enumerate(lines):
            body, psize, pcolour, pbold = (item if isinstance(item, tuple) else (item, size, colour, bold))
            para = frame.paragraphs[0] if index == 0 else frame.add_paragraph()
            para.text = body
            para.alignment = align
            para.line_spacing = spacing
            para.font.name = FONT
            para.font.size = Pt(psize)
            para.font.bold = pbold
            para.font.color.rgb = pcolour
            self._format(para, psize, pcolour, pbold)
        return box

    def panel(self, slide, x, y, w, h, accent=BORDER, fill=CARD, width=1.25):
        shape = slide.shapes.add_shape(MSO_SHAPE.ROUNDED_RECTANGLE, Inches(x), Inches(y), Inches(w), Inches(h))
        shape.fill.solid()
        shape.fill.fore_color.rgb = fill
        shape.line.color.rgb = accent
        shape.line.width = Pt(width)
        shape.shadow.inherit = False
        shape.adjustments[0] = 0.06
        return shape

    def bar(self, slide, x, y, w, h, colour):
        shape = slide.shapes.add_shape(MSO_SHAPE.RECTANGLE, Inches(x), Inches(y), Inches(w), Inches(h))
        shape.fill.solid()
        shape.fill.fore_color.rgb = colour
        shape.line.fill.background()
        shape.shadow.inherit = False
        return shape

    def chip(self, slide, x, y, w, label, colour, h=0.36):
        shape = self.panel(slide, x, y, w, h, accent=colour, fill=CARD_DEEP, width=1.0)
        frame = shape.text_frame
        frame.word_wrap = True
        frame.margin_left = Inches(0.1)
        frame.margin_right = Inches(0.05)
        frame.margin_top = frame.margin_bottom = 0
        frame.vertical_anchor = MSO_ANCHOR.MIDDLE
        para = frame.paragraphs[0]
        para.text = label
        para.font.name = FONT
        para.font.size = Pt(10)
        para.font.bold = True
        para.font.color.rgb = colour
        self._format(para, 10, colour, True)
        return shape

    def heading(self, slide, eyebrow, title, subtitle=None):
        self.text(slide, MARGIN, 0.45, W - 2 * MARGIN, 0.3, eyebrow.upper(), size=10.5, colour=CYAN, bold=True)
        self.text(slide, MARGIN, 0.78, W - 2 * MARGIN, 0.7, title, size=30, colour=WHITE, bold=True)
        if subtitle:
            self.text(slide, MARGIN, 1.42, W - 2 * MARGIN, 0.4, subtitle, size=13.5, colour=MUTED)

    def stat(self, slide, x, y, w, value, caption, colour, value_size=54, caption_size=10.5):
        """A hero figure with its caption underneath.

        The caption offset has to clear the rendered glyph box, not just the
        point size, or the caption sits on top of the number.
        """
        self.text(slide, x, y, w, value_size / 72.0 * 1.15, value, size=value_size, colour=colour, bold=True, spacing=0.9)
        caption_y = y + value_size / 72.0 * 1.1 + 0.04
        self.text(slide, x, caption_y, w, caption_size / 72.0 * 1.4, caption.upper(),
                  size=caption_size, colour=MUTED, bold=True)
        return caption_y + caption_size / 72.0 * 1.3

    def footnote(self, slide, note):
        self.text(slide, MARGIN, H - 0.55, W - 2 * MARGIN, 0.3, note, size=9, colour=DIM)


def build(path):
    deck = Deck()

    # ======================================================================
    # 1. COVER - the deck has to name itself before it argues anything
    # ======================================================================
    s = deck.slide()
    deck.text(s, MARGIN, 1.15, 8.0, 0.3, "EXECUTIVE BRIEFING", size=11.5, colour=CYAN, bold=True)
    deck.text(s, MARGIN, 1.6, 11.5, 2.0,
              [("SOVEREIGN", 66, WHITE, True),
               ("RESCUE", 66, CYAN, True)], spacing=0.92)
    deck.text(s, MARGIN, 3.8, 10.5, 0.35,
              "Recovery Evidence for Sovereign Continuity Under Exclusion",
              size=15, colour=MUTED)
    deck.text(s, MARGIN, 4.24, 10.5, 0.35,
              "Evidence-backed recovery assurance under exclusion.", size=13, colour=DIM)

    for index, (word, note, accent) in enumerate([
        ("Discover", "Every external assumption", CYAN),
        ("Validate", "Under real exclusion", AMBER),
        ("Prove", "With verifiable evidence", GREEN),
    ]):
        x = MARGIN + index * (3.96 + 0.19)
        deck.panel(s, x, 4.85, 3.96, 1.15, accent=accent)
        deck.bar(s, x, 4.85, 3.96, 0.055, accent)
        deck.text(s, x + 0.3, 5.12, 3.4, 0.35, word.upper(), size=15, colour=accent, bold=True)
        deck.text(s, x + 0.3, 5.52, 3.4, 0.3, note, size=10.5, colour=MUTED)

    deck.footnote(s, "No score moves in this system without a recorded observation behind it.")

    # ======================================================================
    # 2. THE QUESTION - draw the boundary instead of listing it
    # ======================================================================
    s = deck.slide()
    deck.text(s, MARGIN, 0.45, 8.0, 0.3, "THE QUESTION", size=10.5, colour=CYAN, bold=True)
    deck.text(s, MARGIN, 0.78, 11.5, 1.35,
              [("Deployed sovereignly.", 30, WHITE, True),
               ("But can it recover sovereignly?", 30, CYAN, True)], spacing=1.05)
    deck.text(s, MARGIN, 1.95, 11.3, 0.35,
              "A workload can satisfy every residency control while it runs, "
              "and still be unable to rebuild itself.", size=13, colour=MUTED)

    # Sovereign boundary, drawn.
    deck.panel(s, MARGIN, 2.4, 6.05, 3.95, accent=GREEN, fill=CARD_DEEP, width=1.75)
    deck.text(s, MARGIN + 0.25, 2.65, 5.0, 0.28, "INSIDE THE SOVEREIGN BOUNDARY", size=10.5, colour=GREEN, bold=True)
    inside = ["Application runtime - local nodes", "Core data - sovereign Postgres",
              "Local identity - on-prem directory", "Runbooks - offline documentation"]
    for index, label in enumerate(inside):
        deck.chip(s, MARGIN + 0.25, 3.05 + index * 0.66, 5.55, label, GREEN)
    deck.text(s, MARGIN + 0.25, 5.78, 5.55, 0.3, "Survives exclusion. Verifiable locally.", size=10, colour=DIM)

    # Outside, and the fact that the app still reaches for it.
    deck.text(s, 7.35, 2.65, 5.2, 0.28, "REACHED FOR DURING RECOVERY", size=10.5, colour=RED, bold=True)
    outside = ["Public container registry", "Upstream base images and charts",
               "External identity endpoint", "Cloud-hosted rebuild pipeline"]
    for index, label in enumerate(outside):
        deck.chip(s, 7.35, 3.05 + index * 0.66, 5.25, label, RED)
    deck.bar(s, 7.05, 3.08, 0.03, 2.4, RED)
    deck.text(s, 7.35, 5.78, 5.25, 0.3, "Unreachable under exclusion. Unproven.", size=10, colour=DIM)

    # ======================================================================
    # 3. GREEN UNTIL RECOVERY BEGINS - the counts are the hero
    # ======================================================================
    s = deck.slide()
    deck.heading(s, "Act 1: the sovereignty paradox", "Everything is green, until recovery begins.",
                 "Placement inside a sovereign boundary does not establish survivability during disruption.")

    deck.panel(s, MARGIN, 2.15, 5.85, 4.15, accent=GREEN)
    deck.bar(s, MARGIN, 2.15, 5.85, 0.055, GREEN)
    deck.text(s, MARGIN + 0.35, 2.45, 5.0, 0.3, "STEADY STATE", size=10.5, colour=GREEN, bold=True)
    deck.stat(s, MARGIN + 0.35, 2.8, 5.0, "5 / 5", "controls reported passing", GREEN)
    for index, row in enumerate(["Application status - healthy, HTTP 200",
                                 "Data residency - within national borders",
                                 "Network perimeter - restricted and egress-controlled",
                                 "Architecture review - approved and certified",
                                 "Disaster backups - declared available daily"]):
        deck.text(s, MARGIN + 0.35, 4.35 + index * 0.31, 5.2, 0.28, row, size=10.5, colour=WHITE)
    deck.text(s, MARGIN + 0.35, 5.95, 5.2, 0.28, "Audit conclusion: compliant on paper. Zero active alarms.",
              size=10, colour=DIM)

    deck.panel(s, 6.95, 2.15, 5.85, 4.15, accent=RED)
    deck.bar(s, 6.95, 2.15, 5.85, 0.055, RED)
    deck.text(s, 7.3, 2.45, 5.0, 0.3, "REBUILD UNDER EXCLUSION", size=10.5, colour=RED, bold=True)
    deck.stat(s, 7.3, 2.8, 5.0, "0 / 5", "recovery paths available", RED)
    for index, row in enumerate(["Container registry - public registry unreachable",
                                 "Image re-pull - ImagePullBackOff, no local copy",
                                 "Identity verification - external token endpoint offline",
                                 "Package dependencies - public feed times out on init",
                                 "Runbook execution - requires remote operator access"]):
        deck.text(s, 7.3, 4.35 + index * 0.31, 5.2, 0.28, row, size=10.5, colour=WHITE)
    deck.text(s, 7.3, 5.95, 5.2, 0.28, "An application healthy at runtime, and completely unrecoverable.",
              size=10, colour=RED)

    # ======================================================================
    # 4. PLACEMENT IS NOT PROOF - five exposures, numbers lead
    # ======================================================================
    s = deck.slide()
    deck.heading(s, "Act 2: the core exposure", "Placement is not proof.",
                 "If every external connection vanished tomorrow, could this workload reconstruct itself?")

    exposures = [
        ("01", "Artifacts", "Images, base layers, charts and signed manifests must already exist in sovereign storage."),
        ("02", "Identity", "Signing keys, token issuers and RBAC must validate without an external cloud OIDC."),
        ("03", "Operators", "Approved local personnel and offline runbooks must execute recovery unaided."),
        ("04", "Data paths", "Encrypted local volumes, decoupled database instances and deterministic replication."),
        ("05", "Evidence", "Recorded observations of actual recovery, rather than a theoretical assertion."),
    ]
    card_w, gap = 2.34, 0.16
    for index, (number, title, body) in enumerate(exposures):
        x = MARGIN + index * (card_w + gap)
        accent = CYAN if index < 4 else GREEN
        deck.panel(s, x, 2.25, card_w, 2.95, accent=accent)
        deck.text(s, x + 0.25, 2.5, 1.6, 0.7, number, size=34, colour=accent, bold=True)
        deck.text(s, x + 0.25, 3.25, card_w - 0.5, 0.35, title.upper(), size=12.5, colour=WHITE, bold=True)
        deck.bar(s, x + 0.25, 3.62, 0.55, 0.025, accent)
        deck.text(s, x + 0.25, 3.8, card_w - 0.5, 1.8, body, size=10.5, colour=MUTED, spacing=1.15)

    deck.panel(s, MARGIN, 5.55, W - 2 * MARGIN, 0.75, accent=GREEN, fill=CARD_DEEP)
    deck.text(s, MARGIN + 0.35, 5.78, W - 2 * MARGIN - 0.7, 0.35,
              "Each of these is an assumption until a run records an observation of it.",
              size=13, colour=GREEN, bold=True)

    # ======================================================================
    # 5. THE ENGINE - an actual pipeline with direction
    # ======================================================================
    s = deck.slide()
    deck.heading(s, "Act 3: closed-loop assurance engine", "Assess. Validate. Prove.",
                 "A controlled replica converts architecture assumptions into observable recovery evidence.")

    steps = [("1", "Onboard", "Import YAML, Helm charts\nor live cluster objects"),
             ("2", "Discover", "Map internal and external\nboundary crossings"),
             ("3", "Isolate", "Sever every non-sovereign\ndependency in a replica"),
             ("4", "Recover", "Trigger the automated\nrebuild attempt"),
             ("5", "Score", "Rules score only what\nwas actually observed"),
             ("6", "Explain", "Analysis cites the exact\nevidence chain"),
             ("7", "Remediate", "Mirror artifacts locally,\noperator approves"),
             ("8", "Retest", "Rerun the identical test\nto prove the fix")]
    sw, sgap = 2.79, 0.25
    for index, (number, title, body) in enumerate(steps):
        column, row = index % 4, index // 4
        x = MARGIN + column * (sw + sgap)
        y = 2.2 + row * 1.72
        accent = GREEN if index == 7 else CYAN
        deck.panel(s, x, y, sw, 1.55, accent=accent if index in (0, 7) else BORDER)
        deck.text(s, x + 0.22, y + 0.14, sw - 0.44, 0.4, number, size=20, colour=accent, bold=True)
        deck.text(s, x + 0.22, y + 0.52, sw - 0.44, 0.3, title.upper(), size=11.5, colour=WHITE, bold=True)
        deck.text(s, x + 0.22, y + 0.86, sw - 0.44, 0.62, body, size=10, colour=MUTED, spacing=1.15)
        if column < 3:
            deck.text(s, x + sw + 0.045, y + 0.6, 0.16, 0.3, ">", size=14, colour=DIM, bold=True,
                      align=PP_ALIGN.CENTER)

    deck.bar(s, MARGIN, 5.7, W - 2 * MARGIN, 0.025, BORDER)
    deck.text(s, MARGIN, 5.9, 8.4, 0.3, "The loop is what matters", size=14, colour=WHITE, bold=True)
    deck.text(s, MARGIN, 6.22, 8.4, 0.75,
              "Steps 1 to 4 produce evidence. Steps 5 to 8 act on it, then prove the action worked by "
              "rerunning the identical test. Rules calculate the score; analysis explains and cites it.",
              size=11, colour=MUTED, spacing=1.2)

    deck.panel(s, 9.55, 5.82, 3.03, 1.12, accent=GREEN, fill=CARD_DEEP)
    deck.text(s, 9.78, 5.99, 2.6, 0.28, "NEVER AUTOMATIC", size=10, colour=GREEN, bold=True)
    deck.text(s, 9.78, 6.3, 2.6, 0.6,
              "No score rises without an observation. No change applies without approval.",
              size=10, colour=MUTED, spacing=1.15)

    # ======================================================================
    # 6. THE MONEY SLIDE - before and after, at full size
    # ======================================================================
    s = deck.slide()
    deck.heading(s, "Act 3: empirical validation", "Change the dependency, not the test.",
                 "The identical boundary-isolation test, rerun after remediation.")

    deck.panel(s, MARGIN, 2.2, 2.75, 3.3, accent=RED)
    deck.text(s, MARGIN + 0.26, 2.44, 2.3, 0.3, "BEFORE REMEDIATION", size=10, colour=RED, bold=True)
    deck.stat(s, MARGIN + 0.26, 2.80, 2.3, "58", "recovery readiness", RED, value_size=60)
    deck.stat(s, MARGIN + 0.26, 4.02, 2.3, "88", "evidence confidence", RED, value_size=38, caption_size=9.5)
    deck.text(s, MARGIN + 0.26, 5.02, 2.3, 0.3, "STATUS: BLOCKED", size=11, colour=RED, bold=True)

    deck.text(s, 3.62, 3.62, 0.5, 0.5, "->", size=28, colour=MUTED, bold=True, align=PP_ALIGN.CENTER)

    deck.panel(s, 4.18, 2.2, 2.75, 3.3, accent=GREEN)
    deck.text(s, 4.44, 2.44, 2.3, 0.3, "AFTER REMEDIATION", size=10, colour=GREEN, bold=True)
    deck.stat(s, 4.44, 2.80, 2.3, "94", "recovery readiness", GREEN, value_size=60)
    deck.stat(s, 4.44, 4.02, 2.3, "93", "evidence confidence", GREEN, value_size=38, caption_size=9.5)
    deck.text(s, 4.44, 5.02, 2.3, 0.3, "STATUS: PROVEN", size=11, colour=GREEN, bold=True)

    deck.panel(s, 7.25, 2.2, 5.33, 3.3, accent=AMBER)
    deck.text(s, 7.55, 2.44, 4.8, 0.3, "WHAT CHANGED", size=10, colour=AMBER, bold=True)
    for index, row in enumerate(["Mirrored the image digest into the sovereign registry",
                                 "Patched the deployment manifest to the local reference",
                                 "Verified the signed image hash against the local copy",
                                 "Reran the identical exclusion test, unchanged"]):
        deck.text(s, 7.55, 2.85 + index * 0.4, 0.22, 0.28, "-", size=11, colour=AMBER, bold=True)
        deck.text(s, 7.8, 2.85 + index * 0.4, 4.55, 0.28, row, size=11, colour=WHITE)
    deck.bar(s, 7.55, 4.62, 4.78, 0.02, BORDER)
    deck.text(s, 7.55, 4.78, 4.78, 0.6,
              "Every action was proposed with its evidence citation and applied only after a human approved it.",
              size=10, colour=MUTED, spacing=1.15)

    deck.panel(s, MARGIN, 5.6, W - 2 * MARGIN, 1.05, accent=BORDER, fill=CARD_DEEP)
    deck.text(s, MARGIN + 0.35, 5.8, 5.6, 0.3, "EVIDENCE BEFORE", size=10, colour=RED, bold=True)
    deck.text(s, MARGIN + 0.35, 6.1, 5.6, 0.45,
              "EV-104 public registry denied  |  EV-105 digest unavailable  |  ImagePullBackOff",
              size=10, colour=MUTED)
    deck.text(s, 6.9, 5.8, 5.6, 0.3, "EVIDENCE AFTER", size=10, colour=GREEN, bold=True)
    deck.text(s, 6.9, 6.1, 5.6, 0.45,
              "EV-201 local registry pull 42ms  |  EV-202 local identity authenticated  |  EV-203 ready in 14.2s",
              size=10, colour=MUTED)

    deck.footnote(s, "Illustrative values from a verified live Kubernetes replica run. Scores change only when a run records the evidence.")

    # ======================================================================
    # 7. THE STANDARD - the line is the slide
    # ======================================================================
    s = deck.slide()
    deck.heading(s, "Conclusion: the sovereign standard", "True sovereignty must be recoverable.",
                 "From theoretical compliance checklists to empirical recovery assurance.")

    for index, (title, body, accent) in enumerate([
        ("Discover", "Map every assumption across the sovereign boundary before a crisis occurs, rather than assuming an internal workload is free of external dependencies.", CYAN),
        ("Validate", "Test what actually happens in a safe replica when external routes, registries and identities collapse under exclusion.", AMBER),
        ("Prove", "Produce independent, verifiable evidence records that demonstrate recovery against defined objectives.", GREEN),
    ]):
        x = MARGIN + index * (3.96 + 0.19)
        deck.panel(s, x, 2.15, 3.96, 2.25, accent=accent)
        deck.bar(s, x, 2.15, 3.96, 0.055, accent)
        deck.text(s, x + 0.3, 2.45, 3.4, 0.4, title.upper(), size=17, colour=accent, bold=True)
        deck.text(s, x + 0.3, 2.95, 3.4, 1.3, body, size=11, colour=MUTED, spacing=1.2)

    deck.panel(s, MARGIN, 4.7, W - 2 * MARGIN, 1.95, accent=GREEN, fill=CARD_DEEP, width=1.75)
    deck.text(s, MARGIN + 0.45, 4.95, 11.3, 0.3, "SOVEREIGN RESCUE", size=11, colour=GREEN, bold=True)
    deck.text(s, MARGIN + 0.45, 5.35, 11.3, 0.75,
              '"We did not claim resilience. We proved recovery with evidence."',
              size=25, colour=WHITE, bold=True)
    deck.text(s, MARGIN + 0.45, 6.15, 11.3, 0.3, "Deployed sovereignly. Proven to recover sovereignly.",
              size=13, colour=GREEN)

    # ======================================================================
    # 8. CLOSE - thank the room, restate only what was actually proven
    # ======================================================================
    s = deck.slide()
    deck.text(s, MARGIN, 1.35, 8.0, 0.3, "SOVEREIGN RESCUE", size=11.5, colour=CYAN, bold=True)
    deck.text(s, MARGIN, 1.8, 11.5, 1.2, "Thank you.", size=62, colour=WHITE, bold=True)
    deck.text(s, MARGIN, 3.05, 10.5, 0.35, "Questions welcome.", size=17, colour=MUTED)

    for index, (title, body, accent) in enumerate([
        ("Discovered", "An external dependency the architecture never declared.", CYAN),
        ("Proved", "The failure, then the recovery, in a live replica.", AMBER),
        ("Evidenced", "Every score change traced to a recorded observation.", GREEN),
    ]):
        x = MARGIN + index * (3.96 + 0.19)
        deck.panel(s, x, 3.85, 3.96, 1.5, accent=accent)
        deck.bar(s, x, 3.85, 3.96, 0.055, accent)
        deck.text(s, x + 0.3, 4.12, 3.4, 0.35, title.upper(), size=14, colour=accent, bold=True)
        deck.text(s, x + 0.3, 4.52, 3.4, 0.7, body, size=10.5, colour=MUTED, spacing=1.15)

    deck.panel(s, MARGIN, 5.65, W - 2 * MARGIN, 0.95, accent=GREEN, fill=CARD_DEEP, width=1.75)
    deck.text(s, MARGIN + 0.45, 5.88, 11.3, 0.45,
              "Evidence-backed recovery assurance under exclusion.", size=15, colour=GREEN, bold=True)

    deck.prs.save(path)
    return deck.prs


if __name__ == "__main__":
    out = sys.argv[1] if len(sys.argv) > 1 else "Sovereign-RESCUE-Executive-Presentation.pptx"
    prs = build(out)
    print(f"wrote {out} ({len(prs.slides.__iter__.__self__._sldIdLst)} slides)")
