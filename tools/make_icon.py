#!/usr/bin/env python3
"""Draws icon.png (48x48, the plugin hub icon): a bank grid with a few items. Needs Pillow."""
from PIL import Image, ImageDraw
S = 4  # draw big, shrink for smooth edges
img = Image.new("RGBA", (48 * S, 48 * S), (0, 0, 0, 0))
d = ImageDraw.Draw(img)
def r(x0, y0, x1, y1, **kw):
    d.rounded_rectangle([x0 * S, y0 * S, x1 * S, y1 * S], **kw)
# bank panel
r(3, 5, 44, 43, radius=4 * S, fill=(94, 79, 55), outline=(40, 32, 22), width=2 * S)
slots = [(8, 10), (20, 10), (32, 10), (8, 22), (20, 22), (32, 22), (8, 34 - 2), (20, 32), (32, 32)]
contents = ["coins", "rune", "green", "red", "coins", "blank", "blue", "green", "coins"]
for (x, y), c in zip(slots, contents):
    r(x - 1, y - 1, x + 9, y + 8, radius=2 * S, fill=(62, 52, 36))
    if c == "coins":
        for dx, dy in ((1, 4), (4, 3), (2, 1)):
            d.ellipse([(x + dx) * S, (y + dy) * S, (x + dx + 5) * S, (y + dy + 4) * S], fill=(232, 190, 40), outline=(120, 90, 10), width=S)
    elif c == "rune":
        d.ellipse([(x + 1) * S, y * S, (x + 7) * S, (y + 6) * S], fill=(150, 150, 160), outline=(60, 60, 70), width=S)
    elif c == "blank":
        d.rectangle([(x + 1) * S, y * S, (x + 7) * S, (y + 6) * S], outline=(150, 130, 100), width=S)
    else:
        col = {"green": (70, 160, 70), "red": (190, 60, 50), "blue": (60, 110, 200)}[c]
        d.polygon([((x + 4) * S, y * S), ((x + 8) * S, (y + 3) * S), ((x + 4) * S, (y + 7) * S), (x * S, (y + 3) * S)], fill=col, outline=(30, 30, 30))
img = img.resize((48, 48), Image.LANCZOS)
import os
img.save(os.path.join(os.path.dirname(__file__), "..", "icon.png"))
