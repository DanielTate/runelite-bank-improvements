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
	private static final int BLANK_OUTLINE = 0x3e3a30;
	// A swap blank: the bank's orange, mostly transparent, so it reads as marked but stays quiet.
	private static final int SWAP_OUTLINE = 0xff981f;
	private static final int SWAP_OPACITY = 120;
	// Added to a cell's code when it's a swap blank: dropping an item on it swaps the two.
	private static final int SWAP_FLAG = 1 << 20;

	// Blank layouts, each a set of grid codes: a blank cell is (row + 1) * 64 + column, a blank
	// column is just its column. Keyed by an item id << 1, plus 1 when made for the untabbed
	// items: OSRS renumbers tabs when one is removed or they're reordered, but a tab's items
	// stay together, so a layout applies to whichever tab holds its item. If that tab is
	// deleted its items become untabbed, and the flag stops the layout following them there.
	private static final String LAYOUTS_KEY = "blankLayouts";
	private static final String[] OLD_KEYS = {"blanks", "blankSlots", "blankColumns", "blankColumnRules"};
	private final Map<Integer, Set<Integer>> layouts = new HashMap<>();
	private Map<Integer, Integer> layoutSlots = new HashMap<>();

	private final List<Widget> blankWidgets = new ArrayList<>();
	private final Map<Widget, BlankRef> blankRefs = new HashMap<>();
	// Where each item landed in the last layout (by child index), and each section's details,
	// for the right-click options and drops.
	private final Map<Integer, ItemCell> itemCells = new HashMap<>();
	private final List<Section> sections = new ArrayList<>();
	private int layoutColumns = VANILLA_COLUMNS;
	// Per item-container child index: {bank x, bank y, our x, our y} from the last layout.
	private final Map<Integer, int[]> layoutMemory = new HashMap<>();

	private static final int[] TAB_COUNT_VARBITS = {
		VarbitID.BANK_TAB_1, VarbitID.BANK_TAB_2, VarbitID.BANK_TAB_3, VarbitID.BANK_TAB_4, VarbitID.BANK_TAB_5,
		VarbitID.BANK_TAB_6, VarbitID.BANK_TAB_7, VarbitID.BANK_TAB_8, VarbitID.BANK_TAB_9,
	};

	/** One run of items in the item container: a whole tab, or one tab of "view all". */
	private static final class Section
	{
		final int tab;
		final boolean editable;
		final Set<Integer> columns;
		final Set<Integer> cells;
		final Set<Integer> swapCells;
		final List<Integer> slots = new ArrayList<>();

		Section(int tab, boolean editable, Set<Integer> columns, Set<Integer> cells, Set<Integer> swapCells)
		{
			this.tab = tab;
			this.editable = editable;
			this.columns = columns;
			this.cells = cells;
			this.swapCells = swapCells;
		}
	}

	private static final class ItemCell
	{
		final int section;
		final int row;
		final int column;

		ItemCell(int section, int row, int column)
		{
			this.section = section;
			this.row = row;
			this.column = column;
		}
	}

	private static final class BlankRef
	{
		final int section;
		final int row;
		final int column;
		final boolean columnBlank;
		final boolean swap;

		BlankRef(int section, int row, int column, boolean columnBlank, boolean swap)
		{
			this.section = section;
			this.row = row;
			this.column = column;
			this.columnBlank = columnBlank;
			this.swap = swap;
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
		loadLayouts();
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
			blankRefs.clear();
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
			if (child == null || child.isSelfHidden() || blankRefs.containsKey(child))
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
		// Blanks are per tab: none in search results, or in "view all" without separators,
		// where tabs run together.
		boolean editable = search == null && (splitByTab || currentTab != 0);
		layoutColumns = columns;
		itemCells.clear();
		sections.clear();

		// Split into runs of items (one per tab section) and the separators after each.
		List<List<Widget>> runs = new ArrayList<>();
		List<List<Widget>> after = new ArrayList<>();
		List<Widget> before = new ArrayList<>();
		for (Widget w : visible)
		{
			boolean item = isItem(w);
			if (item && (runs.isEmpty() || !after.get(after.size() - 1).isEmpty()))
			{
				runs.add(new ArrayList<>());
				after.add(new ArrayList<>());
			}
			if (item)
			{
				runs.get(runs.size() - 1).add(w);
			}
			else if (runs.isEmpty())
			{
				before.add(w);
			}
			else
			{
				after.get(after.size() - 1).add(w);
			}
		}

		int newEnd = 0;
		int blanksUsed = 0;
		int shift = 0;
		int rowEnd = firstX + columns * COLUMN_WIDTH - ROW_GAP;
		for (Widget w : before)
		{
			newEnd = Math.max(newEnd, w.getOriginalY() + w.getOriginalHeight());
		}

		for (int r = 0; r < runs.size(); r++)
		{
			List<Widget> run = runs.get(r);
			Widget first = run.get(0);
			int top = search != null ? firstY + SEARCH_TOP_GAP : bankY.applyAsInt(first) + shift;
			int lastOriginalRowY = bankY.applyAsInt(run.get(run.size() - 1));
			int tab = splitByTab ? tabOfSlot(first.getIndex()) : currentTab;
			Set<Integer> cols = new HashSet<>();
			Set<Integer> cells = new HashSet<>();
			Set<Integer> swapCells = new HashSet<>();
			if (editable)
			{
				layoutFor(tab, cols, cells, swapCells);
			}
			Section section = new Section(tab, editable, cols, cells, swapCells);
			int sectionIndex = sections.size();
			sections.add(section);

			int itemIndex = 0;
			int lastRow = 0;
			int lastItemRow = 0;
			int lastItemColumn = -1;
			for (GridFlow.Slot slot : GridFlow.flow(columns, run.size(), cols, cells))
			{
				int x = firstX + slot.column * COLUMN_WIDTH;
				int y = top + slot.row * ROW_HEIGHT;
				lastRow = Math.max(lastRow, slot.row);
				if (slot.blank)
				{
					placeBlank(items, blanksUsed++, new BlankRef(sectionIndex, slot.row, slot.column, slot.columnBlank,
						swapCells.contains(GridFlow.cell(slot.row, slot.column))),
						x, y, first);
					continue;
				}
				Widget w = run.get(itemIndex++);
				w.setOriginalX(x);
				w.setOriginalY(y);
				w.revalidate();
				itemCells.put(w.getIndex(), new ItemCell(sectionIndex, slot.row, slot.column));
				section.slots.add(w.getIndex());
				lastItemRow = slot.row;
				lastItemColumn = slot.column;
				newEnd = Math.max(newEnd, y + w.getOriginalHeight());
			}
			newEnd = Math.max(newEnd, top + lastRow * ROW_HEIGHT + ROW_HEIGHT);
			shift = top + lastRow * ROW_HEIGHT - lastOriginalRowY;

			for (Widget w : after.get(r))
			{
				if (w.getType() == WidgetType.RECTANGLE && bankY.applyAsInt(w) == lastOriginalRowY)
				{
					// Fills the empty slots after a tab's last item: move it to follow the new last
					// item and run to the row end.
					int x = firstX + (lastItemColumn + 1) * COLUMN_WIDTH;
					w.setOriginalX(x);
					w.setOriginalY(top + lastItemRow * ROW_HEIGHT);
					w.setOriginalWidth(Math.max(0, rowEnd - x));
				}
				else
				{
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
	 * Shows blank number {@code index} at a cell, sized like an item. Blank widgets are our own
	 * children of the item container, created once and reused on every rebuild.
	 */
	private void placeBlank(Widget items, int index, BlankRef ref, int x, int y, Widget item)
	{
		Widget blank = index < blankWidgets.size() ? blankWidgets.get(index) : null;
		if (blank == null || items.getChild(blank.getIndex()) != blank)
		{
			// First use, or the bank threw its children away: make a fresh one.
			blankRefs.remove(blank);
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
		blankRefs.put(blank, ref);
		// "Remove" options are deprioritised in onMenuEntryAdded, so they're never the left-click.
		if (ref.columnBlank)
		{
			blank.setAction(0, "Remove blank column");
			blank.setAction(1, null);
			blank.setAction(2, null);
			blank.setAction(3, null);
			// Ops only reach a widget whose click mask allows them. DRAG_ON makes it a drop target.
			blank.setClickMask(WidgetConfig.transmitAction(0) | WidgetConfig.DRAG_ON);
		}
		else
		{
			blank.setAction(0, "Toggle swap");
			blank.setAction(1, "Remove blank");
			blank.setAction(2, "Remove blank row");
			blank.setAction(3, "Remove blank column");
			// DRAG lets it be picked up and moved.
			blank.setClickMask(WidgetConfig.transmitAction(0) | WidgetConfig.transmitAction(1)
				| WidgetConfig.transmitAction(2) | WidgetConfig.transmitAction(3)
				| WidgetConfig.DRAG | WidgetConfig.DRAG_ON);
		}
		blank.setTextColor(ref.swap ? SWAP_OUTLINE : BLANK_OUTLINE);
		blank.setOpacity(ref.swap ? SWAP_OPACITY : 0);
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
		blank.setOnDragCompleteListener((JavaScriptCallback) event -> blankDropped(self));
		return blank;
	}

	private void blankClicked(Widget blank, int op)
	{
		BlankRef ref = blankRefs.get(blank);
		if (ref == null)
		{
			return;
		}
		int tab = sections.get(ref.section).tab;
		int cell = cellCode(ref.row, ref.column);
		if (ref.columnBlank || op == 4)
		{
			// "Remove blank column": the column rule and every blank cell in this column.
			removeCodes(tab, code -> baseCode(code) == ref.column
				|| baseCode(code) >= GridFlow.MAX_COLUMNS && GridFlow.columnOf(baseCode(code)) == ref.column);
		}
		else if (op == 1)
		{
			// "Toggle swap": the same cell, the other kind of blank.
			removeCodes(tab, code -> baseCode(code) == cell);
			addCodes(tab, null, Collections.singleton(ref.swap ? cell : cell | SWAP_FLAG));
		}
		else if (op == 3)
		{
			// "Remove blank row": every blank cell in this row of the tab.
			removeCodes(tab, code -> baseCode(code) >= GridFlow.MAX_COLUMNS
				&& GridFlow.rowOf(baseCode(code)) - 1 == ref.row);
		}
		else
		{
			removeCodes(tab, code -> baseCode(code) == cell);
		}
		saveLayouts();
		bankSearch.layoutBank();
	}

	/** A blank dropped on an item takes that item's cell; the items flow around it. */
	private void blankDropped(Widget blank)
	{
		BlankRef ref = blankRefs.get(blank);
		Widget target = client.getDraggedOnWidget();
		ItemCell at = target == null ? null : itemCells.get(target.getIndex());
		if (ref != null && !ref.columnBlank && target != null && target.getParentId() == InterfaceID.Bankmain.ITEMS
			&& isItem(target) && at != null && sections.get(at.section).editable)
		{
			int from = cellCode(ref.row, ref.column);
			int to = cellCode(at.row, at.column);
			removeCodes(sections.get(ref.section).tab, code -> baseCode(code) == from);
			addCodes(sections.get(at.section).tab, target, Collections.singleton(ref.swap ? to | SWAP_FLAG : to));
			saveLayouts();
		}
		bankSearch.layoutBank();
	}

	private static int cellCode(int row, int column)
	{
		return (row + 1) * GridFlow.MAX_COLUMNS + column;
	}

	private static int baseCode(int code)
	{
		return code & ~SWAP_FLAG;
	}

	/** Splits the layouts that belong to {@code tab} into its blank columns and blank cells. */
	private void layoutFor(int tab, Set<Integer> columns, Set<Integer> cells, Set<Integer> swapCells)
	{
		for (Map.Entry<Integer, Set<Integer>> layout : layouts.entrySet())
		{
			if (!appliesTo(layout.getKey(), tab))
			{
				continue;
			}
			for (int code : layout.getValue())
			{
				int base = baseCode(code);
				if (base < GridFlow.MAX_COLUMNS)
				{
					columns.add(base);
					continue;
				}
				int cell = GridFlow.cell(base / GridFlow.MAX_COLUMNS - 1, base % GridFlow.MAX_COLUMNS);
				cells.add(cell);
				if (base != code)
				{
					swapCells.add(cell);
				}
			}
		}
	}

	private boolean appliesTo(int key, int tab)
	{
		Integer slot = layoutSlots.get(key >> 1);
		if (slot == null)
		{
			// Its item is out of the bank: the layout sleeps until it's back.
			return false;
		}
		boolean untabbed = (key & 1) == 1;
		return tabOfSlot(slot) == tab && untabbed == (tab == 0);
	}

	/**
	 * Adds blank codes to {@code tab}'s layout: the one already there, or a new one keyed by
	 * {@code item}.
	 */
	private void addCodes(int tab, Widget item, Set<Integer> codes)
	{
		Integer key = null;
		for (Integer k : layouts.keySet())
		{
			if (appliesTo(k, tab))
			{
				key = k;
				break;
			}
		}
		if (key == null)
		{
			if (item == null)
			{
				return;
			}
			key = itemManager.canonicalize(item.getItemId()) << 1 | (tab == 0 ? 1 : 0);
		}
		layouts.computeIfAbsent(key, k -> new HashSet<>()).addAll(codes);
	}

	private void removeCodes(int tab, java.util.function.IntPredicate which)
	{
		layouts.entrySet().removeIf(layout ->
		{
			if (appliesTo(layout.getKey(), tab))
			{
				layout.getValue().removeIf(which::test);
			}
			return layout.getValue().isEmpty();
		});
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

	@Subscribe
	public void onMenuEntryAdded(MenuEntryAdded event)
	{
		if (event.getActionParam1() == InterfaceID.Bankmain.ITEMS && event.getOption().startsWith("Remove blank"))
		{
			// Removing is right-click only: left-click on a blank toggles swap instead.
			event.getMenuEntry().setDeprioritized(true);
			return;
		}
		// One extra option per bank item, added alongside its Examine entry and placed at the
		// bottom of the menu so it never becomes the left-click.
		if (event.getActionParam1() != InterfaceID.Bankmain.ITEMS || !"Examine".equals(event.getOption()))
		{
			return;
		}
		Widget items = client.getWidget(InterfaceID.Bankmain.ITEMS);
		Widget item = items == null ? null : items.getChild(event.getActionParam0());
		ItemCell cell = item == null || !isItem(item) ? null : itemCells.get(item.getIndex());
		if (cell == null || !sections.get(cell.section).editable)
		{
			return;
		}
		Section section = sections.get(cell.section);
		int bw = config.blockWidth();
		int bh = config.blockHeight();

		MenuEntry addBlank = client.getMenu().createMenuEntry(1)
			.setOption("Add blank")
			.setTarget(event.getTarget())
			.setType(MenuAction.RUNELITE);
		Menu options = addBlank.createSubMenu();
		options.createMenuEntry(0)
			.setOption("Column")
			.setType(MenuAction.RUNELITE)
			.onClick(e -> addAndRelayout(section.tab, item, Collections.singleton(cell.column)));
		options.createMenuEntry(0)
			.setOption("Block " + bw + "x" + bh)
			.setType(MenuAction.RUNELITE)
			.onClick(e -> addAndRelayout(section.tab, item, block(section, cell.row, cell.column, bw, bh)));
		options.createMenuEntry(0)
			.setOption("Row above")
			.setType(MenuAction.RUNELITE)
			.onClick(e -> addAndRelayout(section.tab, item, block(section, cell.row, 0, layoutColumns, 1)));
		options.createMenuEntry(0)
			.setOption("After")
			.setType(MenuAction.RUNELITE)
			.onClick(e -> addAndRelayout(section.tab, item, Collections.singleton(cellAfter(section, cell))));
		options.createMenuEntry(0)
			.setOption("Before")
			.setType(MenuAction.RUNELITE)
			.onClick(e -> addAndRelayout(section.tab, item, Collections.singleton(cellCode(cell.row, cell.column))));
	}

	private void addAndRelayout(int tab, Widget item, Set<Integer> codes)
	{
		addCodes(tab, item, codes);
		saveLayouts();
		bankSearch.layoutBank();
	}

	/** Blank cells for a block, clipped to the width and skipping blank columns. */
	private Set<Integer> block(Section section, int row, int column, int width, int height)
	{
		Set<Integer> codes = new HashSet<>();
		for (int r = row; r < row + height; r++)
		{
			for (int c = column; c < Math.min(column + width, layoutColumns); c++)
			{
				if (!section.columns.contains(c))
				{
					codes.add(cellCode(r, c));
				}
			}
		}
		return codes;
	}

	/** The first cell after the item that isn't already a blank, so the blank sits right after it. */
	private int cellAfter(Section section, ItemCell cell)
	{
		int row = cell.row;
		int column = cell.column;
		do
		{
			column++;
			if (column >= layoutColumns)
			{
				column = 0;
				row++;
			}
		}
		while (section.columns.contains(column) || section.cells.contains(GridFlow.cell(row, column)));
		return cellCode(row, column);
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
		BlankRef ref = target == null ? null : blankRefs.get(target);
		if (dragged == null || ref == null || dragged.getParentId() != InterfaceID.Bankmain.ITEMS || !isItem(dragged))
		{
			return;
		}
		if (ref.columnBlank)
		{
			client.setDraggedOnWidget(null);
			return;
		}
		dropItemOnBlank(dragged, ref);
	}

	/**
	 * An item dropped on a blank really moves there and the blank goes. The blank's cell is
	 * freed, which makes it the k-th item cell of the tab; the drop is aimed at the real item
	 * that puts the dragged item at index k (insert mode). One drag is still one game action.
	 */
	private void dropItemOnBlank(Widget dragged, BlankRef ref)
	{
		if (client.getVarbitValue(VarbitID.BANK_INSERTMODE) != 1)
		{
			client.setDraggedOnWidget(null);
			client.addChatMessage(ChatMessageType.GAMEMESSAGE, "",
				"Switch the bank to Insert mode to drop items on blanks.", null);
			return;
		}
		Section section = sections.get(ref.section);
		Widget items = client.getWidget(InterfaceID.Bankmain.ITEMS);
		if (items == null)
		{
			client.setDraggedOnWidget(null);
			return;
		}

		int code = cellCode(ref.row, ref.column);
		removeCodes(section.tab, c -> baseCode(c) == code);
		Set<Integer> cells = new HashSet<>(section.cells);
		cells.remove(GridFlow.cell(ref.row, ref.column));

		// A swap blank goes to the item's old cell, so nothing else moves.
		ItemCell from = itemCells.get(dragged.getIndex());
		if (ref.swap && from != null && sections.get(from.section).editable)
		{
			addCodes(sections.get(from.section).tab, dragged,
				Collections.singleton(cellCode(from.row, from.column) | SWAP_FLAG));
			if (from.section == ref.section)
			{
				cells.add(GridFlow.cell(from.row, from.column));
			}
		}
		saveLayouts();

		int index = GridFlow.freeCellsBefore(layoutColumns, section.columns, cells, ref.row, ref.column);
		int target = GridFlow.dropTarget(section.slots, dragged.getIndex(), index);
		// No move needed: the item is already that index once the blank is gone.
		client.setDraggedOnWidget(target == GridFlow.NO_MOVE ? null : items.getChild(target));
		if (target == GridFlow.NO_MOVE)
		{
			bankSearch.layoutBank();
		}
	}

	// Stored as "key:code,key:code" under the plugin's config group.
	private void loadLayouts()
	{
		layouts.clear();
		for (String old : OLD_KEYS)
		{
			configManager.unsetConfiguration(BankImprovementsConfig.GROUP, old);
		}
		String saved = configManager.getConfiguration(BankImprovementsConfig.GROUP, LAYOUTS_KEY);
		if (saved == null || saved.isEmpty())
		{
			return;
		}
		for (String pair : saved.split(","))
		{
			String[] parts = pair.split(":");
			try
			{
				layouts.computeIfAbsent(Integer.parseInt(parts[0]), k -> new HashSet<>()).add(Integer.parseInt(parts[1]));
			}
			catch (NumberFormatException | ArrayIndexOutOfBoundsException e)
			{
				log.debug("Skipping bad blank layout entry {}", pair);
			}
		}
	}

	private void saveLayouts()
	{
		StringBuilder sb = new StringBuilder();
		for (Map.Entry<Integer, Set<Integer>> layout : layouts.entrySet())
		{
			for (int code : layout.getValue())
			{
				if (sb.length() > 0)
				{
					sb.append(',');
				}
				sb.append(layout.getKey()).append(':').append(code);
			}
		}
		configManager.setConfiguration(BankImprovementsConfig.GROUP, LAYOUTS_KEY, sb.toString());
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
