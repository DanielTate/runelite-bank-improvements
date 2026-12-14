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
import net.runelite.api.ItemComposition;
import net.runelite.api.ItemContainer;
import net.runelite.api.Menu;
import net.runelite.api.MenuAction;
import net.runelite.api.MenuEntry;
import net.runelite.api.ScriptID;
import net.runelite.api.events.BeforeRender;
import net.runelite.api.events.CommandExecuted;
import net.runelite.api.events.MenuEntryAdded;
import net.runelite.api.events.PostMenuSort;
import net.runelite.api.events.WidgetLoaded;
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
import net.runelite.client.game.ItemEquipmentStats;
import net.runelite.client.game.ItemManager;
import net.runelite.client.game.ItemStats;
import net.runelite.client.game.SpriteManager;
import net.runelite.client.game.SpriteOverride;
import net.runelite.client.input.MouseManager;
import net.runelite.client.ui.overlay.OverlayManager;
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
	// Old saves marked "swap" blanks with this bit; swapping is gone, so it's only stripped.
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

	@Inject
	private FilterWindow filterWindow;

	@Inject
	private OverlayManager overlayManager;

	@Inject
	private MouseManager mouseManager;

	@Inject
	private SpriteManager spriteManager;

	/** Images this plugin adds to the game's sprites, for its own widgets. */
	enum Sprites implements SpriteOverride
	{
		FILTER_BUTTON(-27001, "filter_button.png");

		private final int spriteId;
		private final String fileName;

		Sprites(int spriteId, String fileName)
		{
			this.spriteId = spriteId;
			this.fileName = fileName;
		}

		@Override
		public int getSpriteId()
		{
			return spriteId;
		}

		@Override
		public String getFileName()
		{
			return fileName;
		}
	}

	private static final int FILTER_BUTTON_SIZE = 20;
	private static final int FILTER_BUTTON_GAP = 4;
	private Widget filterButton;

	@Inject
	private StatOverlay statOverlay;

	@Inject
	private com.google.gson.Gson gson;

	@Provides
	BankImprovementsConfig provideConfig(ConfigManager configManager)
	{
		return configManager.getConfig(BankImprovementsConfig.class);
	}

	@Override
	protected void startUp()
	{
		loadLayouts();
		spriteManager.addSpriteOverrides(Sprites.values());
		filterWindow.setOnChange(() -> clientThread.invokeLater(() ->
		{
			placeFilterButton();
			bankSearch.layoutBank();
		}));
		filterWindow.setSetups(Setups.load(gson).setups);
		overlayManager.add(filterWindow);
		overlayManager.add(statOverlay);
		// First in line, so no other mouse listener can take the window's drags.
		mouseManager.registerMouseListener(0, filterWindow);
		clientThread.invokeLater(() -> widen(true));
	}

	@Override
	protected void shutDown()
	{
		filterWindow.setOpen(false);
		overlayManager.remove(filterWindow);
		overlayManager.remove(statOverlay);
		mouseManager.unregisterMouseListener(filterWindow);
		spriteManager.removeSpriteOverrides(Sprites.values());
		clientThread.invokeLater(() ->
		{
			if (filterButton != null)
			{
				filterButton.setHidden(true);
				filterButton = null;
			}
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
			filterWindow.setBankOpen(false);
		}
	}

	@Subscribe
	public void onWidgetLoaded(WidgetLoaded event)
	{
		if (event.getGroupId() == InterfaceID.BANKMAIN)
		{
			filterWindow.setBankOpen(true);
		}
	}

	@Subscribe
	public void onPostMenuSort(PostMenuSort event)
	{
		// Over the filter window the game's options for whatever is beneath it don't apply.
		if (!client.isMenuOpen() && filterWindow.isMouseOver())
		{
			client.getMenu().setMenuEntries(new MenuEntry[0]);
		}
	}

	/** The filter button, just right of the bank's menu (spanner) button. */
	private void placeFilterButton()
	{
		Widget menu = client.getWidget(InterfaceID.Bankmain.MENU_BUTTON);
		Widget parent = menu == null ? null : menu.getParent();
		if (parent == null)
		{
			return;
		}
		Widget[] existing = parent.getDynamicChildren();
		boolean present = false;
		for (Widget w : existing == null ? new Widget[0] : existing)
		{
			present |= w == filterButton;
		}
		if (!present)
		{
			filterButton = parent.createChild(-1, WidgetType.GRAPHIC);
			filterButton.setSpriteId(Sprites.FILTER_BUTTON.getSpriteId());
			filterButton.setOriginalWidth(FILTER_BUTTON_SIZE);
			filterButton.setOriginalHeight(FILTER_BUTTON_SIZE);
			filterButton.setName("<col=ff9040>Bank filters</col>");
			filterButton.setAction(0, "Toggle");
			filterButton.setHasListener(true);
			filterButton.setOnOpListener((JavaScriptCallback) e -> filterWindow.toggleOpen());
		}
		// Right of the spanner: the slot counter sits to its left.
		filterButton.setOriginalX(menu.getRelativeX() + menu.getWidth() + FILTER_BUTTON_GAP);
		filterButton.setOriginalY(menu.getRelativeY() + (menu.getHeight() - FILTER_BUTTON_SIZE) / 2);
		// Dimmed while the window is closed, like a toggle that's off.
		filterButton.setOpacity(filterWindow.isOpen() ? 0 : 90);
		filterButton.revalidate();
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
		filterWindow.setBankOpen(true);
		placeFilterButton();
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
		BankFilter filter = filterWindow.filter();
		Setups.Setup setup = filterWindow.activeSetup();
		boolean filterOn = setup == null && filter.active();
		boolean filtering = search != null || filterOn || setup != null;
		Map<Integer, BankFilter.Info> infos = new HashMap<>();
		java.util.function.Function<Widget, BankFilter.Info> info = w -> infos.computeIfAbsent(w.getIndex(), i -> filterInfo(w));
		// A setup shows only its picks, in equipment order: index -> place in that order.
		Map<Integer, Integer> setupRank = setup == null ? null : pickSetup(setup, children, info);

		// Search and filter results are one list, so tab headers, separator lines and empty-slot
		// fillers are hidden then and shown again afterwards. Items the filter hid are just
		// forgotten: the bank's rebuild sets every item's visibility itself.
		hiddenForSearch.removeIf(BankImprovementsPlugin::isItem);
		if (!filtering)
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
		// The top of the bank's own layout, before the filter hides anything: filtered results
		// start there, not where their first item happened to sit (which could be tabs down).
		int bankTop = Integer.MAX_VALUE;
		for (Widget child : children)
		{
			if (child == null || child.isSelfHidden() || blankRefs.containsKey(child))
			{
				continue;
			}
			if (isItem(child))
			{
				int[] memory = layoutMemory.get(child.getIndex());
				boolean ours = memory != null && child.getOriginalX() == memory[2] && child.getOriginalY() == memory[3];
				bankTop = Math.min(bankTop, ours ? memory[1] : child.getOriginalY());
			}
			if (filtering && (!isItem(child)
				|| setupRank != null && !setupRank.containsKey(child.getIndex())
				|| filterOn && !filter.matches(info.apply(child))))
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
		Comparator<Widget> order = bankOrder;
		if (search != null)
		{
			// Searching: best matches first, bank order between equal matches.
			order = Comparator.comparingInt((Widget w) -> searchRank(search, w)).thenComparing(bankOrder);
		}
		if (setupRank != null)
		{
			order = Comparator.comparingInt((Widget w) -> setupRank.getOrDefault(w.getIndex(), Integer.MAX_VALUE));
		}
		else if (filter.hasStats())
		{
			// Picked stats come before everything else: best weighted total first.
			Comparator<BankFilter.Info> byStat = filter.order();
			order = Comparator.<Widget, BankFilter.Info>comparing(info, byStat).thenComparing(order);
		}
		visible.sort(order);
		if (filterOn)
		{
			List<Widget> kept = filter.keepBest(visible, info);
			for (Widget w : visible)
			{
				if (!kept.contains(w))
				{
					w.setHidden(true);
					hiddenForSearch.add(w);
				}
			}
			visible = new ArrayList<>(kept);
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
		firstY = Math.min(firstY, bankTop);

		int originalEnd = 0;
		for (Widget w : visible)
		{
			originalEnd = Math.max(originalEnd, bankY.applyAsInt(w) + w.getOriginalHeight());
		}
		int bottomPadding = Math.max(0, items.getScrollHeight() - originalEnd);

		int currentTab = client.getVarbitValue(VarbitID.BANK_CURRENTTAB);
		layoutSlots = bankSlots();
		boolean splitByTab = currentTab == 0 && !filtering && hasSeparators(visible);
		// Blanks are per tab: none in search results, or in "view all" without separators,
		// where tabs run together.
		boolean editable = !filtering && (splitByTab || currentTab != 0);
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
			int top = filtering ? firstY + SEARCH_TOP_GAP : bankY.applyAsInt(first) + shift;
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

			if (setupRank != null)
			{
				// A setup: the main gear, then each switch starting on a new row.
				int row = 0;
				int column = 0;
				int group = -1;
				for (Widget w : run)
				{
					int g = setupRowOf.getOrDefault(w.getIndex(), 0);
					if (group != -1 && (g != group || column == columns))
					{
						row++;
						column = 0;
					}
					group = g;
					int x = firstX + column * COLUMN_WIDTH;
					int y = top + row * ROW_HEIGHT;
					w.setOriginalX(x);
					w.setOriginalY(y);
					w.revalidate();
					newEnd = Math.max(newEnd, y + w.getOriginalHeight());
					column++;
				}
				continue;
			}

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

		checkPending(items);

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
			blank.setAction(0, "Remove blank");
			blank.setAction(1, "Remove blank row");
			blank.setAction(2, "Remove blank column");
			blank.setAction(3, null);
			// DRAG lets it be picked up and moved.
			blank.setClickMask(WidgetConfig.transmitAction(0) | WidgetConfig.transmitAction(1)
				| WidgetConfig.transmitAction(2) | WidgetConfig.transmitAction(3)
				| WidgetConfig.DRAG | WidgetConfig.DRAG_ON);
		}
		styleBlank(blank, ref);
		if (blank == highlighted)
		{
			highlighted = null;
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
		record("CLICK op " + op + " on " + (ref.columnBlank ? "column" : ref.swap ? "swap" : "normal")
			+ " blank r" + ref.row + " c" + ref.column + " in tab " + tab);
		if (ref.columnBlank || op == 3)
		{
			// "Remove blank column": the column rule and every blank cell in this column.
			removeCodes(tab, code -> baseCode(code) == ref.column
				|| baseCode(code) >= GridFlow.MAX_COLUMNS && GridFlow.columnOf(baseCode(code)) == ref.column);
		}
		else if (op == 2)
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
		record("BLANK DRAG from " + (ref == null ? "?" : "r" + ref.row + " c" + ref.column) + " onto "
			+ (target == null ? "nothing" : isItem(target) ? name(target.getItemId()) : "non-item")
			+ (at == null ? "" : " at r" + at.row + " c" + at.column));
		if (ref != null && !ref.columnBlank && target != null && target.getParentId() == InterfaceID.Bankmain.ITEMS
			&& isItem(target) && at != null && sections.get(at.section).editable)
		{
			int from = cellCode(ref.row, ref.column);
			int to = cellCode(at.row, at.column);
			removeCodes(sections.get(ref.section).tab, code -> baseCode(code) == from);
			addCodes(sections.get(at.section).tab, target, Collections.singleton(to));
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
			// Removing is right-click only, so a stray left-click never deletes a blank.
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
		record("ADD blanks " + describeCodes(codes) + " in tab " + tab + " from " + name(item.getItemId()));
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
		if (dragged != null && dragged.getParentId() == InterfaceID.Bankmain.ITEMS && isItem(dragged) && ref == null)
		{
			ItemCell at = target == null ? null : itemCells.get(target.getIndex());
			record("ITEM DRAG " + name(dragged.getItemId()) + " (slot " + dragged.getIndex() + ") onto "
				+ (target == null ? "nothing" : isItem(target) ? name(target.getItemId()) + " (slot " + target.getIndex() + ")"
				+ (at == null ? "" : " at r" + at.row + " c" + at.column) : "non-item"));
		}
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

		// The blank goes to the item's old cell, so nothing else moves (Dan's pick over closing
		// the gap, which slid every later item back one).
		ItemCell from = itemCells.get(dragged.getIndex());
		if (from != null && sections.get(from.section).editable)
		{
			addCodes(sections.get(from.section).tab, dragged,
				Collections.singleton(cellCode(from.row, from.column)));
			if (from.section == ref.section)
			{
				cells.add(GridFlow.cell(from.row, from.column));
			}
		}
		saveLayouts();

		int index = GridFlow.freeCellsBefore(layoutColumns, section.columns, cells, ref.row, ref.column);
		int target = GridFlow.dropTarget(section.slots, dragged.getIndex(), index);
		record(String.format("DROP %s (slot %d, cell %s, section %s) onto %s blank r%d c%d in tab %d (section %d)."
				+ " Wanted index %d among %d slots %s. Aim: %s",
			name(dragged.getItemId()), dragged.getIndex(), from == null ? "?" : "r" + from.row + " c" + from.column,
			from == null ? "?" : String.valueOf(from.section), ref.swap ? "SWAP" : "normal", ref.row, ref.column,
			section.tab, ref.section, index, section.slots.size(), section.slots,
			target == GridFlow.NO_MOVE ? "no move" : "slot " + target + " " + name(items.getChild(target).getItemId())));
		record("Grid before drop:\n" + dumpSection(ref.section));
		pendingCheck = new int[]{itemManager.canonicalize(dragged.getItemId()), ref.row, ref.column, section.tab, 3};
		// No move needed: the item is already that index once the blank is gone.
		client.setDraggedOnWidget(target == GridFlow.NO_MOVE ? null : items.getChild(target));
		if (target == GridFlow.NO_MOVE)
		{
			bankSearch.layoutBank();
		}
	}

	// Drop-zone highlight: the blank under a dragged item gets a soft light fill.
	private static final int DROP_FILL = 0xffffff;
	private static final int DROP_OPACITY = 200;
	private Widget highlighted;

	@Subscribe
	public void onBeforeRender(BeforeRender event)
	{
		Widget over = null;
		if (client.isDraggingWidget())
		{
			Widget dragged = client.getDraggedWidget();
			Widget target = client.getDraggedOnWidget();
			if (dragged != null && dragged != target && blankRefs.containsKey(target))
			{
				over = target;
			}
		}
		if (over == highlighted)
		{
			return;
		}
		if (highlighted != null)
		{
			styleBlank(highlighted, blankRefs.get(highlighted));
		}
		if (over != null)
		{
			over.setFilled(true);
			over.setTextColor(DROP_FILL);
			over.setOpacity(DROP_OPACITY);
		}
		highlighted = over;
	}

	private void styleBlank(Widget blank, BlankRef ref)
	{
		blank.setFilled(false);
		blank.setTextColor(BLANK_OUTLINE);
		blank.setOpacity(0);
	}

	// Debug recorder: blank actions, drops and their results go to the client log with a
	// [BANKDBG] prefix, so a bad layout can be traced from the actions that led to it.
	private int[] pendingCheck;

	private void record(String message)
	{
		log.info("[BANKDBG] {}", message);
	}

	private String name(int itemId)
	{
		return itemName(itemId);
	}

	private static String describeCodes(Set<Integer> codes)
	{
		StringBuilder sb = new StringBuilder();
		for (int code : codes)
		{
			int base = baseCode(code);
			sb.append(base < GridFlow.MAX_COLUMNS ? "col" + base
				: "r" + (base / GridFlow.MAX_COLUMNS - 1) + "c" + (base % GridFlow.MAX_COLUMNS))
				.append(base != code ? "(swap) " : " ");
		}
		return sb.toString().trim();
	}

	/** The section as text: [  ] blank, [S ] swap blank, [| ] blank column, else item name. */
	private String dumpSection(int sectionIndex)
	{
		Section section = sections.get(sectionIndex);
		Widget items = client.getWidget(InterfaceID.Bankmain.ITEMS);
		Map<Integer, String> labels = new HashMap<>();
		int maxRow = 0;
		for (Map.Entry<Integer, ItemCell> e : itemCells.entrySet())
		{
			ItemCell c = e.getValue();
			if (c.section != sectionIndex || items == null)
			{
				continue;
			}
			String n = name(items.getChild(e.getKey()).getItemId());
			labels.put(GridFlow.cell(c.row, c.column), (n + "        ").substring(0, 8));
			maxRow = Math.max(maxRow, c.row);
		}
		for (int cell : section.cells)
		{
			maxRow = Math.max(maxRow, GridFlow.rowOf(cell));
		}
		StringBuilder sb = new StringBuilder("tab " + section.tab + " columns " + section.columns + "\n");
		for (int r = 0; r <= maxRow; r++)
		{
			sb.append(String.format("r%-2d ", r));
			for (int c = 0; c < layoutColumns; c++)
			{
				int cell = GridFlow.cell(r, c);
				String label = section.columns.contains(c) ? "|       "
					: section.swapCells.contains(cell) ? "SWAP    "
					: section.cells.contains(cell) ? "........"
					: labels.getOrDefault(cell, "        ");
				sb.append('[').append(label).append(']');
			}
			sb.append('\n');
		}
		return sb.toString();
	}

	/** After a drop, says where the item really ended up, for the next few layouts. */
	private void checkPending(Widget items)
	{
		if (pendingCheck == null)
		{
			return;
		}
		int item = pendingCheck[0];
		for (Map.Entry<Integer, ItemCell> e : itemCells.entrySet())
		{
			Widget w = items.getChild(e.getKey());
			if (w != null && itemManager.canonicalize(w.getItemId()) == item)
			{
				ItemCell c = e.getValue();
				boolean ok = c.row == pendingCheck[1] && c.column == pendingCheck[2] && sections.get(c.section).tab == pendingCheck[3];
				record(String.format("RESULT %s now at r%d c%d tab %d (slot %d), wanted r%d c%d tab %d: %s",
					name(w.getItemId()), c.row, c.column, sections.get(c.section).tab, e.getKey(),
					pendingCheck[1], pendingCheck[2], pendingCheck[3], ok ? "OK" : "WRONG"));
				record("Grid now:\n" + dumpSection(c.section));
				break;
			}
		}
		if (--pendingCheck[4] <= 0)
		{
			pendingCheck = null;
		}
	}

	@Subscribe
	public void onCommandExecuted(CommandExecuted event)
	{
		if ("clearblanks".equalsIgnoreCase(event.getCommand()))
		{
			layouts.clear();
			saveLayouts();
			record("CLEAR all blanks");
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

	// While a setup is shown: which row group each bank item goes in (0 = the main setup, then
	// one group per switch), so each starts on a new row.
	private final Map<Integer, Integer> setupRowOf = new HashMap<>();

	/** Something the player owns: a bank item widget, or an item worn or in the inventory. */
	private static final class Owned
	{
		final Widget widget;
		final int itemId;

		Owned(Widget widget, int itemId)
		{
			this.widget = widget;
			this.itemId = itemId;
		}
	}

	/**
	 * Picks the setup's best owned item per slot, counting gear worn or carried too (it's
	 * noted in the window rather than shown in the bank), and tells the window what it chose.
	 */
	private Map<Integer, Integer> pickSetup(Setups.Setup setup, Widget[] children, java.util.function.Function<Widget, BankFilter.Info> info)
	{
		List<Owned> owned = new ArrayList<>();
		for (Widget child : children)
		{
			// Placeholders don't count: the item isn't there.
			if (child != null && !child.isSelfHidden() && isItem(child) && child.getItemQuantity() > 0)
			{
				owned.add(new Owned(child, child.getItemId()));
			}
		}
		for (int container : new int[]{InventoryID.WORN, InventoryID.INV})
		{
			ItemContainer items = client.getItemContainer(container);
			for (Item item : items == null ? new Item[0] : items.getItems())
			{
				if (item.getId() > 0)
				{
					owned.add(new Owned(null, item.getId()));
				}
			}
		}
		Setups.Result<Owned> result = Setups.pick(setup, owned, o -> itemName(o.itemId),
			o -> o.widget != null ? info.apply(o.widget) : itemInfo(o.itemId, 1));

		Map<Integer, Integer> rank = new HashMap<>();
		List<String> notes = new ArrayList<>();
		setupRowOf.clear();
		List<String> setupRows = new ArrayList<>();
		// Switch items for slots the main setup leaves empty: worn all along, shown with it.
		Map<String, Owned> keepWorn = new java.util.LinkedHashMap<>();
		// Switches: after the main setup, each switch's items in the order they matter.
		java.util.function.Function<Owned, BankFilter.Info> ownedInfo = o -> o.widget != null ? info.apply(o.widget) : itemInfo(o.itemId, 1);
		List<String> switchNotes = new ArrayList<>();
		List<Owned> switchOrder = new ArrayList<>();
		List<Setups.Setup> targets = filterWindow.activeSwitches();
		List<Setups.Result<Owned>> targetResults = new ArrayList<>();
		for (Setups.Setup target : targets)
		{
			targetResults.add(Setups.pick(target, owned, o -> itemName(o.itemId), ownedInfo));
		}
		List<Setups.Switch<Owned>> plans = Setups.switchItems(result, targetResults, targets, filterWindow.ways());
		for (int t = 0; t < targets.size(); t++)
		{
			Setups.Switch<Owned> plan = plans.get(t);
			for (Map.Entry<String, Owned> kept : plan.keepWorn)
			{
				keepWorn.putIfAbsent(kept.getKey(), kept.getValue());
			}
			// Shown in equipment order, so every row reads the same way.
			List<Map.Entry<String, Owned>> items = new ArrayList<>(plan.swaps);
			items.sort(Comparator.comparingInt(e -> Setups.SLOT_ORDER.indexOf(e.getKey())));
			int row = t + 1;
			List<String> names = new ArrayList<>();
			for (Map.Entry<String, Owned> item : items)
			{
				switchOrder.add(item.getValue());
				if (item.getValue().widget != null)
				{
					setupRowOf.putIfAbsent(item.getValue().widget.getIndex(), row);
				}
				names.add(itemName(item.getValue().itemId) + (item.getValue().widget == null ? " (on you)" : ""));
			}
			switchNotes.add(targets.get(t).name + " switch (" + items.size() + "): " + (names.isEmpty() ? "nothing to swap" : String.join(", ", names)));
		}
		if (result.setUsed != null)
		{
			notes.add("Using your " + result.setUsed + " set.");
		}
		// The main row: its gear and anything kept worn, in equipment order, spec weapons last.
		List<Map.Entry<String, Owned>> mainRow = new ArrayList<>(result.picks);
		for (Map.Entry<String, Owned> kept : keepWorn.entrySet())
		{
			mainRow.add(Map.entry("kept:" + kept.getKey(), kept.getValue()));
		}
		java.util.function.ToIntFunction<Map.Entry<String, Owned>> slotOrder = e ->
		{
			String slot = e.getKey().startsWith("kept:") ? e.getKey().substring(5) : e.getKey();
			int i = Setups.SLOT_ORDER.indexOf(slot);
			return i < 0 ? Integer.MAX_VALUE : i;
		};
		mainRow.sort(Comparator.comparingInt(slotOrder));
		for (Map.Entry<String, Owned> pick : mainRow)
		{
			if (pick.getKey().startsWith("kept:"))
			{
				if (pick.getValue().widget != null)
				{
					rank.putIfAbsent(pick.getValue().widget.getIndex(), rank.size());
				}
				continue;
			}
			Owned o = pick.getValue();
			String slot = pick.getKey();
			String label = Character.toUpperCase(slot.charAt(0)) + slot.substring(1);
			if (o.widget != null)
			{
				rank.putIfAbsent(o.widget.getIndex(), rank.size());
			}
			else
			{
				notes.add(label + ": " + itemName(o.itemId) + " (on you)");
			}
			if (result.suggested.contains(slot))
			{
				notes.add(label + ": " + itemName(o.itemId) + " (nothing listed, best stats you own)");
			}
		}
		for (String slot : result.missing)
		{
			notes.add(Character.toUpperCase(slot.charAt(0)) + slot.substring(1) + ": nothing suitable");
		}
		for (Map.Entry<String, Owned> kept : keepWorn.entrySet())
		{
			Owned o = kept.getValue();
			String slot = kept.getKey();
			notes.add(Character.toUpperCase(slot.charAt(0)) + slot.substring(1) + ": " + itemName(o.itemId)
				+ " (keep it worn: the main setup leaves that slot empty)");
		}
		for (Owned o : switchOrder)
		{
			if (o.widget != null)
			{
				rank.putIfAbsent(o.widget.getIndex(), rank.size());
			}
		}
		if (!switchNotes.isEmpty())
		{
			notes.add("Bank: main setup, then each switch on its own row.");
		}
		notes.addAll(switchNotes);
		if (notes.isEmpty())
		{
			notes.add("Every slot is from the guide's list.");
		}
		filterWindow.setNotes(notes);
		return rank;
	}

	/** What the filter window needs to know about a bank item. */
	private BankFilter.Info filterInfo(Widget w)
	{
		return itemInfo(w.getItemId(), w.getItemQuantity());
	}

	private BankFilter.Info itemInfo(int itemId, int quantity)
	{
		int id = itemManager.canonicalize(itemId);
		BankFilter.Info info = new BankFilter.Info();
		ItemComposition item = itemManager.getItemComposition(id);
		info.tradeable = item.isTradeable();
		info.stackable = item.isStackable();
		info.members = item.isMembers();
		info.placeholder = quantity == 0 || itemManager.getItemComposition(itemId).getPlaceholderTemplateId() != -1;
		info.price = itemManager.getItemPrice(id);
		ItemStats stats = itemManager.getItemStats(id);
		if (stats != null)
		{
			info.weight = stats.getWeight();
		}
		ItemEquipmentStats e = stats == null ? null : stats.getEquipment();
		if (stats != null && stats.isEquipable() && e != null)
		{
			info.equipable = true;
			info.slot = e.getSlot();
			info.twoHanded = e.isTwoHanded();
			info.stabAttack = e.getAstab();
			info.slashAttack = e.getAslash();
			info.crushAttack = e.getAcrush();
			info.magicAttack = e.getAmagic();
			info.rangedAttack = e.getArange();
			info.stabDefence = e.getDstab();
			info.slashDefence = e.getDslash();
			info.crushDefence = e.getDcrush();
			info.magicDefence = e.getDmagic();
			info.rangedDefence = e.getDrange();
			info.strength = e.getStr();
			info.rangedStrength = e.getRstr();
			info.magicDamage = e.getMdmg();
			info.prayer = e.getPrayer();
			info.attackSpeed = e.getAspeed();
		}
		return info;
	}

	/** The stat value to draw on a bank item, or null when no stat is picked or it doesn't apply. */
	String statLabel(Widget item)
	{
		BankFilter filter = filterWindow.filter();
		if (filterWindow.activeSetup() != null || !filter.hasStats() || item == null || item.getParentId() != InterfaceID.Bankmain.ITEMS || !isItem(item))
		{
			return null;
		}
		return filter.label(filterInfo(item));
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
