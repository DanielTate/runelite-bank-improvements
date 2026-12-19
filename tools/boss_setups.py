#!/usr/bin/env python3
"""
Regenerates the "Bosses" setups in setups.json from the Old School RuneScape Wiki's strategy
pages (their {{Recommended equipment}} tables). Raid setups in the file are left as they are.

    python3 tools/boss_setups.py            # fetch the pages and rewrite setups.json
    python3 tools/boss_setups.py --cache D  # read/write the raw pages in folder D

The wiki's content is CC BY-NC-SA 3.0; setups.json credits it. The plugin itself never
contacts the wiki: this script is only run by hand.

How a wiki table becomes a setup:
- head1, head2... are best first. Within one, "A / B" (or a line break) are ranked equal and
  stay one entry; "A > B" means A is better, so they become two entries in that order.
  "A + B" (worn at different times) keeps A.
- "2h" rows count as weapons; "special" rows become the spec weapons.
- Dropped: Slayer helmet (i) (only on task), void pieces (the void set rule covers them) and
  names that aren't one item (Barrows equipment, God capes, ...). A few group names are
  turned into the items they mean (Imbued god cape, God blessing).
"""
import argparse
import json
import os
import re
import sys
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
SETUPS = os.path.join(HERE, "..", "src", "main", "resources", "nz", "tate", "bankimprovements", "setups.json")

# (group, page, [(style shown in the plugin, which table: its |style= or its index)])
BOSSES = [
    ("Vorkath", "Vorkath/Strategies", [("Ranged", "Ranged (crossbow)"), ("Melee", "Melee")]),
    ("Zulrah", "Zulrah/Strategies", [("Magic", "Magic"), ("Ranged", "Ranged"), ("Melee", "Melee")]),
    ("General Graardor", "General_Graardor/Strategies",
     [("Melee", "Melee (Solo)"), ("Ranged", "Ranged (Solo)"), ("Magic", "Magic (Solo)")]),
    # Kree'arra's tables have no style names: magic, chinchompas, crossbow, bow, melee.
    ("Kree'arra", "Kree'arra/Strategies", [("Ranged", 2), ("Magic", 0), ("Melee", 4)]),
    # Zilyana's page only has ranged and magic tables.
    ("Commander Zilyana", "Commander_Zilyana/Strategies", [("Ranged", "Ranged"), ("Magic", "Magic")]),
    ("K'ril Tsutsaroth", "K'ril_Tsutsaroth/Strategies", [("Melee", "Melee"), ("Ranged", "Ranged"), ("Magic", "Magic")]),
]

# Bosses whose tables list void as an option get the same void rule as the raids.
VOID_BOSSES = {"Vorkath", "Zulrah"}

SLOTS = ["head", "cape", "neck", "ammo", "weapon", "body", "shield", "legs", "hands", "feet", "ring"]
DROP = {
    "slayer helmet (i)", "barrows equipment", "god capes", "cape of accomplishment",
    "cape of accomplishment (t)", "ava's device", "barrows helm", "barrows platebody", "barrows platelegs",
}
ALIASES = {
    "imbued god cape": ["Imbued zamorak cape", "Imbued saradomin cape", "Imbued guthix cape"],
    "god blessing": ["Unholy blessing", "Holy blessing", "Peaceful blessing", "Honourable blessing", "War blessing", "Ancient blessing"],
}


def fetch(page, cache):
    path = os.path.join(cache, page.replace("/", "_") + ".txt") if cache else None
    if path and os.path.exists(path):
        with open(path, encoding="utf-8") as f:
            return f.read()
    url = "https://oldschool.runescape.wiki/w/" + urllib.request.quote(page) + "?action=raw"
    req = urllib.request.Request(url, headers={"User-Agent": "bank-plugin-setup-script/1.0"})
    text = urllib.request.urlopen(req).read().decode("utf-8")
    if path:
        os.makedirs(cache, exist_ok=True)
        with open(path, "w", encoding="utf-8") as f:
            f.write(text)
    return text


def templates(text, name):
    """Every {{name ...}} block in the page, braces matched."""
    blocks = []
    for m in re.finditer(r"\{\{\s*" + re.escape(name), text):
        depth, i = 0, m.start()
        while i < len(text):
            if text.startswith("{{", i):
                depth += 1
                i += 2
            elif text.startswith("}}", i):
                depth -= 1
                i += 2
                if depth == 0:
                    break
            else:
                i += 1
        blocks.append(text[m.start():i])
    return blocks


def strip_template(value, name):
    for block in templates(value, name):
        value = value.replace(block, "")
    return value


def params(block):
    """The table's rows: key -> raw value, in order."""
    out = {}
    for line in block.splitlines():
        m = re.match(r"\s*\|\s*([a-z0-9]+)\s*=\s*(.*)$", line, re.I)
        if m:
            out[m.group(1).strip().lower()] = m.group(2).strip()
    return out


def names(text):
    found = []
    for m in re.finditer(r"\{\{\s*plinkp?\s*\|([^|}]+)[^}]*\}\}|\[\[([^\]|#]+)(?:[^\]]*)\]\]", text, re.I):
        found.append((m.group(1) or m.group(2)).strip())
    return found


def entries(value):
    """One wiki row as plugin list entries (best first)."""
    for t in ("efn", "Efn", "sic"):
        value = strip_template(value, t)
    value = re.sub(r"<ref.*?(/>|</ref>)", "", value, flags=re.S)
    # A line break between items means they're alternatives, like " / ".
    value = re.sub(r"<br\s*/?>", " / ", value, flags=re.I)
    out = []
    for tier in re.split(r"&gt;|>", value):
        tier = tier.split(" + ")[0]
        items = []
        for n in names(tier):
            key = n.lower()
            if key in DROP or key.startswith("void ") or key in ("elite void top", "elite void robe"):
                continue
            for item in ALIASES.get(key, [n]):
                if item not in items:
                    items.append(item)
        if items:
            out.append(" / ".join(items))
    return out


def setup_from(block, group, style, raid_by_style):
    p = params(block)
    slots = {s: [] for s in SLOTS}
    specs = []
    for key in sorted(p, key=lambda k: (re.sub(r"\d+$", "", k), int(re.search(r"(\d+)$", k).group(1)) if re.search(r"\d+$", k) else 0)):
        m = re.match(r"([a-z]+|2h)(\d+)$", key)
        if not m:
            continue
        slot = "weapon" if m.group(1) == "2h" else m.group(1)
        target = specs if slot == "special" else slots.get(slot)
        if target is None:
            continue
        for e in entries(p[key]):
            if e not in target:
                target.append(e)
    raid = raid_by_style[style]
    setup = {
        "group": group,
        "name": style,
        "category": "Bosses",
        "slots": {s: v for s, v in slots.items() if v},
        "specs": specs,
        "aim": raid["aim"],
    }
    if group in VOID_BOSSES and raid.get("sets"):
        setup["sets"] = raid["sets"]
    return setup


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--cache", help="folder to keep the raw wiki pages in")
    args = ap.parse_args()
    with open(SETUPS, encoding="utf-8") as f:
        data = json.load(f)
    raids = [s for s in data["setups"] if s.get("category", "Raids") != "Bosses"]
    raid_by_style = {s["name"]: s for s in raids if s["group"] == "Chambers of Xeric"}
    bosses = []
    for group, page, picks in BOSSES:
        blocks = templates(fetch(page, args.cache), "Recommended equipment")
        for style, which in picks:
            if isinstance(which, int):
                block = blocks[which]
            else:
                matching = [b for b in blocks if params(b).get("style", "").strip() == which]
                if not matching:
                    sys.exit(f"{page}: no table with style {which!r}; found "
                             + ", ".join(repr(params(b).get('style')) for b in blocks))
                block = matching[0]
            bosses.append(setup_from(block, group, style, raid_by_style))
    data["setups"] = raids + bosses
    data["source"] = re.sub(r"(Tombs of Amascut/Strategies)( and boss strategy pages[^,]*)?",
                            r"\1 and boss strategy pages (Vorkath, Zulrah, God Wars Dungeon generals)", data["source"])
    with open(SETUPS, "w", encoding="utf-8") as f:
        json.dump(data, f, indent=2, ensure_ascii=False)
        f.write("\n")
    print(f"{len(raids)} raid setups kept, {len(bosses)} boss setups written")


if __name__ == "__main__":
    main()
