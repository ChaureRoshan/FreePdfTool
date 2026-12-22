#!/usr/bin/env python3
"""Generates the FreePdfTool launcher icon set.

Design: blue -> indigo -> violet gradient tile, a white PDF page with a folded
corner and gradient "PDF" lettering, and an amber editing pencil across the
lower-right corner. Everything is drawn in a 108x108 adaptive-icon space and
supersampled 4x so the PNGs stay crisp at every density.

Run from the project root:  python3 tools/generate_icons.py
"""
from PIL import Image, ImageDraw, ImageFilter, ImageFont
import math
import os

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RES = os.path.join(ROOT, "app", "src", "main", "res")
FONT_PATH = os.path.join(ROOT, "app", "src", "main", "assets", "fonts", "Selawik-Bold.ttf")
PREVIEW_DIR = os.path.join(ROOT, "dist")

SS = 4  # supersampling factor

# Gradient stops for the tile background (top-left -> bottom-right).
BG_STOPS = [(0.0, (37, 99, 235)), (0.5, (79, 70, 229)), (1.0, (124, 58, 237))]
# Gradient for the "PDF" lettering on the white page.
TEXT_STOPS = [(0.0, (67, 56, 202)), (1.0, (109, 40, 217))]
# Subtle white -> lavender paper shade.
PAPER_STOPS = [(0.0, (255, 255, 255)), (1.0, (238, 242, 255))]
# Folded corner shade.
FOLD_STOPS = [(0.0, (224, 231, 255)), (1.0, (165, 180, 252))]

# Page geometry in the 108x108 adaptive space (content centred on 54,54,
# fitting inside the 66dp safe-zone circle).
PAGE_X0, PAGE_Y0, PAGE_X1, PAGE_Y1 = 35.0, 28.0, 73.0, 80.0
FOLD = 11.0
PAGE_RADIUS = 5.0
TEXT_CENTER = (54.0, 45.8)
PENCIL_CENTER = (62.3, 60.4)
PENCIL_LENGTH = 29.0
PENCIL_WIDTH = 6.2

DENSITIES = {
    "mdpi": 1.0,
    "hdpi": 1.5,
    "xhdpi": 2.0,
    "xxhdpi": 3.0,
    "xxxhdpi": 4.0,
}


def lerp(a, b, t):
    return tuple(int(round(a[i] + (b[i] - a[i]) * t)) for i in range(3))


def stop_color(stops, t):
    t = max(0.0, min(1.0, t))
    for i in range(len(stops) - 1):
        t0, c0 = stops[i]
        t1, c1 = stops[i + 1]
        if t <= t1:
            return lerp(c0, c1, (t - t0) / (t1 - t0) if t1 > t0 else 0.0)
    return stops[-1][1]


def make_background(size):
    """Diagonal gradient with a soft highlight top-left and violet glow bottom-right."""
    n = 256
    small = Image.new("RGB", (n, n))
    px = small.load()
    for y in range(n):
        fy = y / (n - 1)
        for x in range(n):
            fx = x / (n - 1)
            r, g, b = stop_color(BG_STOPS, (fx + fy) / 2.0)
            # Cool highlight near the top-left corner.
            d1 = math.hypot(fx - 0.12, fy - 0.04)
            h1 = max(0.0, 1.0 - d1 / 0.72) ** 2 * 0.26
            # Lighter violet bloom near the bottom-right corner.
            d2 = math.hypot(fx - 0.96, fy - 0.98)
            h2 = max(0.0, 1.0 - d2 / 0.62) ** 2 * 0.34
            r = r * (1 - h1) + 147 * h1
            g = g * (1 - h1) + 197 * h1
            b = b * (1 - h1) + 253 * h1
            r = r * (1 - h2) + 192 * h2
            g = g * (1 - h2) + 132 * h2
            b = b * (1 - h2) + 252 * h2
            px[x, y] = (int(min(255, r)), int(min(255, g)), int(min(255, b)))
    return small.resize((size, size), Image.LANCZOS).convert("RGBA")


def linear_layer(size, stops, horizontal=False):
    """Full-canvas linear gradient layer at a fixed small resolution, resized up."""
    n = 64
    small = Image.new("RGB", (n, n))
    px = small.load()
    for y in range(n):
        for x in range(n):
            t = (x / (n - 1)) if horizontal else (y / (n - 1))
            px[x, y] = stop_color(stops, t)
    return small.resize((size, size), Image.LANCZOS).convert("RGBA")


def render_pencil(scale):
    """Amber pencil pointing down-left, drawn horizontally then rotated 45 deg CCW."""
    length_px = int(round(PENCIL_LENGTH * scale))
    width_px = int(round(PENCIL_WIDTH * scale))
    p = Image.new("RGBA", (length_px, width_px), (0, 0, 0, 0))
    d = ImageDraw.Draw(p)

    def sx(v):
        return v / PENCIL_LENGTH * length_px

    mid = width_px / 2.0
    w = width_px

    # Graphite tip.
    d.polygon([(sx(0.0), mid), (sx(1.7), 0), (sx(1.7), w)], fill=(31, 41, 55, 255))
    # Wood cone (two-tone for a little depth).
    d.polygon([(sx(1.6), mid), (sx(5.2), 0), (sx(5.2), mid)], fill=(254, 243, 199, 255))
    d.polygon([(sx(1.6), mid), (sx(5.2), mid), (sx(5.2), w)], fill=(253, 230, 138, 255))
    # Painted body.
    d.rectangle([sx(5.2), 0, sx(23.2), mid], fill=(252, 211, 77, 255))
    d.rectangle([sx(5.2), mid, sx(23.2), w], fill=(245, 158, 11, 255))
    d.rounded_rectangle(
        [sx(6.2), w * 0.15, sx(22.3), w * 0.31],
        radius=max(1, int(w * 0.07)),
        fill=(254, 243, 199, 135),
    )
    # Metal ferrule.
    d.rectangle([sx(23.2), 0, sx(25.4), w], fill=(203, 213, 225, 255))
    d.rectangle([sx(23.2), 0, sx(25.4), mid], fill=(226, 232, 240, 255))
    for rx in (23.9, 24.65):
        d.line([(sx(rx), 0), (sx(rx), w)], fill=(148, 163, 184, 255), width=max(1, int(w * 0.04)))
    # Rose eraser with rounded outer end.
    d.rounded_rectangle(
        [sx(25.4), 0, length_px - 1, w - 1],
        radius=max(1, int(w * 0.38)),
        fill=(251, 113, 133, 255),
    )
    d.rectangle([sx(25.4), 0, sx(26.6), w], fill=(251, 113, 133, 255))
    d.rounded_rectangle(
        [sx(26.4), w * 0.15, sx(28.3), w * 0.31],
        radius=max(1, int(w * 0.07)),
        fill=(254, 205, 211, 140),
    )
    # rotate(+45) is counter-clockwise in PIL: the left tip ends up bottom-left.
    return p.rotate(45, resample=Image.BICUBIC, expand=True)


def render_content(size, content_scale=1.0):
    """Page + PDF lettering + pencil on a transparent square canvas of `size` px."""
    scale = (size / 108.0) * content_scale
    cx = cy = size / 2.0

    def pt(x, y):
        return (cx + (x - 54.0) * scale, cy + (y - 54.0) * scale)

    def u(v):
        return v * scale

    img = Image.new("RGBA", (size, size), (0, 0, 0, 0))

    # ---- Page silhouette (rounded rect with the top-right corner cut away) ----
    mask = Image.new("L", (size, size), 0)
    md = ImageDraw.Draw(mask)
    md.rounded_rectangle(
        [pt(PAGE_X0, PAGE_Y0), pt(PAGE_X1, PAGE_Y1)], radius=u(PAGE_RADIUS), fill=255
    )
    cut = [
        pt(PAGE_X1 - FOLD, PAGE_Y0),
        pt(PAGE_X1 - FOLD, PAGE_Y0 - 1.5),
        pt(PAGE_X1 + 1.5, PAGE_Y0 - 1.5),
        pt(PAGE_X1 + 1.5, PAGE_Y0 + FOLD),
        pt(PAGE_X1, PAGE_Y0 + FOLD),
    ]
    md.polygon(cut, fill=0)

    # Soft drop shadow under the page.
    sh_mask = Image.new("L", (size, size), 0)
    sh_mask.paste(mask, (0, int(round(u(2.3)))))
    sh_mask = sh_mask.filter(ImageFilter.GaussianBlur(u(2.4)))
    sh_alpha = sh_mask.point(lambda v: int(v * 0.32))
    shadow = Image.new("RGBA", (size, size), (15, 23, 42, 255))
    shadow.putalpha(sh_alpha)
    img.alpha_composite(shadow)

    # Paper fill with a very light top-left -> bottom-right tint.
    paper = linear_layer(size, PAPER_STOPS)
    page = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    page.paste(paper, (0, 0), mask)
    img.alpha_composite(page)

    # ---- Folded corner flap ----
    fold_layer = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    tri = [pt(PAGE_X1 - FOLD, PAGE_Y0), pt(PAGE_X1, PAGE_Y0 + FOLD), pt(PAGE_X1 - FOLD, PAGE_Y0 + FOLD)]
    tri_mask = Image.new("L", (size, size), 0)
    ImageDraw.Draw(tri_mask).polygon(tri, fill=255)
    fold_layer.paste(linear_layer(size, FOLD_STOPS), (0, 0), tri_mask)
    img.alpha_composite(fold_layer)

    # ---- "PDF" lettering ----
    target_w = u(26.5)
    probe = ImageFont.truetype(FONT_PATH, 100)
    pb = probe.getbbox("PDF")
    font_size = max(8, int(round(100 * target_w / float(pb[2] - pb[0]))))
    font = ImageFont.truetype(FONT_PATH, font_size)
    tb = font.getbbox("PDF")
    tw, th = tb[2] - tb[0], tb[3] - tb[1]
    tx, ty = pt(*TEXT_CENTER)
    ox = int(round(tx - tw / 2.0 - tb[0]))
    oy = int(round(ty - th / 2.0 - tb[1]))
    tmask = Image.new("L", (size, size), 0)
    ImageDraw.Draw(tmask).text((ox, oy), "PDF", font=font, fill=255)
    letters = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    letters.paste(linear_layer(size, TEXT_STOPS, horizontal=True), (0, 0), tmask)
    img.alpha_composite(letters)

    # ---- Pencil ----
    pencil = render_pencil(scale)
    ptx, pty = pt(*PENCIL_CENTER)
    layer = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    layer.alpha_composite(
        pencil,
        (int(round(ptx - pencil.width / 2.0)), int(round(pty - pencil.height / 2.0))),
    )
    pa = layer.split()[3]
    psh = Image.new("L", (size, size), 0)
    psh.paste(pa, (int(round(u(0.6))), int(round(u(1.2)))))
    psh = psh.filter(ImageFilter.GaussianBlur(u(0.9))).point(lambda v: int(v * 0.30))
    pshadow = Image.new("RGBA", (size, size), (15, 23, 42, 255))
    pshadow.putalpha(psh)
    img.alpha_composite(pshadow)
    img.alpha_composite(layer)

    return img


def make_foreground(out_px, content_scale=1.0):
    size = out_px * SS
    content = render_content(size, content_scale)
    return content.resize((out_px, out_px), Image.LANCZOS)


def make_legacy_icon(out_px, round_icon, content_scale):
    size = out_px * SS
    bg = make_background(size)
    mask = Image.new("L", (size, size), 0)
    md = ImageDraw.Draw(mask)
    if round_icon:
        md.ellipse([0, 0, size - 1, size - 1], fill=255)
    else:
        md.rounded_rectangle([0, 0, size - 1, size - 1], radius=int(round(size * 0.22)), fill=255)
    icon = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    icon.paste(bg, (0, 0), mask)
    icon.alpha_composite(render_content(size, content_scale))
    # Clip everything to the outer silhouette (keeps shadows inside the tile).
    clipped = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    clipped.paste(icon, (0, 0), mask)
    return clipped.resize((out_px, out_px), Image.LANCZOS)


def main():
    # Adaptive-icon foregrounds: 108dp canvas.
    adaptive_sizes = {"mdpi": 108, "hdpi": 162, "xhdpi": 216, "xxhdpi": 324, "xxxhdpi": 432}
    # Legacy launcher icons: 48dp canvas.
    legacy_sizes = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}

    for density, px in adaptive_sizes.items():
        folder = os.path.join(RES, "mipmap-" + density)
        os.makedirs(folder, exist_ok=True)
        fg = make_foreground(px, 1.0)
        fg.save(os.path.join(folder, "ic_launcher_foreground.png"), optimize=True)

    for density, px in legacy_sizes.items():
        folder = os.path.join(RES, "mipmap-" + density)
        os.makedirs(folder, exist_ok=True)
        square = make_legacy_icon(px, round_icon=False, content_scale=1.30)
        square.save(os.path.join(folder, "ic_launcher.png"), optimize=True)
        rnd = make_legacy_icon(px, round_icon=True, content_scale=1.22)
        rnd.save(os.path.join(folder, "ic_launcher_round.png"), optimize=True)

    # Previews for review (not shipped).
    os.makedirs(PREVIEW_DIR, exist_ok=True)
    prev_square = make_legacy_icon(512, round_icon=False, content_scale=1.30)
    prev_square.save(os.path.join(PREVIEW_DIR, "icon-preview-square.png"), optimize=True)
    prev_round = make_legacy_icon(512, round_icon=True, content_scale=1.22)
    prev_round.save(os.path.join(PREVIEW_DIR, "icon-preview-round.png"), optimize=True)

    # Sheet: adaptive icon as circular launcher mask + legacy sizes.
    sheet = Image.new("RGBA", (780, 800), (245, 246, 250, 255))
    adaptive_bg = make_background(432)
    circ_mask = Image.new("L", (432, 432), 0)
    ImageDraw.Draw(circ_mask).ellipse([0, 0, 431, 431], fill=255)
    tmp = Image.new("RGBA", (432, 432), (0, 0, 0, 0))
    tmp.paste(adaptive_bg, (0, 0), circ_mask)
    tmp.alpha_composite(make_foreground(432, 1.0))
    adaptive = Image.new("RGBA", (432, 432), (0, 0, 0, 0))
    adaptive.paste(tmp, (0, 0), circ_mask)
    adaptive = adaptive.resize((280, 280), Image.LANCZOS)
    sheet.alpha_composite(adaptive, (30, 40))
    sheet.alpha_composite(prev_square.resize((240, 240), Image.LANCZOS), (360, 40))
    sheet.alpha_composite(prev_round.resize((220, 220), Image.LANCZOS), (390, 280))
    small = [make_legacy_icon(px, False, 1.30) for px in (192, 144, 96, 72, 48)]
    x = 30
    for s in small:
        sheet.alpha_composite(s, (x, 775 - s.height))
        x += s.width + 14
    sheet.save(os.path.join(PREVIEW_DIR, "icon-preview-sheet.png"))
    print("icons generated")


if __name__ == "__main__":
    main()
