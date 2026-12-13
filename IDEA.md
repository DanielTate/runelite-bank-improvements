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
   - Right-click an item -> "Add blank" -> "Before" / "After" (submenu; the entry sits at the
     bottom of the menu, never the left-click). Right-click a blank -> "Remove blank".
   - "Add blank" -> "Row above": a full row of blanks above the item's row (blanks before
     the row's first item, row size = columns less the tab's blank columns). Right-click a
     blank -> "Remove blank row" takes a row's worth off that spot.
   - "Add blank" -> "Column": a per-tab rule (Dan's pick over one-off blanks). That column
     stays empty in every row of the tab, new rows included; items flow around it.
     Right-click a column blank -> "Remove blank column".
   - Must stay right however tabs are added, removed or reordered (Dan). OSRS renumbers tabs,
     so a column rule belongs to the item it was added on, not a tab number: it applies to
     whichever tab holds that item, and sleeps while the item is out of the bank (a
     placeholder keeps it). Config key `bankimprovements.blankColumnRules`, `itemId:column`.
   - An item's tab comes from its slot in the bank item container (InventoryID.BANK): tab 1's
     items first, then tab 2's... (counts in varbits BANK_TAB_1..9), untabbed last. Never
     from the order sections are drawn in (that was off by one).
   - No columns in search results or in "view all" without separators (tabs run together).
     A tab never gets every column blanked; columns past the current width are ignored.
   - "Add blank" -> "Block 3x5": a block of blanks (width x rows, settings "Blank block
     width/height", default 3x5) with its top-left at the item. Each block row is `width`
     blanks added into the flow; the spot for row j is `position + j * (rowWidth - width)` in
     the flow as it is before adding (each insert shifts later cells by `width`).
   - Drop an item on a blank -> the item really moves there (Dan's pick over screen-only).
     The drop is aimed at the neighbouring real item via `client.setDraggedOnWidget` on the
     release frame of `WidgetDrag` (same technique core Bank Tags uses). Needs the bank in
     Insert mode (varbit BANK_INSERTMODE); in Swap mode the drop is cancelled with a chat
     hint. Insert lands a forward-moving item after its target, so "before Y" aims at the
     item before Y. Never aims across a tab boundary. The blank is used up; blanks either
     side keep their places.
   - Blanks can be dragged: dropping one on an item moves it to just before that item.
   - Stored per item (canonical id) and side as a count, so blanks move with the item when
     it's rearranged. Config key `bankimprovements.blankSlots`, entries `slotKey:count` where
     slotKey = itemId << 1 | after.
   - Look: faint outline in the bank's line colour (0x3e3a30) so a blank reads as an empty
     slot and is visible while dragging.
   - Shown in tab views and "view all"; hidden during search.
   - Blanks are our own widgets in the item container (click mask: op 1 + DRAG), created
     once and reused; recreated if the bank replaces its children.

## How the wide bank works

- Config "Extra columns" (default 4, so 12 columns). Capped so the bank never grows wider than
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

- Clash with RuneLite's own Bank Tags layouts (they lay items out themselves).
- Equipment pane (worn items view) and the potion store inside the bank.
- Fixed mode: the view is too narrow to widen much, so it mostly stays vanilla.

## Decisions

(none yet)
