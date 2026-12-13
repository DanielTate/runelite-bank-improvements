# Bank Improvements

A RuneLite plugin with quality of life improvements for the bank. Started 2026-12-14.

Run it: `~/Sync/Runelite/run-dev.sh bank-improvements-plugin` (start RuneLite from the Jagex
Launcher first).

## Ideas (in the order Dan gave them)

1. **Wider bank window.** More item columns so less scrolling. *Built, showing in game.*
   - Tab separator lines stretch across the full new width so the sections look joined up.

## How the wide bank works

- Config "Extra columns" (default 4, so 12 columns). Capped so the bank never grows wider than
  the game view.
- Widens the bank's fixed-width widgets (frame, title, tab bar, item area). Everything else
  stretches or is anchored, per the cache layout of interface 12.
- After the bank's build script (277) runs, the items are re-flowed into the new column count.
  Tab separators (when "view all" shows them) start a new row, like vanilla.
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
