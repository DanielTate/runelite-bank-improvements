package nz.tate.bankimprovements;

import com.google.inject.Provides;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.ToIntFunction;
import javax.inject.Inject;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.Item;
import net.runelite.api.ItemContainer;
import net.runelite.api.Menu;
import net.runelite.api.MenuAction;
import net.runelite.api.MenuEntry;
import net.runelite.api.ScriptID;
import net.runelite.api.events.MenuEntryAdded;
import net.runelite.api.events.ScriptCallbackEvent;
import net.runelite.api.events.ScriptPostFired;
import net.runelite.api.events.WidgetClosed;
import net.runelite.api.events.WidgetDrag;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.gameval.VarClientID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.api.widgets.JavaScriptCallback;
import net.runelite.api.widgets.Widget;
import net.runelite.api.widgets.WidgetConfig;
import net.runelite.api.widgets.WidgetSizeMode;
import net.runelite.api.widgets.WidgetType;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.game.ItemManager;
import net.runelite.client.plugins.bank.BankSearch;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;

@Slf4j
@PluginDescriptor(
	name = "Bank Improvements",
	description = "Quality of life improvements for the bank, starting with a wider bank window",
	tags = {"bank", "wide", "columns"}
)
public class BankImprovementsPlugin extends Plugin
{
	// The bank's fixed widths, read from the game cache (interface 12). Everything else in the
	// bank either stretches with its parent or is anchored left or right, so only these move.
	private static final int UNIVERSE_WIDTH = 488;
	private static final int TITLE_WIDTH = 476;
	private static final int TABS_WIDTH = 478;
	private static final int TABS_LINE_WIDTH = 488;
	private static final int ITEMS_WIDTH = 460;

	private static final int VANILLA_COLUMNS = 8;
	private static final int COLUMN_WIDTH = 48;
	private static final int ROW_HEIGHT = 36;
	// Vanilla: items start at x 51; a row of 8 ends at 423 (12px short of 8 x 48), and the tab
	// separator line is 374 wide (10px short).
	private static final int ROW_GAP = 12;
	// Space between the tab bar line and the first row of search results.
	private static final int SEARCH_TOP_GAP = 6;
	private static final int SEPARATOR_INSET = 10;

	// Keeps a little of the game view visible either side of the bank.
	private static final int VIEW_MARGIN = 16;

	private final Map<Integer, Integer> originalWidths = new HashMap<>();
	private boolean rootPinned;
	private final List<Widget> hiddenForSearch = new ArrayList<>();
	private static final String BLANKS_KEY = "blankSlots";
	private static final int BLANK_OUTLINE = 0x3e3a30;
	// Blank spaces: how many sit before and after each item (see slotKey), so they move with it.
	private final Map<Integer, Integer> blankCounts = new HashMap<>();
	private final List<Widget> blankWidgets = new ArrayList<>();
	private final Map<Widget, Integer> blankSlots = new HashMap<>();
	private static final String COLUMNS_KEY = "blankColumnRules";
	// Blank columns: per item (canonical id), the columns kept empty in every row of the tab
	// that item is in.
	private Map<Integer, Integer> layoutSlots = new HashMap<>();
	private final Map<Integer, Set<Integer>> blankColumns = new HashMap<>();
	// Where each item landed in the last layout (by child index), for the right-click options.
	private final Map<Integer, ItemCell> itemCells = new HashMap<>();
	private int layoutColumns = VANILLA_COLUMNS;
	// Per section: the flow of cells as slot keys (an item's own cell uses its "before" key),
	// and how many cells fit in a row.
	private final List<List<Integer>> sectionCells = new ArrayList<>();
	private final List<Integer> sectionWidths = new ArrayList<>();
	private final Map<Widget, Integer> blankOrdinals = new HashMap<>();
	// Per item-container child index: {bank x, bank y, our x, our y} from the last layout.
	private final Map<Integer, int[]> layoutMemory = new HashMap<>();

	private static final int[] TAB_COUNT_VARBITS = {
		VarbitID.BANK_TAB_1, VarbitID.BANK_TAB_2, VarbitID.BANK_TAB_3, VarbitID.BANK_TAB_4, VarbitID.BANK_TAB_5,
		VarbitID.BANK_TAB_6, VarbitID.BANK_TAB_7, VarbitID.BANK_TAB_8, VarbitID.BANK_TAB_9,
	};

	private static final class ItemCell
	{
		final int anchor;
		final int tab;
		final int column;
		final int rowY;
		// Which section of the item container, and the item's place in that section's flow of
		// cells (items and blanks, not blank columns).
		final int section;
		final int position;

		ItemCell(int anchor, int tab, int column, int rowY, int section, int position)
		{
			this.anchor = anchor;
			this.tab = tab;
			this.column = column;
			this.rowY = rowY;
			this.section = section;
			this.position = position;
		}
	}

	@Inject
	private Client client;

	@Inject
	private ClientThread clientThread;

	@Inject
	private BankImprovementsConfig config;

	@Inject
	private ItemManager itemManager;

	@Inject
	private ConfigManager configManager;

	@Inject
	private BankSearch bankSearch;

	@Provides
	BankImprovementsConfig provideConfig(ConfigManager configManager)
	{
		return configManager.getConfig(BankImprovementsConfig.class);
	}

	@Override
	protected void startUp()
	{
		loadBlanks();
		clientThread.invokeLater(() -> widen(true));
	}

	@Override
	protected void shutDown()
	{
		clientThread.invokeLater(() ->
		{
			apply(0, true);
			restoreContainers();
			for (Widget blank : blankWidgets)
			{
				blank.setHidden(true);
			}
			blankWidgets.clear();
			blankSlots.clear();
		});
	}

	@Subscribe
	public void onConfigChanged(ConfigChanged event)
	{
		if (BankImprovementsConfig.GROUP.equals(event.getGroup()))
		{
			clientThread.invokeLater(() -> widen(true));
		}
	}

	@Subscribe
	public void onWidgetClosed(WidgetClosed event)
	{
		if (event.getGroupId() == InterfaceID.BANKMAIN)
		{
			restoreContainers();
		}
	}

	/** Puts the game's modal area back to its own size, so other interfaces aren't affected. */
	private void restoreContainers()
	{
		for (Map.Entry<Integer, Integer> e : originalWidths.entrySet())
		{
			Widget w = client.getWidget(e.getKey());
			if (w != null)
			{
				w.setOriginalWidth(e.getValue());
				w.revalidate();
			}
		}
		originalWidths.clear();

		for (Widget w : hiddenForSearch)
		{
			w.setHidden(false);
		}
		hiddenForSearch.clear();

		Widget root = client.getWidget(InterfaceID.Bankmain.INFINITE);
		if (rootPinned && root != null)
		{
			root.setWidthMode(WidgetSizeMode.MINUS);
			root.setHeightMode(WidgetSizeMode.MINUS);
			root.setOriginalWidth(0);
			root.setOriginalHeight(0);
		}
		rootPinned = false;
	}

	@Subscribe
	public void onScriptPostFired(ScriptPostFired event)
	{
		int script = event.getScriptId();
		if (script == ScriptID.BANKMAIN_BUILD)
		{
			// The build script has just laid the items out in 8 columns: lay them out again.
			widen(true);
		}
		else if (script == ScriptID.BANKMAIN_SIZE_CHECK)
		{
			// Runs when the game view resizes. Item positions are already ours, so only resize.
			widen(false);
		}
	}

	private void widen(boolean relayout)
	{
		apply(config.extraColumns(), relayout);
	}

	private void apply(int extraColumns, boolean relayout)
	{
		Widget universe = client.getWidget(InterfaceID.Bankmain.UNIVERSE);
		Widget items = client.getWidget(InterfaceID.Bankmain.ITEMS);
		if (universe == null || items == null)
		{
			return;
		}

		extraColumns = fitToView(extraColumns);
		int extra = extraColumns * COLUMN_WIDTH;

		setWidth(universe, UNIVERSE_WIDTH + extra);
		setWidth(client.getWidget(InterfaceID.Bankmain.TITLE), TITLE_WIDTH + extra);
		setWidth(client.getWidget(InterfaceID.Bankmain.TABS), TABS_WIDTH + extra);
		setWidth(client.getWidget(InterfaceID.Bankmain.TABS_LINE0), TABS_LINE_WIDTH + extra);
		setWidth(items, ITEMS_WIDTH + extra);
		Widget top = widenContainers(universe, UNIVERSE_WIDTH + extra);
		revalidateTree(top);
		log.debug("Bank widened by {} columns: universe {}px, chain {}", extraColumns, universe.getWidth(), describeChain(universe));

		if (relayout)
		{
			layoutItems(items, VANILLA_COLUMNS + extraColumns);
		}
	}

	/**
	 * The bank sits inside the game's modal area, which is a fixed size (about 512px wide) even in
	 * resizable mode. Widen the modal area, remembering its own width so it can be put back.
	 *
	 * The bank's root widget normally fills the modal area, but when revalidated on its own a
	 * root sizes itself against the whole game window, which pushes the bank off screen. So the
	 * root is pinned to the modal area's size instead.
	 *
	 * @return the widget to revalidate from
	 */
	private Widget widenContainers(Widget universe, int width)
	{
		Widget root = universe.getParent();
		Widget modal = root == null ? null : root.getParent();
		if (root == null || modal == null)
		{
			return universe;
		}

		if (modal.getWidthMode() == WidgetSizeMode.ABSOLUTE)
		{
			Integer original = originalWidths.computeIfAbsent(modal.getId(), id -> modal.getOriginalWidth());
			modal.setOriginalWidth(Math.max(original, width));
			modal.revalidate();
		}

		root.setWidthMode(WidgetSizeMode.ABSOLUTE);
		root.setHeightMode(WidgetSizeMode.ABSOLUTE);
		root.setOriginalWidth(modal.getWidth());
		root.setOriginalHeight(modal.getHeight());
		rootPinned = true;
		return root;
	}

	/**
	 * Recalculates a widget and everything under it, parents first, so each child sizes itself
	 * against its parent's new width. A single revalidate only recalculates the one widget.
	 */
	private static void revalidateTree(Widget w)
	{
		w.revalidate();
		revalidateAll(w.getStaticChildren());
		revalidateAll(w.getDynamicChildren());
		revalidateAll(w.getNestedChildren());
	}

	private static void revalidateAll(Widget[] children)
	{
		if (children != null)
		{
			for (Widget child : children)
			{
				if (child != null)
				{
					revalidateTree(child);
				}
			}
		}
	}

	private String describeChain(Widget w)
	{
		StringBuilder sb = new StringBuilder();
		for (; w != null; w = w.getParent())
		{
			sb.append(String.format("[%d.%d w=%d orig=%d mode=%d] ", w.getId() >>> 16, w.getId() & 0xFFFF,
				w.getWidth(), w.getOriginalWidth(), w.getWidthMode()));
		}
		return sb.toString();
	}

	private int fitToView(int extraColumns)
	{
		int viewWidth = client.getViewportWidth();
		if (viewWidth <= 0)
		{
			return extraColumns;
		}
		int room = (viewWidth - VIEW_MARGIN - UNIVERSE_WIDTH) / COLUMN_WIDTH;
		return Math.max(0, Math.min(extraColumns, room));
	}

	private static void setWidth(Widget widget, int width)
	{
		if (widget != null)
		{
			widget.setOriginalWidth(width);
		}
	}

	/**
	 * Re-flows the bank's items into {@code columns} columns. Runs straight after the bank's own
	 * build script, so the positions it reads are the vanilla 8-column layout.
	 *
	 * Anything in the item container that isn't an item (tab separator lines and their labels)
	 * ends the current section: the next item starts a new row, keeping the vanilla gap.
	 */
	private void layoutItems(Widget items, int columns)
	{
		Widget[] children = items.getDynamicChildren();
		if (children == null || children.length == 0)
		{
			return;
		}

		String search = activeSearch();

		// Search results are one best-first list, so tab headers, separator lines and empty-slot
		// fillers are hidden while searching and shown again once the search is cleared.
		if (search == null)
		{
			for (Widget w : hiddenForSearch)
			{
				w.setHidden(false);
			}
			hiddenForSearch.clear();
		}

		for (Widget blank : blankWidgets)
		{
			blank.setHidden(true);
		}

		List<Widget> visible = new ArrayList<>();
		for (Widget child : children)
		{
			if (child == null || child.isSelfHidden() || blankSlots.containsKey(child))
			{
				continue;
			}
			if (search != null && !isItem(child))
			{
				child.setHidden(true);
				hiddenForSearch.add(child);
				continue;
			}
			visible.add(child);
		}
		if (visible.isEmpty())
		{
			return;
		}
		// The bank doesn't always reset positions it already set, so a widget still where this
		// plugin put it is read at the position the bank gave it, not ours. Otherwise every
		// rebuild would apply blanks and columns on top of the last layout.
		Map<Integer, int[]> bankPos = new HashMap<>();
		for (Widget w : visible)
		{
			int[] memory = layoutMemory.get(w.getIndex());
			boolean ours = memory != null && w.getOriginalX() == memory[2] && w.getOriginalY() == memory[3];
			bankPos.put(w.getIndex(), ours
				? new int[]{memory[0], memory[1]}
				: new int[]{w.getOriginalX(), w.getOriginalY()});
		}
		ToIntFunction<Widget> bankX = w -> bankPos.get(w.getIndex())[0];
		ToIntFunction<Widget> bankY = w -> bankPos.get(w.getIndex())[1];

		Comparator<Widget> bankOrder = Comparator.comparingInt(bankY).thenComparingInt(bankX);
		if (search != null)
		{
			// Searching: best matches first, bank order between equal matches.
			visible.sort(Comparator.comparingInt((Widget w) -> searchRank(search, w)).thenComparing(bankOrder));
		}
		else
		{
			visible.sort(bankOrder);
		}

		int firstX = Integer.MAX_VALUE;
		int firstY = Integer.MAX_VALUE;
		for (Widget w : visible)
		{
			if (isItem(w))
			{
				firstX = Math.min(firstX, bankX.applyAsInt(w));
				firstY = Math.min(firstY, bankY.applyAsInt(w));
			}
		}
		if (firstX == Integer.MAX_VALUE)
		{
			return;
		}

		int originalEnd = 0;
		for (Widget w : visible)
		{
			originalEnd = Math.max(originalEnd, bankY.applyAsInt(w) + w.getOriginalHeight());
		}
		int bottomPadding = Math.max(0, items.getScrollHeight() - originalEnd);

		int currentTab = client.getVarbitValue(VarbitID.BANK_CURRENTTAB);
		layoutSlots = bankSlots();
		boolean splitByTab = currentTab == 0 && search == null && hasSeparators(visible);
		layoutColumns = columns;
		itemCells.clear();
		sectionCells.clear();
		sectionWidths.clear();

		int shift = 0;
		int column = 0;
		int rowY = 0;
		int lastOriginalRowY = 0;
		boolean inSection = false;
		int section = -1;
		int tab = 0;
		Set<Integer> ruleColumns = Collections.emptySet();
		int newEnd = 0;
		int blanksUsed = 0;

		for (Widget w : visible)
		{
			if (isItem(w))
			{
				int anchor = itemManager.canonicalize(w.getItemId());
				// Blanks are kept out of search results: they're for organising tabs.
				int before = search == null ? blankCounts.getOrDefault(slotKey(anchor, false), 0) : 0;
				int after = search == null ? blankCounts.getOrDefault(slotKey(anchor, true), 0) : 0;
				int originalY = bankY.applyAsInt(w);
				for (int cell = 0; cell <= before + after; cell++)
				{
					// Find the next free cell, filling blank columns on the way.
					while (true)
					{
						if (!inSection)
						{
							// Sorted search results start from the top row, not the best match's old row.
							rowY = search != null ? firstY + SEARCH_TOP_GAP : originalY + shift;
							column = 0;
							inSection = true;
							section++;
							tab = splitByTab ? tabOfSlot(layoutSlots.getOrDefault(anchor, w.getIndex())) : currentTab;
							// Columns are per tab: none in search results, or in "view all" without
							// separators, where tabs run together.
							ruleColumns = search == null && (splitByTab || currentTab != 0)
								? usableColumns(tab, columns) : Collections.emptySet();
							sectionCells.add(new ArrayList<>());
							sectionWidths.add(columns - ruleColumns.size());
						}
						else if (column == columns)
						{
							rowY += ROW_HEIGHT;
							column = 0;
						}
						if (!ruleColumns.contains(column))
						{
							break;
						}
						placeBlank(items, blanksUsed++, columnKey(tab, column), 0, firstX + column * COLUMN_WIDTH, rowY, w);
						column++;
					}
					int x = firstX + column * COLUMN_WIDTH;
					if (cell == before)
					{
						w.setOriginalX(x);
						w.setOriginalY(rowY);
						itemCells.put(w.getIndex(), new ItemCell(anchor, tab, column, rowY, section,
							sectionCells.get(section).size()));
						sectionCells.get(section).add(slotKey(anchor, false));
					}
					else
					{
						int slot = slotKey(anchor, cell > before);
						placeBlank(items, blanksUsed++, slot, cell > before ? cell - before - 1 : cell, x, rowY, w);
						sectionCells.get(section).add(slot);
					}
					column++;
				}
				lastOriginalRowY = originalY;
			}
			else
			{
				int rowEnd = firstX + columns * COLUMN_WIDTH - ROW_GAP;
				if (inSection && w.getType() == WidgetType.RECTANGLE && bankY.applyAsInt(w) == lastOriginalRowY)
				{
					// Fills the empty slots after a tab's last item: move it to follow the new last
					// item and run to the new row end. The section carries on after it.
					int x = firstX + column * COLUMN_WIDTH;
					w.setOriginalX(x);
					w.setOriginalY(rowY);
					w.setOriginalWidth(Math.max(0, rowEnd - x));
					w.revalidate();
					continue;
				}
				if (inSection)
				{
					shift = rowY - lastOriginalRowY;
					inSection = false;
				}
				w.setOriginalY(bankY.applyAsInt(w) + shift);
				if (w.getType() == WidgetType.GRAPHIC)
				{
					// Tab separator line (a tiled sprite). The bank reuses these without resetting
					// their width, so set it from the column count rather than adding to it.
					w.setOriginalWidth(columns * COLUMN_WIDTH - SEPARATOR_INSET);
				}
			}
			w.revalidate();
			newEnd = Math.max(newEnd, w.getOriginalY() + w.getOriginalHeight());
		}

		// Only update what was laid out: widgets hidden for a search keep their memory.
		for (Widget w : visible)
		{
			int[] bank = bankPos.get(w.getIndex());
			layoutMemory.put(w.getIndex(), new int[]{bank[0], bank[1], w.getOriginalX(), w.getOriginalY()});
		}

		int scrollHeight = Math.max(newEnd + bottomPadding, items.getHeight());
		items.setScrollHeight(scrollHeight);
		int scrollY = Math.min(items.getScrollY(), Math.max(0, scrollHeight - items.getHeight()));
		items.setScrollY(scrollY);
		items.revalidateScroll();
		// Redraw the scrollbar for the new height, outside the script that is running now.
		clientThread.invokeLater(() ->
			client.runScript(ScriptID.UPDATE_SCROLLBAR, InterfaceID.Bankmain.SCROLLBAR, InterfaceID.Bankmain.ITEMS, scrollY));
	}

	/**
	 * Shows blank number {@code index} at a cell, sized like the item beside it. Blank widgets are
	 * our own children of the item container, created once and reused on every rebuild.
	 */
	private void placeBlank(Widget items, int index, int slot, int ordinal, int x, int y, Widget item)
	{
		Widget blank = index < blankWidgets.size() ? blankWidgets.get(index) : null;
		if (blank == null || items.getChild(blank.getIndex()) != blank)
		{
			// First use, or the bank threw its children away: make a fresh one.
			blankSlots.remove(blank);
			blank = createBlank(items);
			if (index < blankWidgets.size())
			{
				blankWidgets.set(index, blank);
			}
			else
			{
				blankWidgets.add(blank);
			}
		}
		blankSlots.put(blank, slot);
		blankOrdinals.put(blank, ordinal);
		if (isColumnKey(slot))
		{
			blank.setAction(0, "Remove blank column");
			blank.setAction(1, null);
			blank.setClickMask(WidgetConfig.transmitAction(0));
		}
		else
		{
			blank.setAction(0, "Remove blank");
			blank.setAction(1, "Remove blank row");
			// Ops only reach a widget whose click mask allows them; DRAG lets it be picked up.
			// DRAG_ON makes it a drop target, so items can be dropped on it.
			blank.setClickMask(WidgetConfig.transmitAction(0) | WidgetConfig.transmitAction(1)
				| WidgetConfig.DRAG | WidgetConfig.DRAG_ON);
		}
		blank.setOriginalX(x);
		blank.setOriginalY(y);
		blank.setOriginalWidth(item.getOriginalWidth());
		blank.setOriginalHeight(item.getOriginalHeight());
		blank.setHidden(false);
		blank.revalidate();
	}

	private Widget createBlank(Widget items)
	{
		// A faint outline in the bank's own line colour, so a blank reads as an empty slot and
		// can be seen while dragging.
		Widget blank = items.createChild(WidgetType.RECTANGLE);
		blank.setTextColor(BLANK_OUTLINE);
		blank.setFilled(false);
		blank.setName("<col=ff9040>Blank</col>");
		blank.setDragParent(items);
		blank.setHasListener(true);
		Widget self = blank;
		blank.setOnOpListener((JavaScriptCallback) event -> blankClicked(self, event.getOp()));
		blank.setOnDragCompleteListener((JavaScriptCallback) event -> dropBlank(self));
		return blank;
	}

	private void blankClicked(Widget blank, int op)
	{
		Integer key = blankSlots.get(blank);
		if (key == null)
		{
			return;
		}
		if (isColumnKey(key))
		{
			// Remove that column from every rule whose item is in this tab.
			int code = -key - 1;
			int tab = code / 64;
			int column = code % 64;
			Map<Integer, Integer> slots = bankSlots();
			blankColumns.entrySet().removeIf(rule ->
			{
				Integer slot = slots.get(rule.getKey());
				if (slot != null && tabOfSlot(slot) == tab)
				{
					rule.getValue().remove(column);
				}
				return rule.getValue().isEmpty();
			});
		}
		else
		{
			// Op 1 is "Remove blank", op 2 "Remove blank row".
			changeBlanks(key, op == 2 ? -rowSize(key) : -1);
		}
		saveBlanks();
		bankSearch.layoutBank();
	}

	/** Blanks in a full row of the tab the blank's item is in: columns less its blank columns. */
	private int rowSize(int slot)
	{
		int tab = 0;
		for (ItemCell cell : itemCells.values())
		{
			if (cell.anchor == slot >> 1)
			{
				tab = cell.tab;
				break;
			}
		}
		return Math.max(1, layoutColumns - usableColumns(tab, layoutColumns).size());
	}

	/** A blank dropped on an item moves to just before that item. */
	private void dropBlank(Widget blank)
	{
		Integer from = blankSlots.get(blank);
		Widget target = client.getDraggedOnWidget();
		if (from == null || isColumnKey(from) || target == null || target.getParentId() != InterfaceID.Bankmain.ITEMS || !isItem(target))
		{
			bankSearch.layoutBank();
			return;
		}
		int to = slotKey(itemManager.canonicalize(target.getItemId()), false);
		if (to != from)
		{
			changeBlanks(from, -1);
			changeBlanks(to, 1);
			saveBlanks();
		}
		bankSearch.layoutBank();
	}

	// One key per item and side: canonical item id, and whether the blanks sit after it.
	private static int slotKey(int itemId, boolean after)
	{
		return itemId << 1 | (after ? 1 : 0);
	}

	// Blank-column cells get negative keys so they can share the blank widget pool.
	private static int columnKey(int tab, int column)
	{
		return -(tab * 64 + column + 1);
	}

	private static boolean isColumnKey(int key)
	{
		return key < 0;
	}

	/** Bank slot of each item (canonical id), from the bank's own item container. */
	private Map<Integer, Integer> bankSlots()
	{
		Map<Integer, Integer> slots = new HashMap<>();
		ItemContainer bank = client.getItemContainer(InventoryID.BANK);
		if (bank == null)
		{
			return slots;
		}
		Item[] contents = bank.getItems();
		for (int slot = 0; slot < contents.length; slot++)
		{
			if (contents[slot].getId() > 0)
			{
				slots.putIfAbsent(itemManager.canonicalize(contents[slot].getId()), slot);
			}
		}
		return slots;
	}

	/** "View all" draws a separator line between tabs, unless the player turned them off. */
	private static boolean hasSeparators(List<Widget> visible)
	{
		for (Widget w : visible)
		{
			if (!isItem(w) && w.getType() != WidgetType.RECTANGLE)
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * The tab a bank slot belongs to. The bank keeps tab 1's items first, then tab 2's and so on
	 * (counts in varbits BANK_TAB_1..9), with untabbed items (tab 0) last. An item widget's
	 * index is its bank slot, so this doesn't depend on the order sections are drawn in.
	 */
	private int tabOfSlot(int slot)
	{
		int start = 0;
		for (int t = 0; t < TAB_COUNT_VARBITS.length; t++)
		{
			start += client.getVarbitValue(TAB_COUNT_VARBITS[t]);
			if (slot < start)
			{
				return t + 1;
			}
		}
		return 0;
	}

	/** The tab's blank columns that fit the current width, never all of them. */
	private Set<Integer> usableColumns(int tab, int columns)
	{
		Set<Integer> usable = new HashSet<>();
		for (Map.Entry<Integer, Set<Integer>> rule : blankColumns.entrySet())
		{
			Integer slot = layoutSlots.get(rule.getKey());
			if (slot == null || tabOfSlot(slot) != tab)
			{
				// Its item isn't in the bank, or is in another tab.
				continue;
			}
			for (int c : rule.getValue())
			{
				if (c < columns)
				{
					usable.add(c);
				}
			}
		}
		return usable.size() < columns ? usable : Collections.emptySet();
	}

	@Subscribe
	public void onMenuEntryAdded(MenuEntryAdded event)
	{
		// One extra option per bank item, added alongside its Examine entry and placed at the
		// bottom of the menu so it never becomes the left-click.
		if (event.getActionParam1() != InterfaceID.Bankmain.ITEMS || !"Examine".equals(event.getOption())
			|| activeSearch() != null)
		{
			return;
		}
		Widget items = client.getWidget(InterfaceID.Bankmain.ITEMS);
		Widget item = items == null ? null : items.getChild(event.getActionParam0());
		if (item == null || !isItem(item))
		{
			return;
		}
		int anchor = itemManager.canonicalize(item.getItemId());
		ItemCell cell = itemCells.get(item.getIndex());
		MenuEntry addBlank = client.getMenu().createMenuEntry(1)
			.setOption("Add blank")
			.setTarget(event.getTarget())
			.setType(MenuAction.RUNELITE);
		Menu sides = addBlank.createSubMenu();
		if (cell != null)
		{
			sides.createMenuEntry(0)
				.setOption("Column")
				.setType(MenuAction.RUNELITE)
				.onClick(e -> addBlankColumn(cell.anchor, cell.column));
			int bw = config.blockWidth();
			int bh = config.blockHeight();
			sides.createMenuEntry(0)
				.setOption("Block " + bw + "x" + bh)
				.setType(MenuAction.RUNELITE)
				.onClick(e -> addBlankBlock(cell, bw, bh));
			sides.createMenuEntry(0)
				.setOption("Row above")
				.setType(MenuAction.RUNELITE)
				.onClick(e -> addBlankRow(cell));
		}
		sides.createMenuEntry(0)
			.setOption("After")
			.setType(MenuAction.RUNELITE)
			.onClick(e -> addBlank(slotKey(anchor, true)));
		sides.createMenuEntry(0)
			.setOption("Before")
			.setType(MenuAction.RUNELITE)
			.onClick(e -> addBlank(slotKey(anchor, false)));
	}

	/** A full row of blanks above the item's row: blanks before the row's first item. */
	private void addBlankRow(ItemCell clicked)
	{
		ItemCell first = clicked;
		for (ItemCell cell : itemCells.values())
		{
			if (cell.tab == clicked.tab && cell.rowY == clicked.rowY && cell.column < first.column)
			{
				first = cell;
			}
		}
		int size = layoutColumns - usableColumns(clicked.tab, layoutColumns).size();
		changeBlanks(slotKey(first.anchor, false), size);
		saveBlanks();
		bankSearch.layoutBank();
	}

	/**
	 * A block of blanks {@code width} wide and {@code height} rows tall, top-left at the item.
	 * Each row of the block is {@code width} blanks inserted into the flow. Inserting shifts
	 * every later cell along by {@code width}, so the cell that ends up under the block's next
	 * row is {@code rowWidth - width} further on in the flow as it is now. All spots are worked
	 * out first, then the blanks added. Blanks look alike, so adding to the group of blanks at
	 * a spot is the same as inserting there.
	 */
	private void addBlankBlock(ItemCell clicked, int width, int height)
	{
		List<Integer> cells = sectionCells.get(clicked.section);
		int rowWidth = sectionWidths.get(clicked.section);
		width = Math.min(width, rowWidth - clicked.column % Math.max(1, rowWidth));
		if (width <= 0)
		{
			return;
		}
		List<Integer> spots = new ArrayList<>();
		for (int row = 0; row < height; row++)
		{
			int position = clicked.position + row * (rowWidth - width);
			if (position >= cells.size())
			{
				break;
			}
			spots.add(cells.get(position));
		}
		for (int slot : spots)
		{
			changeBlanks(slot, width);
		}
		saveBlanks();
		bankSearch.layoutBank();
	}

	@Subscribe
	public void onWidgetDrag(WidgetDrag event)
	{
		// Only act on the drop itself: the mouse button has just been released.
		if (client.getMouseCurrentButton() != 0)
		{
			return;
		}
		Widget dragged = client.getDraggedWidget();
		Widget target = client.getDraggedOnWidget();
		if (dragged == null || target == null || dragged.getParentId() != InterfaceID.Bankmain.ITEMS
			|| !isItem(dragged) || !blankSlots.containsKey(target))
		{
			return;
		}
		int key = blankSlots.get(target);
		if (isColumnKey(key))
		{
			client.setDraggedOnWidget(null);
			return;
		}
		dropItemOnBlank(dragged, target, key);
	}

	/**
	 * An item dropped on a blank really moves there: the drop is aimed at the real item beside
	 * the blank (insert mode), and the blank is used up. One drag is still one game action.
	 *
	 * Insert mode puts a dragged item at the target's slot. Moving forward (from a lower slot)
	 * that lands it after the target, so for "just before Y" the target is the item before Y.
	 */
	private void dropItemOnBlank(Widget dragged, Widget blank, int key)
	{
		if (client.getVarbitValue(VarbitID.BANK_INSERTMODE) != 1)
		{
			client.setDraggedOnWidget(null);
			client.addChatMessage(ChatMessageType.GAMEMESSAGE, "",
				"Switch the bank to Insert mode to drop items on blanks.", null);
			return;
		}

		Widget items = client.getWidget(InterfaceID.Bankmain.ITEMS);
		Integer yIndex = itemIndex(key >> 1);
		if (items == null || yIndex == null)
		{
			client.setDraggedOnWidget(null);
			return;
		}
		int from = dragged.getIndex();
		int y = yIndex;
		boolean after = (key & 1) == 1;

		Widget aim;
		if (!after)
		{
			aim = from < y ? (from == y - 1 ? null : sameTabNeighbour(items, y, y - 1)) : items.getChild(y);
		}
		else
		{
			aim = from > y ? (from == y + 1 ? null : sameTabNeighbour(items, y, y + 1)) : items.getChild(y);
		}
		boolean alreadyThere = !after ? from == y - 1 : from == y + 1;
		if (aim == null && !alreadyThere)
		{
			// No item on that side within the tab: leave the drop alone rather than guess.
			client.setDraggedOnWidget(null);
			return;
		}
		client.setDraggedOnWidget(aim);

		// The blank is used up; the blanks either side of it stay where they were.
		int moved = itemManager.canonicalize(dragged.getItemId());
		int ordinal = blankOrdinals.getOrDefault(blank, 0);
		int count = blankCounts.getOrDefault(key, 0);
		if (!after)
		{
			changeBlanks(slotKey(moved, false), ordinal);
			changeBlanks(key, -(ordinal + 1));
		}
		else
		{
			changeBlanks(key, -(count - ordinal));
			changeBlanks(slotKey(moved, true), count - ordinal - 1);
		}
		saveBlanks();
	}

	private Integer itemIndex(int anchor)
	{
		for (Map.Entry<Integer, ItemCell> e : itemCells.entrySet())
		{
			if (e.getValue().anchor == anchor)
			{
				return e.getKey();
			}
		}
		return null;
	}

	/** The item at {@code index} if it's in the same tab as the item at {@code of}, else null. */
	private Widget sameTabNeighbour(Widget items, int of, int index)
	{
		ItemCell a = itemCells.get(of);
		ItemCell b = itemCells.get(index);
		if (a == null || b == null || a.tab != b.tab)
		{
			return null;
		}
		return items.getChild(index);
	}

	/**
	 * Column rules belong to an item, not a tab number: OSRS renumbers tabs when one is removed
	 * or they are reordered, but the item stays put. The column applies to whichever tab holds
	 * the item, and sleeps while the item is out of the bank.
	 */
	private void addBlankColumn(int anchor, int column)
	{
		blankColumns.computeIfAbsent(anchor, t -> new HashSet<>()).add(column);
		saveBlanks();
		bankSearch.layoutBank();
	}

	private void addBlank(int slot)
	{
		changeBlanks(slot, 1);
		saveBlanks();
		bankSearch.layoutBank();
	}

	private void removeBlank(int slot)
	{
		changeBlanks(slot, -1);
		saveBlanks();
		bankSearch.layoutBank();
	}

	private void changeBlanks(int slot, int by)
	{
		int count = blankCounts.getOrDefault(slot, 0) + by;
		if (count > 0)
		{
			blankCounts.put(slot, count);
		}
		else
		{
			blankCounts.remove(slot);
		}
	}

	// Stored as "slotKey:count,slotKey:count" under the plugin's config group.
	private void loadBlanks()
	{
		blankCounts.clear();
		String saved = configManager.getConfiguration(BankImprovementsConfig.GROUP, BLANKS_KEY);
		blankColumns.clear();
		String columns = configManager.getConfiguration(BankImprovementsConfig.GROUP, COLUMNS_KEY);
		if (columns != null && !columns.isEmpty())
		{
			for (String pair : columns.split(","))
			{
				String[] parts = pair.split(":");
				try
				{
					blankColumns.computeIfAbsent(Integer.parseInt(parts[0]), t -> new HashSet<>())
						.add(Integer.parseInt(parts[1]));
				}
				catch (NumberFormatException | ArrayIndexOutOfBoundsException e)
				{
					log.debug("Skipping bad blank column {}", pair);
				}
			}
		}
		if (saved == null || saved.isEmpty())
		{
			return;
		}
		for (String pair : saved.split(","))
		{
			String[] parts = pair.split(":");
			try
			{
				blankCounts.put(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]));
			}
			catch (NumberFormatException | ArrayIndexOutOfBoundsException e)
			{
				log.debug("Skipping bad blank entry {}", pair);
			}
		}
	}

	private void saveBlanks()
	{
		StringBuilder sb = new StringBuilder();
		for (Map.Entry<Integer, Integer> e : blankCounts.entrySet())
		{
			if (sb.length() > 0)
			{
				sb.append(',');
			}
			sb.append(e.getKey()).append(':').append(e.getValue());
		}
		configManager.setConfiguration(BankImprovementsConfig.GROUP, BLANKS_KEY, sb.toString());

		StringBuilder cols = new StringBuilder();
		for (Map.Entry<Integer, Set<Integer>> e : blankColumns.entrySet())
		{
			for (int c : e.getValue())
			{
				if (cols.length() > 0)
				{
					cols.append(',');
				}
				cols.append(e.getKey()).append(':').append(c);
			}
		}
		configManager.setConfiguration(BankImprovementsConfig.GROUP, COLUMNS_KEY, cols.toString());
	}

	@Subscribe
	public void onScriptCallbackEvent(ScriptCallbackEvent event)
	{
		if (!"bankSearchFilter".equals(event.getEventName()) || !config.fuzzySearch())
		{
			return;
		}
		// The bank's search script asks once per item: item id on top of the int stack, the
		// search text on top of the object stack, and the slot below the id is set to 1 to match.
		int[] intStack = client.getIntStack();
		int intStackSize = client.getIntStackSize();
		Object[] objectStack = client.getObjectStack();
		String search = (String) objectStack[client.getObjectStackSize() - 1];
		if (isFuzzable(search) && FuzzyMatcher.matches(search, itemName(intStack[intStackSize - 1])))
		{
			intStack[intStackSize - 2] = 1;
		}
	}

	/** The bank search being shown, or null when the bank isn't showing search results. */
	private String activeSearch()
	{
		if (!config.fuzzySearch())
		{
			return null;
		}
		Widget title = client.getWidget(InterfaceID.Bankmain.TITLE);
		if (title == null || title.getText() == null || !title.getText().startsWith("Showing items:"))
		{
			return null;
		}
		String search = client.getVarcStrValue(VarClientID.MESLAYERINPUT);
		return isFuzzable(search) ? search : null;
	}

	// Leaves "tag:" and other prefixed searches from other plugins alone.
	private static boolean isFuzzable(String search)
	{
		return search != null && !search.isBlank() && search.indexOf(':') < 0;
	}

	private int searchRank(String search, Widget w)
	{
		if (!isItem(w))
		{
			return -1;
		}
		int score = FuzzyMatcher.score(search, itemName(w.getItemId()));
		return score == FuzzyMatcher.NO_MATCH ? Integer.MAX_VALUE : score;
	}

	private String itemName(int itemId)
	{
		return itemManager.getItemComposition(itemManager.canonicalize(itemId)).getName();
	}

	private static boolean isItem(Widget w)
	{
		return w.getItemId() > -1 && w.getType() == WidgetType.GRAPHIC;
	}
}
