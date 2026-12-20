# Bank Improvements

A RuneLite plugin by **DanielTate** with quality of life improvements for the bank: a wider
bank, better search, blank spaces to organise tabs, a filter window, and the best gear you
own for raids and bosses.

## Features

### Wider bank

- Turn on **Wide bank** with the switch in the plugin's sidebar panel (grid icon) for more item
  columns and less scrolling. It's off by default, so the bank looks like the normal one until
  you want it.
- **Extra columns** sets how many columns are added (default 4). The bank never grows wider
  than the game view.
- In a wide bank the buttons along the bottom are spread evenly across it, and Quest Helper's
  bank button moves right to stay clear of the title.

### Fuzzy search

- Typing "gom" finds Ghommal's hilt. Small typos are forgiven, and the best matches come first.
- Searches with a `:` in them (such as `tag:`) are left to the game and Bank Tags.
- Can be turned off with **Fuzzy search** in the settings.

### Blank spaces

- Right-click an item and choose **Add blank**: before or after it, a row above or below, a
  column before or after, or a whole block. The block size is set in the settings.
- Blanks stay where you put them when items are added, removed or moved, and when tabs are
  reordered.
- Drop an item on a blank to move it there. This needs the bank's Insert mode.
- Click a blank to select it (it turns orange), or shift-click to select every blank in the
  rectangle from the last one you clicked. Right-click a blank for **Select chunk** (all the
  blanks joined to it), **Select row**, **Deselect all** and **Remove selected**.
- Drag a blank to move it. Drag a selected blank and the whole selection moves with it, and
  drag a blank column to move the column. While you drag, the cells it would land in light
  up, or turn red if it won't fit.
- Blanks are only drawn on screen. They aren't items and don't use bank space.

### Filter window

Click the filter button at the top of the bank to open the filter window.

- **Slots**: show only gear for the slots you pick.
- **Stats**: pick one or more stats to rank items by. Click a stat again to weight it more.
  The value is drawn on each item.
- **Best per slot**: keep only the best item in each slot, so you see a full loadout from your
  own bank.
- **Weapon type**: any weapon, 1-handed weapon + shield, or 2-handed only.
- **Trade**: tradeable or untradeable items only.
- **Price**: items worth at least 100k, 1m or 10m each.
- **Stackable**, **No placeholders** and **F2P only**.
- **Alch > GE**: items whose high alch is worth more than their GE price, biggest margin first.
  Click again to take a nature rune's price off, which shows the real profit.
- **GE highlight**: tints every item green if it can be sold on the GE, red if it can't.
- **By value**: your most valuable stacks first, with each stack's value drawn on it.
- **Duplicates**: items with another version in your bank (charged and uncharged, ornament
  kits), side by side.
- **Elsewhere**: items you could keep outside the bank, grouped by place: the tool leprechaun,
  the seed vault, your house's costume room and menagerie, and the Hallowed Sepulchre's
  storage. Some house storage only takes a whole set.
- **Save as tag**: saves the items shown as a new Bank Tags tab.

### Setups

The Setups tab of the filter window shows the best gear you own for an activity:

- **Raids**: Chambers of Xeric, Theatre of Blood, Tombs of Amascut.
- **Bosses**: Vorkath, Zulrah, General Graardor, Kree'arra, Commander Zilyana, K'ril
  Tsutsaroth.
- **Search**: the box above the list searches every activity. Right-click an activity to pin
  it to the top. The last few you used come next.
- **Main style and switches**: pick a main style, then the styles you switch to. Each switch
  gets its own row in the bank, and you choose how many items are swapped per switch.
- **Gear you're wearing or carrying**: counts too.
- **Missing slots**: a slot where you own nothing on the list shows a faded copy of the item
  to get.
- **Upgrades**: the notes list the cheapest upgrade per slot that you can buy on the GE.
- **Save as tag**: saves the setup as a Bank Tags tab.

### Works with Bank Tags

- **Bank Tags layouts**: when a tag tab has its own layout (from Bank Tags or the Bank Tag
  Layouts plugin), this plugin leaves the tab alone, and the filter window shows "paused".
- **Other tag tabs**: these are laid out across the wider bank.

## Data

The setups and the storage lists come from the
[Old School RuneScape Wiki](https://oldschool.runescape.wiki) under
[CC BY-NC-SA 3.0](https://creativecommons.org/licenses/by-nc-sa/3.0/). They are bundled with
the plugin, so it never looks anything up while you play. The scripts in `tools/` rebuild them.
