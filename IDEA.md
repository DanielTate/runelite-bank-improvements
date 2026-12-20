# Bank Improvements

A RuneLite plugin with quality of life improvements for the bank. Started 2026-12-14.

Run it: `~/Sync/Runelite/run-dev.sh bank-improvements-plugin` (start RuneLite from the Jagex
Launcher first).

## Ideas (in the order Dan gave them)

1. **Wider bank window.** More item columns so less scrolling. *Built, showing in game.*
   - Tab separator lines stretch across the full new width so the sections look joined up.

2. **Fuzzy search.** Typing "gom" finds Ghommal's hilt. Better matches come first. *Built.*
   - Each search word may be 1 typo off the start of a name word (2 typos for 8+ letters);
     missing, extra, wrong or swapped letters all count. Names run together too
     ("dragonbones"). Under 3 letters stays exact. Apostrophes ignored.
   - Order: name starts with search, then search anywhere in name, then whole-word starts
     with fewest typos first; bank order breaks ties.
   - While searching, tab headers, separator lines and empty-slot fillers are hidden: results
     are one best-first list, so per-tab headers would sit in the wrong place.
   - Hooks RuneLite's `bankSearchFilter` callback (same as core Bank plugin). Searches with
     a `:` (e.g. `tag:`) are left alone. Config toggle "Fuzzy search", on by default.

   - Small gap (6px) above search results so the first row isn't against the tab line.
3. **Blank spaces** to organise items. Cosmetic only: not items, don't use bank slots. *Built.*
   - **Model: fixed grid cells** (Dan's pick, 2026-12-14, after item-tied blanks let a 3x5
     block come apart). Each tab has blank cells (row, column) and blank columns; items fill
     the free cells in reading order. Adding/removing/moving items never moves a blank.
     Grid logic is in `GridFlow` (pure, unit tested).
   - Right-click an item -> "Add blank" -> Before (the item's cell) / After (next free cell)
     / Row above (the item's row) / Column (every row of the tab) / Block WxH (top-left at
     the item; settings "Blank block width/height", default 3x5). Bottom of the menu, never
     the left-click.
   - Remove is right-click only: "Remove blank" / "Remove blank row" / "Remove blank column"
     (every blank cell in that column, plus the column rule); a column blank -> "Remove blank
     column". All deprioritised, never the left-click.
   - Drop an item on a blank: the item takes the blank's cell and a blank appears in the
     item's old cell, so nothing else ever moves (Dan, 2026-12-14). Closing the gap instead
     slid every later item back one cell. This replaced the "Toggle swap" blanks; old saved
     swap bits (code | 1<<20) are ignored.
   - Drag a blank onto an item: the blank takes that item's cell.
   - Drop an item on a blank: the item really moves there and the blank goes (Dan's pick over
     screen-only). The freed cell is the k-th item cell of the tab, and the drop is aimed (via
     `client.setDraggedOnWidget` on `WidgetDrag`'s release frame, as core Bank Tags does) at
     the real item that leaves the dragged item at index k in insert mode
     (`GridFlow.dropTarget`). Insert mode moves the dragged item INTO the target's slot:
     from a lower slot it lands just after the target, from a higher slot just before.
     Confirmed by the recorder (2026-12-14): boots slot 132 aimed at 135 ended in 135. (An
     earlier guess from a screenshot said "always before" and was wrong; trust recordings.) Needs Insert mode (varbit BANK_INSERTMODE); Swap mode cancels
     with a chat hint.
   - Must stay right however tabs are added, removed or reordered (Dan). OSRS renumbers tabs,
     so a tab's layout is keyed by one of its items (`itemId << 1 | untabbedFlag`): it applies
     to whichever tab holds that item, sleeps while the item is out of the bank (a placeholder
     keeps it), and doesn't follow the items into "untabbed" if their tab is deleted.
     Config key `bankimprovements.blankLayouts`, entries `key:code`, code = (row+1)*64+col
     for a cell, col for a column.
   - An item's tab comes from its slot (item widget index = bank slot): tab 1's items first,
     then tab 2's... (counts in varbits BANK_TAB_1..9), untabbed last. Never from the order
     sections are drawn in (that was off by one).
   - No blanks in search results or in "view all" without separators (tabs run together).
   - Look: faint outline in the bank's line colour (0x3e3a30). While dragging an item, the
     blank under the cursor gets a soft light fill (white, opacity 200) as a drop-zone cue.
   - Debugging: every blank action, item drag and drop is logged at debug level (RuneLite
     started with --debug) with a `[BANKDBG]` prefix (grid before, wanted index, aimed slot,
     then RESULT OK/WRONG + grid after). The `::clearblanks` dev command was removed for 1.0.
4. **Filter window.** *First version built (equipment slots).* A filter button at the top of the bank, next to the
   spanner (settings) icon. It opens a new draggable window in the same style as game
   windows like the bank. Inside are toggle icons, like the equipment-slot icons in the
   player's equipment tab: head, cape, neck, ammo, weapon, body, shield, legs, hands, feet,
   ring. Turning icons on shows only bank items that fit those slots. More filters will be
   added later; it's meant as an interactive multi-filter.
   - Built as an overlay drawn with game sprites (steel border 310-315, background 297,
     slot tiles 170/179, worn icons 156-166, close 535/536), dragged by the title bar or any empty part; it
     takes every click inside it and empties the game menu while hovered.
   - The button is a widget right of the bank's MENU_BUTTON (left of it is the slot counter), with our own funnel sprite
     (sprite override -27001). Dimmed while the window is closed.
   - Several icons on = items fitting any of them. Filtering works like search: one list,
     no tab lines, no blank editing. Closing the window turns the filters off; closing the
     bank keeps them for next time. Slot from ItemManager.getItemStats(...).getEquipment().

5. **Best-in-slot filters** (Dan, 2026-12-14): find the best item for a stat, such as
   prayer, strength, ranged strength or ranged accuracy. *Built (first version), in the
   filter window: stat buttons, options and Clear all; logic in BankFilter (unit tested),
   values drawn by StatOverlay.*
   - Stat sort: pick one stat, and the bank shows only items with that stat above 0, best
     first, with the value drawn on each item. Data is in RuneLite's ItemEquipmentStats:
     stab/slash/crush/magic/ranged attack and defence, melee strength, ranged strength,
     magic damage, prayer and attack speed.
   - Combining: slot icons OR together, and different groups AND together. For example,
     Feet + Ranged strength gives the best ranged boots.
   - "Best per slot" toggle: only the top item in each slot for the chosen stat, which is
     effectively a BiS loadout from what's in the bank.
   - 2-handed weapons (Dan): best per slot keeps a 2h weapon only if it beats the best 1h
     weapon + best shield added together, so it never pairs a 2h with a shield. The hands
     button (Any weapon / 1h + shield / 2-handed) forces a setup; it only affects weapons
     and shields, never other slots.
   - Several stats at once (Dan picked weighted totals): each stat click cycles x1, x2, x3,
     off; items rank by the weighted total (speed and weight count against). The green
     number is the stat's value with one stat picked, else the total. So a fury can beat an
     amulet of strength once defences count too.
   - F2P only (Dan): hides members items (ItemComposition.isMembers).
   - Best per slot fills every slot (Dan: no legs suggested for crush + str): gear without
     the picked stats still competes if its total isn't negative; equal totals fall back to
     all bonuses added together, so the best defensive piece wins.
   - GE / alch (Dan, 2026-12-19). *Built.*
     - "GE highlight" option: tints every bank item green (can be sold on the GE) or red
       (can't). Not a filter, so nothing moves; it also works inside Bank Tags layouts.
       Off when the window closes, like the filters.
     - "Alch > GE" option: only items whose high alch value is more than their GE price,
       biggest margin first, margin drawn on each item ("+1.3k", rounded down). The
       nature rune isn't counted. Untradeable items have no GE price, so they never show.
     - Tradeable vs untradeable was already the "Any trade" cycle button. In the game data
       "tradeable" is the same flag as "can be sold on the GE" (ItemComposition.isTradeable).
   - Other filters that RuneLite data supports: weight (negative-weight gear), tradeable /
     untradeable, GE or HA value above an amount, two-handed / one-handed, attack speed,
     hide placeholders, stackable.
   - Not available without outside data: wear requirements and item categories (food,
     potions, teleports), apart from guessing from item names.

6. **Monster / raid best in slot** (Dan, 2026-12-14). *Setups tab built with CoX, ToB and
   ToA, each melee/ranged/magic (setups.json, from the wiki's strategy pages); monster
   search not built. Next after raids: popular bosses (Vorkath, Zulrah, GWD), then monster
   search.* In ToB void is the standard ranged/magic gear (the wiki lists elite void top
   above Masori), so ToB ranged uses void whenever it's complete.
   - Equal ranks (Dan: ToA suggested dragon boots over aranea boots): the wiki's "/" ties
     are kept as one entry ("Dragon boots / Aranea boots"); when several are owned, the
     setup's stat goal picks between them. Matching is by item name, ignoring case and bracketed variants; placeholders don't
   count; a 2-handed pick means no shield; listed spec weapons you own are shown after the
   gear. Gear worn or in the inventory counts too (noted "on you" in the window).
   - Void (Dan uses elite void as his switch across styles): each setup has a Void set (style
     helm + top + robe + gloves, elite first). Used when complete, unless better body armour
     for that style is owned (melee: Torva/Oathplate; ranged: Masori; magic:
     Ancestral/Virtus). Thresholds are a judgement call, easy to change in setups.json.
   - Instead of "nothing from the list" (Dan): each setup has a stat goal ("aim": melee str
     x3 + attacks; ranged rstr x3 + ranged attack; magic dmg x3 + magic attack). A slot with
     nothing listed owned gets the best owned item for that goal, noted as a suggestion.
   - Switches (Dan): an N-way switch = swapping N pieces of gear to another style (just the
     weapon, weapon + shield, ... up to everything). Pick the main setup, then "Switch to"
     one or more other setups of the same raid, and N (1-8, cycle button, default 3). Items
     are taken in a fixed order: weapon, ammo (ranged), shield, body, legs, helm, cape, neck,
     hands, feet, ring; a set worn in both whose pieces differ (void helm) comes right after
     the weapon. Same item in both setups = not a switch. A slot the main setup leaves
     empty (ranged ammo under melee) isn't a switch either: that item is kept worn and shown
     with the main setup (Dan) - except a shield under a 2-handed main weapon.
   - All switches swap the same slots (Dan: keep the inventory the same while fighting).
     The item taken off lands where the one put on was, so shared slots give each switch
     item a fixed inventory spot. Slots: the first N in swap order that any switch needs; a
     switch with the same item as the main setup there skips it. Every bank row is in
     equipment order (head, cape, neck, ammo, weapon, body, shield, legs, hands, feet, ring),
     spec weapons last.
   - Setup grid (Dan): every slot has a fixed column (head, cape, neck, weapon, body,
     shield, legs, hands, feet, ring) so switch rows line up under the main row; ammo and
     spec weapons get rows of their own so they never push gear along. The spec row holds
     the owned spec weapons of the main setup and every switch (Dan: BGS for a melee switch
     under ranged). Packed left to
     right if the bank has fewer than 10 columns.
   - Ghosts (Dan): a slot with nothing (main row) or nothing better than the shared item
     (switch rows, e.g. the ranged neck when the fury is shared) shows a faded copy of the
     list's best item; hovering lists every item for that slot best first, owned ones in
     green. Item ids are found by name from the game's own item data, scanned a few
     thousand per client tick the first time (no outside lookups). The bank shows the main setup, then
     each switch on its own row. (A first version ranked by stat gain; Dan found it
     confusing, so the order is now the usual one.) A tab in the
   filter window: search a monster, or pick a raid/boss, and see the best gear you own for
   it. No wiki lookups inside the plugin (Dan): the wiki is only for research, and its data
   is bundled with the plugin as files.
   - Setups (raids/bosses): a bundled file per setup with ordered item lists per slot (best
     first), like the wiki's strategy-page gear tables. The plugin shows the
     highest-ranked item you own in each slot. Exact, and easy to check.
   - Monster search: a bundled monster list (defence per style, attributes such as dragon,
     demon, undead, kalphite). Option A: rule-based (attack with the style it's weakest to,
     weigh strength plus that attack, plus special items: salve vs undead, slayer helm on
     task, dragon hunter vs dragons, arclight/emberlight vs demons, keris vs kalphites).
     Option B: a real DPS calculation (the formulas are public) using the player's levels,
     which is closer to the wiki's DPS calculator but much more work.
   - The bundled data needs a script in the repo to regenerate it from the wiki, plus
     credit (the wiki's content is CC BY-NC-SA 3.0).

7. **Setups tab that scales** (Dan, 2026-12-14: one button per raid style won't fit once
   bosses and monsters are added). *Built: category tabs, activity list (wheel scroll,
   recent first), fixed style rows, search box and pinning (2026-12-19).*
   - Split "what" from "style": pick the activity from a list, then the style from a fixed
     row (Main: Melee / Ranged / Magic; Switch to: Melee / Ranged / Magic; N-way). The style
     rows never grow, however many activities there are.
   - Category sub-tabs: Raids / Bosses. A Monsters tab comes back once monster search exists
     (hidden for 1.0 rather than showing "coming soon").
   - Activity list: a scrollable list (mouse wheel, game-style scrollbar), ~8 rows visible.
     Pinned/recent activities at the top (right-click Pin; last 3 used).
   - Search box over the list, typing filters with the fuzzy matcher ("vork" finds
     Vorkath). Keys are captured only while the box is focused, so chat isn't affected.
     Built: searches every category (the row shows its category), best first; initials
     match too ("cox", "tob", "toa"). Click the box to type; Enter picks the top match,
     Escape clears then lets go, clicking anywhere else lets go.
   - Pinning built: right-click an activity -> Select / Pin (or Unpin) / Cancel. Pinned
     rows come first in their category, then recent, then A-Z. Pins are saved
     (config key `pinnedActivities`, names joined by `|`); recents are not.
   - Alternative: a single dropdown. Compact, but slow to browse with 50+ bosses, so better
     as a later "compact mode" than the main control.

8. **Next batch** (Dan picked from Claude's suggestions, 2026-12-19). *Built, not tried in game yet.*
   - **Boss setups**: Vorkath (ranged, melee), Zulrah (3 styles), Graardor, Kree'arra and
     K'ril (3 styles each), Zilyana (ranged, magic: her page has no melee table) in the
     Setups tab's Bosses category. Made from the wiki's strategy pages by
     `tools/boss_setups.py` into `setups.json`.
   - **Bank value view**: Filters > "By value" sorts by stack value (GE price x quantity),
     value drawn on items.
   - **Alch profit after the nature rune**: the Alch button cycles off > "Alch > GE" >
     "Alch - nature" (takes off a nature rune's GE price) > off.
   - **Dead weight**: Filters > "Elsewhere" shows only items another place can hold, grouped
     by place, with a short place name on each (Tools, Vault, Chest, Armour, Capes, Robes,
     Toys, Pets, Sepul.). Lists from the wiki: tool leprechaun, seed vault, POH treasure
     chest, armour case, cape rack, magic wardrobe, toy box, menagerie pets, Sepulchre
     stranger; made by `tools/storage_items.py` into `storage.json`. Left out: STASH units
     (they hold everyday gear), fossil storage and fancy dress box (no usable item list),
     and "nothing uses it any more" (the game data can't tell). Some POH spots only take a
     whole set; the tooltip says so.
   - **Save as tag tab**: a "Save as tag" button on both tabs asks for a name in the chatbox
     (default the setup's name, or "filtered"), tags the items shown and adds the tab, using
     Bank Tags' own TagManager and TabManager. A name already in use is refused, never merged.
   - **Duplicate finder**: Filters > "Duplicates": items with another version in the bank
     (RuneLite's item variation groups: charges, ornament kits), side by side.
   - **Missing items**: a setup's notes now end with "Cheapest upgrades on the GE": per slot,
     the cheapest priced item listed above what you own.
   - Found on the way: filter results started at the column of their leftmost item, not the
     bank's first column. Fixed (they now always start at the left).

9. **Move many at once** (Dan, 2026-12-20). *Blanks built, not tried in game yet. Item groups not built.*
   - Select blanks: left-click a blank selects or deselects it (filled orange). Right-click has
     "Select chunk" (every blank joined to it side by side or above and below), "Select row",
     "Deselect all" and "Remove selected". Shift-click selects every blank in the rectangle
     from the last blank clicked (custom select). One tab at a time; it's cleared when the bank closes or a blank is
     removed.
   - Drag a selected blank and the whole selection moves, keeping its shape. Drag any other
     blank and only that one moves. A blank column's blank drags the whole column.
   - While dragging, the cells it would land in are filled: light when it fits, red when it
     doesn't (off the grid, onto a blank column, or past the tab's last row in "view all").
     The drop goes to the cell under the mouse, so it can land past the last item too.
   - Item groups (select items, drag them away, leave blanks behind): not built. The game
     moves one item per drag, so moving a group with one drag would send several game actions
     for one input. That breaks Jagex's rules for third-party clients (one action per input),
     not just the plugin hub's. A version that stays within them: select the items, then the
     plugin highlights each item and where it goes, and you drag them one by one.

   - Add blank in any direction (Dan, 2026-12-20): right-click an item > Add blank > Before,
     After, Row above, Row below, Column before, Column after, Block. Listed side by side, as
     the game's menus only go one level deep.

10. **Wide mode tidy-ups** (Dan, 2026-12-20). *Built, not tried in game yet.*
    - Quest Helper's bank button sits on the bank's title in wide mode. Quest Helper places it
      at a fixed x = 408, y = 5 in `Bankmain.UNIVERSE` (25 by 25, a background graphic named
      "quest-helper" plus a quest icon 3 px in). In wide mode both move right by the extra
      width, so they keep their place next to the close button. Checked every frame, since
      Quest Helper can place them again after the bank is built.
    - The bottom bar's four groups (split by the lines `BOTTOM_LINE4`, `BOTTOM_LINE6` and
      `DEPOSIT_LINE`) are spread with equal space between them: the first stays put, the last
      ends as far from the right edge as the first is from the left, and each line sits in the
      middle of its gap. The bank's own positions are put back when wide mode is off.

## How the wide bank works

- Config "Wide bank" toggle, off by default (Dan, 2026-12-19): the bank stays vanilla width
  until it's turned on with the switch in the plugin's own sidebar panel (grid icon;
  `BankImprovementsPanel`, styled with `PanelStyle` as in the other plugins). The same
  setting is in the config panel and the two stay in step.
- Config "Extra columns" (default 4, so 12 columns), used while "Wide bank" is on. Capped so the bank never grows wider than
  the game view.
- Widens the bank's fixed-width widgets (frame, title, tab bar, item area). Everything else
  stretches or is anchored, per the cache layout of interface 12.
- After the bank's build script (277) runs, the items are re-flowed into the new column count.
  Tab separators (when "view all" shows them) start a new row, like vanilla.
- In "view all", each tab section ends with a filler rectangle over its empty slots
  (`x + width` = row end, vanilla 423). It is moved to follow the new last item and stretched
  to the new row end. Separator lines (sprite 897, vanilla 374 wide) are set to
  `columns * 48 - 10`: the bank reuses them without resetting width, so never add to it.
- The bank does NOT always reset widget positions on rebuild. Reading positions straight
  off the widgets made blanks/columns compound every rebuild (huge shift). So each laid-out
  widget's bank position is remembered with ours; if a widget is still where we put it, its
  remembered bank position is used.
- On the size-check script (840, game view resize) only the widths are re-applied.
- The bank's modal area (164.16) is only ~512px wide even in resizable, so it is widened too,
  and the bank's root (12.0) is pinned to its size (revalidated alone, a root sizes itself to
  the whole game window and the bank vanishes off screen). Both are put back on bank close.
- Turning the plugin off puts the bank back to 8 columns.

## To check / open questions

- Bank Tags / Bank Tag Layouts (fixed 2026-12-19, `TagView`; tested against a simulated
  bank in `BankTagsScenarioTest`, not yet in game). Before: our re-flow ran after every
  build and closed the gaps of a core Bank Tags layout; the hub plugin's layouts sat in 8
  columns with our blanks over them. Now, read from `BankTagsService` (@PluginDependency on
  BankTagsPlugin, which only provides the service; Bank Tags can stay off):
  - Core layout open, the list of tag tabs, or any tag tab while the hub "Bank Tag Layouts"
    plugin is on: hands off. Nothing moved, hidden or added; filters and stat sorting
    pause (window title says "(paused)"); the bank keeps its width.
  - A tag tab with no layout (hub plugin off, or an Inventory Setups tag): items flow into
    the wide bank, but no blanks and no "Add blank".
  - Fuzzy search leaves the bank's search callback alone while a tag is open.
  - Bank Tags keeps its tag icons in spare children at the end of the item area and can
    reuse one of our blank widgets for an icon. Our widgets are hidden before each build;
    any that are showing after it have been taken, so they're handed over (made a plain
    graphic) and forgotten.
  - Found while testing: remembered positions (layoutMemory) could be mistaken in a new
    view where the bank draws an item exactly where we last put it; they're now dropped
    whenever the view changes (title, tag, tab, tab sizes, items drawn).
- Equipment pane (worn items view) and the potion store inside the bank.
- Fixed mode: the view is too narrow to widen much, so it mostly stays vanilla.

## Decisions

(none yet)
