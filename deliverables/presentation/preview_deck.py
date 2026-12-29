"""Approximate PPTX renderer for visual QA.

There is no LibreOffice or PowerPoint in this environment, so a deck can only be
checked by reading XML - which does not reveal whether text overflows its box,
whether shapes collide, or whether anything sits off-slide. This walks the shape
tree and draws it with Pillow at slide scale so those defects become visible.

It is an approximation, not a renderer: no gradients, shadows, autofit or
kerning. It is accurate enough for layout QA, which is what it is for.
"""
import sys
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont
from pptx import Presentation
from pptx.util import Emu

SCALE = 110  # px per inch
FONT_DIR = Path("C:/Windows/Fonts")
FONTS = {
    (False, False): "segoeui.ttf",
    (True, False): "segoeuib.ttf",
    (False, True): "segoeuii.ttf",
    (True, True): "segoeuiz.ttf",
}
_cache = {}


def font(size_pt, bold=False, italic=False):
    key = (round(size_pt), bold, italic)
    if key not in _cache:
        path = FONT_DIR / FONTS[(bold, italic)]
        px = max(6, int(size_pt * SCALE / 72))
        try:
            _cache[key] = ImageFont.truetype(str(path), px)
        except OSError:
            _cache[key] = ImageFont.load_default()
    return _cache[key]


def px(emu):
    return int(Emu(emu).inches * SCALE)


def rgb(color, fallback=(200, 200, 200)):
    try:
        if color and color.type is not None and color.rgb is not None:
            return tuple(color.rgb)
    except (AttributeError, TypeError, ValueError):
        pass
    return fallback


def resolve_colour(run, para, fallback=(230, 230, 230)):
    """Resolve a run's colour the way a strict renderer does, and say so.

    Returns (colour, explicit). ``explicit`` is False when the run carries no
    colour of its own.

    This deliberately does NOT fall back to ``paragraph.font.color``. That
    fallback used to live here, and it is why a deck whose colours sat only on
    <a:pPr><a:defRPr> previewed perfectly and then rendered as black text on a
    black background: the preview was reading the file the way the generator
    wrote it rather than the way a renderer reads it. A QA tool that forgives
    the defect it is meant to catch is worse than no QA tool.
    """
    try:
        source = run.font if run is not None else None
        if source is not None and source.color is not None \
                and source.color.type is not None and source.color.rgb is not None:
            return tuple(source.color.rgb), True
    except (AttributeError, TypeError, ValueError):
        pass
    return fallback, False


def contrast(a, b):
    """WCAG contrast ratio between two RGB tuples."""
    def luminance(colour):
        channels = []
        for value in colour:
            value /= 255
            channels.append(value / 12.92 if value <= 0.03928
                            else ((value + 0.055) / 1.055) ** 2.4)
        return 0.2126 * channels[0] + 0.7152 * channels[1] + 0.0722 * channels[2]
    light, dark = sorted((luminance(a), luminance(b)), reverse=True)
    return (light + 0.05) / (dark + 0.05)


def wrap(draw, text, fnt, max_w):
    lines = []
    for raw in text.split("\n"):
        if not raw.strip():
            lines.append("")
            continue
        words, line = raw.split(" "), ""
        for word in words:
            trial = f"{line} {word}".strip()
            if draw.textlength(trial, font=fnt) <= max_w or not line:
                line = trial
            else:
                lines.append(line)
                line = word
        lines.append(line)
    return lines


def render(path, out_dir):
    prs = Presentation(path)
    out_dir.mkdir(parents=True, exist_ok=True)
    W, H = px(prs.slide_width), px(prs.slide_height)
    findings = []

    for index, slide in enumerate(prs.slides, start=1):
        image = Image.new("RGB", (W, H), (255, 255, 255))
        draw = ImageDraw.Draw(image, "RGBA")
        page_bg = (255, 255, 255)

        for shape in slide.shapes:
            try:
                x, y = px(shape.left), px(shape.top)
                w, h = px(shape.width), px(shape.height)
            except TypeError:
                continue

            behind = page_bg
            if shape.shape_type is not None and shape.has_text_frame is False or shape.fill.type is not None:
                try:
                    fill = rgb(shape.fill.fore_color, None) if shape.fill.type == 1 else None
                except (AttributeError, TypeError, ValueError):
                    fill = None
                try:
                    line = rgb(shape.line.color, None)
                except (AttributeError, TypeError, ValueError):
                    line = None
                if fill or line:
                    draw.rectangle([x, y, x + w, y + h], fill=fill, outline=line, width=2)
                if fill:
                    behind = fill
                    # The full-bleed rectangle drawn first is the page colour
                    # every later shape sits on.
                    if (x, y) == (0, 0) and w >= W and h >= H:
                        page_bg = fill

            if not shape.has_text_frame:
                continue

            cursor = y + 4
            for para in shape.text_frame.paragraphs:
                # python-pptx represents an <a:br/> line break as a vertical tab
                # inside paragraph text. Joining runs alone silently loses them,
                # which would make a correct deck look like run-on text here.
                text = para.text.replace("\x0b", "\n")
                if not text.strip():
                    cursor += int(10 * SCALE / 72)
                    continue
                run0 = para.runs[0] if para.runs else None
                size = (run0.font.size if run0 is not None else None) or para.font.size
                size_pt = size.pt if size else 18
                bold = bool(run0.font.bold if run0 is not None and run0.font.bold is not None else para.font.bold)
                colour, explicit = resolve_colour(run0, para)
                if not explicit:
                    findings.append(
                        f"slide {index}: run has no colour of its own, so a strict renderer "
                        f"paints it with the theme default  |  {text[:48]!r}")
                elif contrast(colour, behind) < 3.0:
                    findings.append(
                        f"slide {index}: text contrast {contrast(colour, behind):.1f}:1 against "
                        f"its background is too low to read  |  {text[:48]!r}")
                fnt = font(size_pt, bold)
                line_h = int(size_pt * 1.25 * SCALE / 72)
                for line in wrap(draw, text, fnt, max(20, w - 8)):
                    draw.text((x + 4, cursor), line, font=fnt, fill=colour)
                    cursor += line_h

            overflow = cursor - (y + h)
            if overflow > 6:
                findings.append(f"slide {index}: text overflows its box by ~{overflow}px  |  {text[:48]!r}")
            if x < -4 or y < -4 or x + w > W + 4 or y + h > H + 4:
                findings.append(f"slide {index}: shape outside the slide  |  {text[:48]!r}")

        image.save(out_dir / f"slide-{index:02d}.png")

    print(f"rendered {len(prs.slides)} slides -> {out_dir}")
    if findings:
        print("\nLAYOUT FINDINGS:")
        for finding in dict.fromkeys(findings):
            print("  " + finding)
    else:
        print("no layout findings")
    return findings


if __name__ == "__main__":
    deck = Path(sys.argv[1] if len(sys.argv) > 1 else "Sovereign-RESCUE-Executive-Presentation.pptx")
    render(deck, Path(sys.argv[2] if len(sys.argv) > 2 else "preview"))
