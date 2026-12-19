#!/usr/bin/env python3
"""Build storage.json: items that can be kept somewhere other than the bank.

The plugin never talks to the wiki. This script reads the OSRS wiki pages once
and writes the item names into the plugin's resources, so the data ships with
the plugin. Wiki content is CC BY-NC-SA 3.0; the credit goes into the file.

    python3 tools/storage_items.py              # fetch from the wiki
    python3 tools/storage_items.py --cache DIR  # use saved raw pages (store_<Page>.txt)
"""
import argparse
import json
import os
import re
import urllib.parse
import urllib.request

OUT = os.path.join(os.path.dirname(__file__), "..", "src", "main", "resources",
                   "nz", "tate", "bankimprovements", "storage.json")

# place, short label drawn on items, wiki page, (section start, section end), plink templates or [[links]]
PLACES = [
    ("Leprechaun", "Tools", "Tool Leprechaun", ("All Tool Leprechauns can carry", "Noted versions"), "links"),
    ("Seed vault", "Vault", "Seed vault", ("==Seeds that can be stored==", "\n==Changes=="), "plinks"),
    ("POH treasure chest", "Chest", "Treasure chest space", ("==Storable rewards==", "\n==Changes=="), "plinks"),
    ("POH armour case", "Armour", "Armour case space", ("==Armour sets==", "\n==Changes=="), "plinks"),
    ("POH cape rack", "Capes", "Cape rack space", ("==Capes==", "\n==Changes=="), "plinks"),
    ("POH magic wardrobe", "Robes", "Magic wardrobe space", ("==Magical armour==", "\n==Changes=="), "plinks"),
    ("POH toy box", "Toys", "Toy box space", ("==Toys==", "\n==Changes=="), "plinks"),
    ("POH menagerie", "Pets", "Pet", ("==List of pets==", "===Other (Generic)==="), "plinks"),
    ("Sepulchre stranger", "Sepul.", "Mysterious Stranger (Hallowed Sepulchre)",
     ("==Hallowed Sepulchre Equipment Storage==", "<gallery>"), "links"),
]

# The treasure chest page lists items it cannot hold too.
SKIP_SECTIONS = ["===Not storeable==="]

PLINK = re.compile(r"\{\{\s*plink[a-z]*\s*\|\s*([^|}]+)", re.I)
LINK = re.compile(r"\[\[([^|\]#]+)(?:#[^|\]]*)?(?:\|[^\]]*)?\]\]")


def fetch(page, cache):
    name = "store_" + re.sub(r"[^A-Za-z0-9]", "_", page.replace(" ", "_")) + ".txt"
    if cache:
        with open(os.path.join(cache, name), encoding="utf-8") as f:
            return f.read()
    url = "https://oldschool.runescape.wiki/w/" + urllib.parse.quote(page.replace(" ", "_")) + "?action=raw"
    req = urllib.request.Request(url, headers={"User-Agent": "bank-improvements-data-script"})
    with urllib.request.urlopen(req) as r:
        return r.read().decode("utf-8")


def section(text, bounds):
    start, end = bounds
    i = text.find(start)
    if i < 0:
        raise SystemExit("section not found: " + start)
    i += len(start)
    j = text.find(end, i)
    return text[i:j if j >= 0 else len(text)]


def drop_skipped(text):
    for head in SKIP_SECTIONS:
        i = text.find(head)
        if i >= 0:
            j = text.find("\n==", i + len(head))
            text = text[:i] + (text[j:] if j >= 0 else "")
    return text


def names(text, how):
    found = PLINK.findall(text) if how == "plinks" else LINK.findall(text)
    out = []
    for n in found:
        n = n.strip()
        if not n or ":" in n:
            continue
        n = n[0].upper() + n[1:]
        if n not in out:
            out.append(n)
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--cache")
    args = ap.parse_args()

    places = []
    for label, short, page, bounds, how in PLACES:
        items = names(drop_skipped(section(fetch(page, args.cache), bounds)), how)
        places.append({"name": label, "short": short, "items": items})
        print(f"{label}: {len(items)}")

    data = {
        "source": "Old School RuneScape Wiki (oldschool.runescape.wiki), CC BY-NC-SA 3.0. "
                  "Pages: " + ", ".join(p for _, _, p, _, _ in PLACES) + ". Made by tools/storage_items.py.",
        "places": places,
    }
    with open(OUT, "w", encoding="utf-8") as f:
        json.dump(data, f, indent=1, ensure_ascii=False)
        f.write("\n")


if __name__ == "__main__":
    main()
