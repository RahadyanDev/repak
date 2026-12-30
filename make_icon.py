#!/usr/bin/env python3
"""Generate Repak launcher icons.

Design: two overlapping rounded squares (clone / repackage) on a
teal-to-indigo gradient, a package cube on the front square, and an
orange badge. Drawn supersampled, then downscaled per density.
"""
import os
from PIL import Image, ImageDraw

BASE = os.path.dirname(os.path.abspath(__file__))
RES = os.path.join(BASE, "res")

TOP = (20, 184, 166)      # teal-500
BOTTOM = (67, 56, 202)    # indigo-700
TEAL_DARK = (15, 118, 110)
ORANGE = (249, 115, 22)


def gradient(size):
    img = Image.new("RGB", (size, size))
    px = img.load()
    for y in range(size):
        for x in range(size):
            t = (x + y) / (2 * size)
            px[x, y] = tuple(int(TOP[i] + (BOTTOM[i] - TOP[i]) * t) for i in range(3))
    return img


def draw_glyph(img, scale=1.0):
    """Draw the Repak glyph centered on img (RGBA), scaled about center."""
    size = img.size[0]
    overlay = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    d = ImageDraw.Draw(overlay)

    def pt(x, y):
        cx = cy = size / 2
        return (cx + (x - 0.5) * size * scale, cy + (y - 0.5) * size * scale)

    def box(x0, y0, x1, y1):
        a = pt(x0, y0)
        b = pt(x1, y1)
        return [a[0], a[1], b[0], b[1]]

    radius = size * 0.11 * scale
    # Back square (the original), translucent white
    d.rounded_rectangle(box(0.36, 0.13, 0.87, 0.64), radius=radius,
                        fill=(255, 255, 255, 110))
    # Front square (the repack/clone), solid white
    d.rounded_rectangle(box(0.13, 0.36, 0.64, 0.87), radius=radius,
                        fill=(255, 255, 255, 255))

    # Package cube on the front square, teal line work
    cx, cy = pt(0.385, 0.615)
    w = size * 0.135 * scale   # half width
    h = size * 0.075 * scale   # top diamond half height
    depth = size * 0.145 * scale
    line = max(2, int(size * 0.028 * scale))
    top = [(cx, cy - depth), (cx + w, cy - depth + h), (cx, cy - depth + 2 * h),
           (cx - w, cy - depth + h)]
    d.polygon(top, fill=TEAL_DARK + (255,))
    d.polygon([top[3], top[2], (cx, cy + h), (cx - w, cy - depth + h + depth - h)],
              fill=(13, 148, 136, 255))
    # left and right faces
    left = [(cx - w, cy - depth + h), (cx, cy - depth + 2 * h),
            (cx, cy + depth), (cx - w, cy + depth - h)]
    right = [(cx, cy - depth + 2 * h), (cx + w, cy - depth + h),
             (cx + w, cy + depth - h), (cx, cy + depth)]
    d.polygon(left, fill=(20, 184, 166, 255))
    d.polygon(right, fill=(15, 118, 110, 255))
    # tape line over the top
    d.line([top[0], top[2]], fill=(255, 255, 255, 255), width=line)

    # Orange badge with a white plus (new copy) at the overlap corner
    bx, by = pt(0.66, 0.34)
    br = size * 0.095 * scale
    d.ellipse([bx - br, by - br, bx + br, by + br], fill=ORANGE + (255,))
    plus = br * 0.52
    pw = max(2, int(size * 0.026 * scale))
    d.line([(bx - plus, by), (bx + plus, by)], fill=(255, 255, 255, 255), width=pw)
    d.line([(bx, by - plus), (bx, by + plus)], fill=(255, 255, 255, 255), width=pw)

    img.alpha_composite(overlay)
    return img


def main():
    densities = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}
    master = gradient(1024).convert("RGBA")
    draw_glyph(master, scale=0.92)
    for name, size in densities.items():
        folder = os.path.join(RES, "mipmap-" + name)
        os.makedirs(folder, exist_ok=True)
        icon = master.resize((size, size), Image.LANCZOS)
        icon.convert("RGB").save(os.path.join(folder, "ic_launcher.png"))
        mask = Image.new("L", (size * 4, size * 4), 0)
        ImageDraw.Draw(mask).ellipse([0, 0, size * 4, size * 4], fill=255)
        mask = mask.resize((size, size), Image.LANCZOS)
        round_icon = Image.new("RGBA", (size, size), (0, 0, 0, 0))
        round_icon.paste(icon, (0, 0), mask)
        round_icon.save(os.path.join(folder, "ic_launcher_round.png"))

    # Adaptive-icon foreground: glyph only, inside the safe zone
    fg = Image.new("RGBA", (864, 864), (0, 0, 0, 0))
    draw_glyph(fg, scale=0.66)
    fg = fg.resize((432, 432), Image.LANCZOS)
    os.makedirs(os.path.join(RES, "drawable"), exist_ok=True)
    fg.save(os.path.join(RES, "drawable", "ic_launcher_foreground.png"))

    adaptive = """<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@drawable/ic_launcher_background" />
    <foreground android:drawable="@drawable/ic_launcher_foreground" />
</adaptive-icon>
"""
    folder = os.path.join(RES, "mipmap-anydpi-v26")
    os.makedirs(folder, exist_ok=True)
    for name in ("ic_launcher.xml", "ic_launcher_round.xml"):
        with open(os.path.join(folder, name), "w") as f:
            f.write(adaptive)
    # Preview for checking the design
    master.resize((384, 384), Image.LANCZOS).convert("RGB").save(
        os.path.join(BASE, "icon-preview.png"))
    print("icons done")


if __name__ == "__main__":
    main()
