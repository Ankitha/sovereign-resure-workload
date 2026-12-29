import os
from PIL import Image, ImageDraw, ImageFont

def get_font(size, bold=False):
    # Try system fonts on Windows
    font_names = [
        "C:\\Windows\\Fonts\\segoeuib.ttf" if bold else "C:\\Windows\\Fonts\\segoeui.ttf",
        "C:\\Windows\\Fonts\\arialbd.ttf" if bold else "C:\\Windows\\Fonts\\arial.ttf",
        "C:\\Windows\\Fonts\\calibrib.ttf" if bold else "C:\\Windows\\Fonts\\calibri.ttf"
    ]
    for fn in font_names:
        if os.path.exists(fn):
            try:
                return ImageFont.truetype(fn, size)
            except Exception:
                pass
    return ImageFont.load_default()

def draw_grid_and_radial(draw, width, height):
    # Grid lines
    grid_color = (15, 25, 48)
    for x in range(0, width, 60):
        draw.line([(x, 0), (x, height)], fill=grid_color, width=1)
    for y in range(0, height, 60):
        draw.line([(0, y), (width, y)], fill=grid_color, width=1)

def create_thumbnail(out_path):
    width, height = 1920, 1080
    img = Image.new("RGBA", (width, height), (7, 11, 22, 255))
    draw = ImageDraw.Draw(img)
    draw_grid_and_radial(draw, width, height)

    # Ambient glow around sovereign boundary
    # Center: (960, 540)
    # Draw boundary circle (electric cyan)
    cx, cy, r = 960, 560, 240
    for dr in range(25, 0, -5):
        alpha_val = int(12 * (1 - dr/25))
        draw.ellipse([cx - r - dr, cy - r - dr, cx + r + dr, cy + r + dr], outline=(0, 240, 255, alpha_val), width=4)
    draw.ellipse([cx - r, cy - r, cx + r, cy + r], outline=(0, 240, 255, 255), width=4)

    # Internal safe node
    draw.ellipse([cx - 90, cy - 90, cx + 90, cy + 90], fill=(15, 23, 42, 240), outline=(0, 229, 153, 255), width=3)
    
    # Broken external dependency route (Red)
    ext_x, ext_y = 1550, 420
    draw.line([(cx + 170, cy - 170), (ext_x, ext_y)], fill=(255, 51, 102, 220), width=4)
    # Draw dashed red line indicators or markers
    draw.ellipse([ext_x - 70, ext_y - 70, ext_x + 70, ext_y + 70], fill=(25, 15, 25, 240), outline=(255, 51, 102, 255), width=3)

    # Labels on nodes
    f_node = get_font(20, bold=True)
    f_sub = get_font(15, bold=False)
    
    draw.text((cx, cy - 15), "ORDERS API", fill=(255, 255, 255), font=f_node, anchor="mm")
    draw.text((cx, cy + 18), "LOCAL REPLICA (HEALTHY)", fill=(0, 229, 153), font=f_sub, anchor="mm")

    draw.text((ext_x, ext_y - 12), "PUBLIC REGISTRY", fill=(255, 255, 255), font=f_node, anchor="mm")
    draw.text((ext_x, ext_y + 16), "SEVERED EXCLUSION", fill=(255, 51, 102), font=f_sub, anchor="mm")

    # Boundary Badge
    f_badge = get_font(18, bold=True)
    draw.rounded_rectangle([cx - 180, cy - r - 25, cx + 180, cy - r + 25], radius=8, fill=(15, 23, 42, 255), outline=(0, 240, 255, 255), width=2)
    draw.text((cx, cy - r), "SOVEREIGN BOUNDARY PERIMETER", fill=(0, 240, 255), font=f_badge, anchor="mm")

    # Top Brand Header
    f_brand = get_font(22, bold=True)
    draw.text((120, 100), "SOVEREIGN RESCUE", fill=(0, 240, 255), font=f_brand)
    
    f_tag = get_font(16, bold=False)
    draw.text((120, 140), "RECOVERY EVIDENCE FOR SOVEREIGN CONTINUITY UNDER EXCLUSION", fill=(148, 163, 184), font=f_tag)

    # Big Punchy Hero Headline
    f_hero = get_font(60, bold=True)
    draw.text((120, 230), "Deployed Sovereignly.", fill=(255, 255, 255), font=f_hero)
    draw.text((120, 310), "But Can It Recover Sovereignly?", fill=(0, 240, 255), font=f_hero)

    # Score Callout Cards at Bottom Left
    f_score_title = get_font(18, bold=True)
    f_score_num = get_font(48, bold=True)
    f_score_label = get_font(14, bold=False)

    # Card 1: Before Score (58)
    draw.rounded_rectangle([120, 840, 420, 980], radius=12, fill=(15, 23, 42, 230), outline=(255, 51, 102, 255), width=2)
    draw.text((145, 865), "INITIAL RUN: FAILED", fill=(255, 51, 102), font=f_score_title)
    draw.text((145, 930), "58", fill=(255, 255, 255), font=f_score_num)
    draw.text((220, 920), "/ 100  RECOVERY SCORE", fill=(148, 163, 184), font=f_score_label)
    draw.text((220, 945), "Evidence Conf: 88%", fill=(0, 240, 255), font=f_score_label)

    # Card 2: After Score (94)
    draw.rounded_rectangle([450, 840, 750, 980], radius=12, fill=(15, 23, 42, 230), outline=(0, 229, 153, 255), width=2)
    draw.text((475, 865), "RETEST: PROVEN", fill=(0, 229, 153), font=f_score_title)
    draw.text((475, 930), "94", fill=(255, 255, 255), font=f_score_num)
    draw.text((550, 920), "/ 100  RECOVERY SCORE", fill=(148, 163, 184), font=f_score_label)
    draw.text((550, 945), "Evidence Conf: 93%", fill=(0, 240, 255), font=f_score_label)

    # Bottom Right Punchy Badge
    f_punch = get_font(20, bold=True)
    draw.rounded_rectangle([1220, 870, 1800, 960], radius=10, fill=(15, 23, 42, 240), outline=(0, 240, 255, 255), width=2)
    draw.text((1510, 915), "2-MINUTE CINEMATIC EXECUTIVE BRIEFING", fill=(0, 240, 255), font=f_punch, anchor="mm")

    # Save
    img.save(out_path, "PNG")
    print(f"Thumbnail saved: {out_path}")

def create_title_card(out_path):
    width, height = 1920, 1080
    img = Image.new("RGBA", (width, height), (5, 8, 17, 255))
    draw = ImageDraw.Draw(img)
    draw_grid_and_radial(draw, width, height)

    cx, cy = 960, 500

    f_tag = get_font(22, bold=True)
    draw.text((cx, cy - 140), "MICROSOFT SOVEREIGN RECOVERY ASSURANCE", fill=(0, 240, 255), font=f_tag, anchor="mm")

    f_title = get_font(84, bold=True)
    draw.text((cx, cy - 40), "SOVEREIGN RESCUE", fill=(255, 255, 255), font=f_title, anchor="mm")

    f_sub = get_font(32, bold=False)
    draw.text((cx, cy + 60), "Evidence-backed recovery assurance under exclusion.", fill=(0, 229, 153), font=f_sub, anchor="mm")

    f_desc = get_font(20, bold=False)
    draw.text((cx, cy + 140), "Recovery Evidence for Sovereign Continuity Under Exclusion", fill=(148, 163, 184), font=f_desc, anchor="mm")

    # Bottom quote
    f_quote = get_font(22, bold=True)
    draw.text((cx, 880), "\"We did not claim resilience. We proved recovery with evidence.\"", fill=(255, 255, 255), font=f_quote, anchor="mm")
    
    f_cite = get_font(16, bold=False)
    draw.text((cx, 930), "2-Minute Executive Pitch Film & Companion Technical Verification", fill=(100, 116, 139), font=f_cite, anchor="mm")

    img.save(out_path, "PNG")
    print(f"Title card saved: {out_path}")

if __name__ == "__main__":
    # Resolved relative to this file so the generator works from any directory.
    here = os.path.dirname(os.path.abspath(__file__))
    create_thumbnail(os.path.join(here, "thumbnail-16x9.png"))
    create_title_card(os.path.join(here, "title-card.png"))
