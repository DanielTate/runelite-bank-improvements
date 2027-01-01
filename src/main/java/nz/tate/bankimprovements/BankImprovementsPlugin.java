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
import javax.swing.SwingUtilities;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.Item;
import net.runelite.api.ItemComposition;
import net.runelite.api.ItemContainer;
import net.runelite.api.KeyCode;
import net.runelite.api.Menu;
import net.runelite.api.MenuAction;
import net.runelite.api.MenuEntry;
import net.runelite.api.ScriptID;
import net.runelite.api.events.BeforeRender;
import net.runelite.api.events.ClientTick;
import net.runelite.api.events.MenuEntryAdded;
import net.runelite.api.events.PostMenuSort;
import net.runelite.api.events.WidgetLoaded;
import net.runelite.api.events.ScriptCallbackEvent;
import net.runelite.api.events.ScriptPostFired;
import net.runelite.api.events.ScriptPreFired;
import net.runelite.api.events.WidgetClosed;
import net.runelite.api.events.WidgetDrag;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.gameval.SpriteID;
import net.runelite.api.gameval.VarClientID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.api.widgets.ItemQuantityMode;
import net.runelite.api.widgets.JavaScriptCallback;
import net.runelite.api.widgets.Widget;
import net.runelite.api.widgets.WidgetConfig;
import net.runelite.api.widgets.WidgetPositionMode;
import net.runelite.api.widgets.WidgetSizeMode;
import net.runelite.api.widgets.WidgetType;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.game.ItemEquipmentStats;
import net.runelite.client.game.ItemManager;
import net.runelite.client.game.ItemStats;
import net.runelite.client.game.ItemVariationMapping;
import net.runelite.client.game.SpriteManager;
import net.runelite.client.game.SpriteOverride;
import net.runelite.client.input.KeyManager;
import net.runelite.client.input.MouseManager;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.NavigationButton;
import net.runelite.client.ui.overlay.OverlayManager;
import net.runelite.client.util.ImageUtil;
import net.runelite.client.ui.overlay.tooltip.Tooltip;
import net.runelite.client.ui.overlay.tooltip.TooltipManager;
import net.runelite.client.plugins.bank.BankSearch;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDependency;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.plugins.PluginManager;
import net.runelite.client.plugins.banktags.BankTagsPlugin;
import net.runelite.client.plugins.banktags.BankTagsService;
import net.runelite.client.plugins.banktags.TagManager;
import net.runelite.client.plugins.banktags.tabs.TabManager;
import net.runelite.client.plugins.banktags.tabs.TagTab;
import net.runelite.client.game.chatbox.ChatboxPanelManager;
import net.runelite.client.util.Text;

@Slf4j
@PluginDescriptor(
	name = "Bank Improvements",
	description = "A wider bank, filters by slot, stats and value, and the best gear you own for raids and bosses",
	tags = {"bank", "wide", "filter", "gear", "setup", "value", "alch"}
)
// Only for its service, to see which tag tab is open. Bank Tags doesn't have to be turned on.
@PluginDependency(BankTagsPlugin.class)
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
	// A selected blank: filled in the game's orange, see-through.
	private static final int SELECTED_FILL = 0xff981f;
	private static final int SELECTED_OPACITY = 150;
	private static final int ITEM_WIDTH = 36;
	private static final int ITEM_HEIGHT = 32;
	// A blank cell's menu, by op (action index + 1).
	private static final int OP_SELECT = 1;
	private static final int OP_SELECT_CHUNK = 2;
	private static final int OP_SELECT_ROW = 3;
	private static final int OP_REMOVE = 4;
	private static final int OP_REMOVE_ROW = 5;
	private static final int OP_REMOVE_COLUMN = 6;
	private static final int OP_DESELECT_ALL = 7;
	private static final int OP_REMOVE_SELECTED = 8;
	private static final int BLANK_ACTIONS = 8;
	// Old saves marked "swap" blanks with this bit; swapping is gone, so it's only stripped.
	private static final int SWAP_FLAG = 1 << 20;

	// Blank layouts, each a set of grid codes: a blank cell is (row + 1) * 64 + column, a blank
	// column is just its column. Keyed by an item id << 1, plus 1 when made for the untabbed
	// items: OSRS renumbers tabs when one is removed or they're reordered, but a tab's items
	// stay together, so a layout applies to whichever tab holds its item. If that tab is
	// deleted its items become untabbed, and the flag stops the layout following them there.
	private static final String LAYOUTS_KEY = "blankLayouts";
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
		// Where the section's grid is drawn in the item container, and how many rows it has.
		int x;
		int top;
		int rows;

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
	private ClientToolbar clientToolbar;

	@Inject
	private BankTagsService bankTags;

	@Inject
	private PluginManager pluginManager;

	private static final String HUB_LAYOUTS_PLUGIN = "com.banktaglayouts.BankTagLayoutsPlugin";
	// What the last layout found: a Bank Tags view this plugin stays out of, fully or in part.
	private TagView tagView = TagView.NONE;

	private BankImprovementsPanel panel;
	private NavigationButton navigationButton;

	@Inject
	private BankSearch bankSearch;

	@Inject
	private FilterWindow filterWindow;

	@Inject
	private OverlayManager overlayManager;

	@Inject
	private MouseManager mouseManager;

	@Inject
	private KeyManager keyManager;

	// Bank Tags' own managers, to save what the filter or a setup shows as a tag tab.
	@Inject
	private TagManager tagManager;

	@Inject
	private TabManager tabManager;

	@Inject
	private ChatboxPanelManager chatboxPanelManager;

	// The items a filter or setup shows, in the order shown: what "Save as tag tab" saves.
	private List<Integer> shownItems = List.of();

	private static final String PINS_KEY = "pinnedActivities";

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

	// Where else items can be kept, for the "Elsewhere" filter.
	private Storage storage;

	@Inject
	private TooltipManager tooltipManager;

	@Provides
	BankImprovementsConfig provideConfig(ConfigManager configManager)
	{
		return configManager.getConfig(BankImprovementsConfig.class);
	}

	@Override
	protected void startUp()
	{
		loadLayouts();
		panel = injector.getInstance(BankImprovementsPanel.class);
		navigationButton = NavigationButton.builder()
			.tooltip("Bank Improvements")
			.icon(ImageUtil.loadImageResource(BankImprovementsPlugin.class, "panel_icon.png"))
			.priority(6)
			.panel(panel)
			.build();
		clientToolbar.addNavigation(navigationButton);
		spriteManager.addSpriteOverrides(Sprites.values());
		filterWindow.setOnChange(() -> clientThread.invokeLater(() ->
		{
			placeFilterButton();
			bankSearch.layoutBank();
		}));
		filterWindow.setSetups(Setups.load(gson).setups);
		storage = Storage.load(gson);
		String pins = configManager.getConfiguration(BankImprovementsConfig.GROUP, PINS_KEY);
		filterWindow.setPins(pins == null || pins.isEmpty() ? List.of() : List.of(pins.split("\\|")),
			list -> configManager.setConfiguration(BankImprovementsConfig.GROUP, PINS_KEY, String.join("|", list)));
		keyManager.registerKeyListener(filterWindow);
		filterWindow.setOnSaveAsTag(() -> clientThread.invoke(this::askTagTabName));
		overlayManager.add(filterWindow);
		overlayManager.add(statOverlay);
		// First in line, so no other mouse listener can take the window's drags.
		mouseManager.registerMouseListener(0, filterWindow);
		mouseManager.registerMouseWheelListener(0, filterWindow);
		clientThread.invokeLater(() -> widen(true));
	}

	@Override
	protected void shutDown()
	{
		clientToolbar.removeNavigation(navigationButton);
		filterWindow.setOpen(false);
		overlayManager.remove(filterWindow);
		overlayManager.remove(statOverlay);
		mouseManager.unregisterMouseListener(filterWindow);
		mouseManager.unregisterMouseWheelListener(filterWindow);
		keyManager.unregisterKeyListener(filterWindow);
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
			for (Widget zone : zoneWidgets)
			{
				zone.setHidden(true);
			}
			zoneWidgets.clear();
			zonesShowing = false;
			clearSelection();
		});
	}

	@Subscribe
	public void onConfigChanged(ConfigChanged event)
	{
		if (BankImprovementsConfig.GROUP.equals(event.getGroup()))
		{
			SwingUtilities.invokeLater(() -> panel.refresh(config));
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
			// The bank's widgets are gone: forget the ghosts so no tooltip shows for them.
			ghostWidgets.clear();
			ghostTips.clear();
			zoneWidgets.clear();
			zonesShowing = false;
			questHelperX.clear();
			clearSelection();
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
		if (client.isMenuOpen() || !filterWindow.isMouseOver())
		{
			return;
		}
		Menu menu = client.getMenu();
		menu.setMenuEntries(new MenuEntry[0]);
		net.runelite.api.Point mouse = client.getMouseCanvasPosition();
		String activity = mouse == null ? null : filterWindow.activityAt(new java.awt.Point(mouse.getX(), mouse.getY()));
		if (activity == null)
		{
			return;
		}
		// Right-click on an activity: Select (also the left-click), Pin or Unpin, Cancel.
		String target = "<col=ff9040>" + activity + "</col>";
		menu.createMenuEntry(-1).setOption("Cancel").setTarget("").setType(MenuAction.CANCEL);
		menu.createMenuEntry(-1).setOption(filterWindow.isPinned(activity) ? "Unpin" : "Pin").setTarget(target)
			.setType(MenuAction.RUNELITE).onClick(e -> filterWindow.togglePin(activity));
		menu.createMenuEntry(-1).setOption("Select").setTarget(target)
			.setType(MenuAction.RUNELITE).onClick(e -> filterWindow.select(activity));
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
		bottomOriginals.clear();
		menuToggleX.clear();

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
	public void onScriptPreFired(ScriptPreFired event)
	{
		if (event.getScriptId() == ScriptID.BANKMAIN_BUILD)
		{
			// Put this plugin's widgets away before the bank is built. Bank Tags keeps its list
			// of tag tabs in spare children at the end of the item area, which can be these: any
			// that are showing once the build is done have been taken for that.
			for (Widget w : blankWidgets)
			{
				w.setHidden(true);
			}
			for (Widget w : ghostWidgets)
			{
				w.setHidden(true);
			}
			for (Widget w : zoneWidgets)
			{
				w.setHidden(true);
			}
			zonesShowing = false;
			hiddenForBuild = true;
		}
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
		apply(config.wideBank() ? config.extraColumns() : 0, relayout);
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
		spreadMenuToggles(extra);
		Widget top = widenContainers(universe, UNIVERSE_WIDTH + extra);
		revalidateTree(top);
		extraWidth = extra;
		spreadBottom(extra);
		placeQuestHelper();
		filterWindow.setBankOpen(true);
		placeFilterButton();
		log.debug("Bank widened by {} columns: universe {}px, chain {}", extraColumns, universe.getWidth(), describeChain(universe));

		if (relayout)
		{
			layoutItems(items, VANILLA_COLUMNS + extraColumns);
		}
	}

	// The tick boxes in the bank settings menu, in two columns.
	private static final int[] MENU_TOGGLES = {
		InterfaceID.Bankmain.INCINERATOR_TOGGLE, InterfaceID.Bankmain.BANKTUT_TOGGLE,
		InterfaceID.Bankmain.SIDEOPS_TOGGLE, InterfaceID.Bankmain.BANKOPS_TOGGLE,
		InterfaceID.Bankmain.DEPOSITWORN_TOGGLE, InterfaceID.Bankmain.DEPOSITINV_TOGGLE,
		InterfaceID.Bankmain.POPUP_TAB_FORGETPOS, InterfaceID.Bankmain.DEPOSITCONTAINERS_TOGGLE,
		InterfaceID.Bankmain.CHUGGINGBARREL_TOGGLE, InterfaceID.Bankmain.DEPOSITPOTION_TOGGLE,
	};
	// Tick box id -> x as the bank had it.
	private final Map<Integer, Integer> menuToggleX = new HashMap<>();

	/**
	 * Keeps the settings menu's two columns apart. The game pins the left column to the right edge
	 * and the right column to the left edge, so widening the bank slides them over each other:
	 * half the extra width on each puts them back either side of the middle.
	 */
	private void spreadMenuToggles(int extra)
	{
		for (int id : MENU_TOGGLES)
		{
			Widget w = client.getWidget(id);
			// Centred until the bank's own script has placed it.
			if (w != null && w.getXPositionMode() != WidgetPositionMode.ABSOLUTE_CENTER)
			{
				w.setOriginalX(menuToggleX.computeIfAbsent(id, i -> w.getOriginalX()) + extra / 2);
			}
		}
	}

	// The bank's bottom bar has four groups of buttons (rearrange and withdraw-as, quantity,
	// placeholders and search, deposit), split by these separator lines.
	private static final int[] BOTTOM_SEPARATORS = {
		InterfaceID.Bankmain.BOTTOM_LINE4, InterfaceID.Bankmain.BOTTOM_LINE6, InterfaceID.Bankmain.DEPOSIT_LINE,
	};
	// Bottom bar widgets this plugin moved: id -> {x position mode, x} as the bank had them.
	private final Map<Integer, int[]> bottomOriginals = new HashMap<>();

	/**
	 * In a wide bank, spreads the bottom bar's four groups across the width with equal space
	 * between them (the first stays put, the last ends as far from the right edge as the first
	 * is from the left), with each separator line in the middle of its gap.
	 */
	private void spreadBottom(int extra)
	{
		Widget bottom = client.getWidget(InterfaceID.Bankmain.BOTTOM);
		Widget[] children = bottom == null ? null : bottom.getStaticChildren();
		if (children == null)
		{
			return;
		}
		// Back to the bank's own places first, so every pass starts from the same layout.
		for (Widget w : children)
		{
			int[] original = w == null ? null : bottomOriginals.get(w.getId());
			if (original != null)
			{
				w.setXPositionMode(original[0]);
				w.setOriginalX(original[1]);
				revalidateTree(w);
			}
		}
		if (extra <= 0)
		{
			return;
		}

		List<Widget> lines = new ArrayList<>();
		List<Widget> rest = new ArrayList<>();
		for (Widget w : children)
		{
			if (w == null)
			{
				continue;
			}
			boolean line = false;
			for (int id : BOTTOM_SEPARATORS)
			{
				line |= w.getId() == id;
			}
			if (line)
			{
				lines.add(w);
			}
			// Anything as wide as half the bar is a background or a line across it, not a button.
			else if (w.getWidth() < bottom.getWidth() / 2)
			{
				rest.add(w);
			}
		}
		if (lines.size() != BOTTOM_SEPARATORS.length)
		{
			log.debug("Bottom bar: found {} of {} separator lines, left as it is", lines.size(), BOTTOM_SEPARATORS.length);
			return;
		}
		lines.sort(Comparator.comparingInt(Widget::getRelativeX));

		List<List<Widget>> groups = new ArrayList<>();
		int[] min = new int[lines.size() + 1];
		int[] max = new int[lines.size() + 1];
		java.util.Arrays.fill(min, Integer.MAX_VALUE);
		java.util.Arrays.fill(max, Integer.MIN_VALUE);
		for (int g = 0; g <= lines.size(); g++)
		{
			groups.add(new ArrayList<>());
		}
		for (Widget w : rest)
		{
			int g = 0;
			while (g < lines.size() && lines.get(g).getRelativeX() < w.getRelativeX())
			{
				g++;
			}
			groups.get(g).add(w);
			// Hidden buttons move with their group but don't stretch it.
			if (!w.isSelfHidden())
			{
				min[g] = Math.min(min[g], w.getRelativeX());
				max[g] = Math.max(max[g], w.getRelativeX() + w.getWidth());
			}
		}
		int used = 0;
		for (int g = 0; g < groups.size(); g++)
		{
			if (min[g] == Integer.MAX_VALUE)
			{
				log.debug("Bottom bar: group {} is empty, left as it is", g);
				return;
			}
			used += max[g] - min[g];
		}
		int last = groups.size() - 1;
		int left = min[0];
		int right = bottom.getWidth() - left;
		int gap = (right - left - used) / last;
		if (gap <= 0)
		{
			return;
		}

		int[] start = new int[groups.size()];
		start[0] = left;
		for (int g = 1; g < groups.size(); g++)
		{
			start[g] = g == last ? right - (max[g] - min[g]) : start[g - 1] + (max[g - 1] - min[g - 1]) + gap;
		}
		for (int g = 0; g < groups.size(); g++)
		{
			for (Widget w : groups.get(g))
			{
				moveBottom(w, w.getRelativeX() + start[g] - min[g]);
			}
		}
		for (int i = 0; i < lines.size(); i++)
		{
			Widget line = lines.get(i);
			int end = start[i] + max[i] - min[i];
			moveBottom(line, (end + start[i + 1] - line.getWidth()) / 2);
		}
		log.debug("Bottom bar spread over {}px: groups start at {}, gap {}", bottom.getWidth(), java.util.Arrays.toString(start), gap);
	}

	private void moveBottom(Widget w, int x)
	{
		bottomOriginals.putIfAbsent(w.getId(), new int[]{w.getXPositionMode(), w.getOriginalX()});
		w.setXPositionMode(WidgetPositionMode.ABSOLUTE_LEFT);
		w.setOriginalX(x);
		revalidateTree(w);
	}

	// Quest Helper's bank button: a background graphic it names "quest-helper" and a quest icon
	// on top, at a fixed x in the bank's top bar. In a wide bank the centred title runs under it,
	// so both move right by the extra width, keeping their distance from the close button.
	private static final String QUEST_HELPER_BUTTON = "quest-helper";
	// Per widget: {its own x, the x this plugin last gave it}.
	private final Map<Widget, int[]> questHelperX = new HashMap<>();
	private int extraWidth;

	private void placeQuestHelper()
	{
		Widget universe = client.getWidget(InterfaceID.Bankmain.UNIVERSE);
		Widget[] children = universe == null || universe.isHidden() ? null : universe.getDynamicChildren();
		if (children == null)
		{
			return;
		}
		for (Widget w : children)
		{
			if (w != null && (QUEST_HELPER_BUTTON.equals(w.getName())
				|| w.getType() == WidgetType.GRAPHIC && w.getSpriteId() == SpriteID.AchievementDiaryIcons.BLUE_QUESTS))
			{
				int[] x = questHelperX.get(w);
				if (x == null || w.getOriginalX() != x[1])
				{
					// New, or Quest Helper placed it again itself.
					x = new int[]{w.getOriginalX(), w.getOriginalX()};
					questHelperX.put(w, x);
				}
				int want = x[0] + extraWidth;
				if (w.getOriginalX() != want)
				{
					w.setOriginalX(want);
					w.revalidate();
					x[1] = want;
				}
			}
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

		if (hiddenForBuild)
		{
			hiddenForBuild = false;
			releaseTaken();
		}
		tagView = currentTagView();
		filterWindow.setPaused(tagView == TagView.HANDS_OFF);
		if (tagView == TagView.HANDS_OFF)
		{
			standDown();
			return;
		}
		forgetOtherViews(children);
		shownItems = List.of();

		String search = activeSearch();
		BankFilter filter = filterWindow.filter();
		filter.natureRunePrice = itemManager.getItemPrice(net.runelite.api.gameval.ItemID.NATURERUNE);
		if (filter.duplicates)
		{
			countVariants();
		}
		Setups.Setup setup = filterWindow.activeSetup();
		boolean filterOn = setup == null && filter.active();
		boolean filtering = search != null || filterOn || setup != null;
		Map<Integer, BankFilter.Info> infos = new HashMap<>();
		java.util.function.Function<Widget, BankFilter.Info> info = w -> infos.computeIfAbsent(w.getIndex(), i -> filterInfo(w));
		// A setup shows only its picks, laid out in a grid of its own.
		setupGrid = null;
		Set<Integer> setupShown = setup == null ? null : pickSetup(setup, children, info);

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
		for (Widget ghost : ghostWidgets)
		{
			ghost.setHidden(true);
		}

		List<Widget> visible = new ArrayList<>();
		// The top of the bank's own layout, before the filter hides anything: filtered results
		// start there, not where their first item happened to sit (which could be tabs down).
		int bankTop = Integer.MAX_VALUE;
		int bankLeft = Integer.MAX_VALUE;
		for (Widget child : children)
		{
			if (child == null || child.isSelfHidden() || isOurs(child))
			{
				continue;
			}
			if (isItem(child))
			{
				int[] memory = layoutMemory.get(child.getIndex());
				boolean ours = memory != null && child.getOriginalX() == memory[2] && child.getOriginalY() == memory[3];
				bankTop = Math.min(bankTop, ours ? memory[1] : child.getOriginalY());
				bankLeft = Math.min(bankLeft, ours ? memory[0] : child.getOriginalX());
			}
			if (filtering && (!isItem(child)
				|| setupShown != null && !setupShown.contains(child.getIndex())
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
		if (filter.sorts() && setupShown == null)
		{
			// Picked stats (or the alch margin) come before everything else, best first.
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

		if (filterOn || setupShown != null)
		{
			List<Integer> shown = new ArrayList<>();
			for (Widget w : visible)
			{
				if (isItem(w))
				{
					shown.add(w.getItemId());
				}
			}
			shownItems = shown;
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
		// Likewise the left edge: results whose items all sat in later columns still start at the first.
		firstX = Math.min(firstX, bankLeft);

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
		// Nor in a tag tab or the bank's own search results: those aren't a tab's own grid.
		boolean editable = !filtering && tagView == TagView.NONE && !searchShowing() && (splitByTab || currentTab != 0);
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
			section.x = firstX;
			section.top = top;
			int sectionIndex = sections.size();
			sections.add(section);

			if (setupGrid != null)
			{
				// A setup: one row per setup part, each slot in its own column (when the bank
				// is wide enough; otherwise packed left to right).
				int row = 0;
				int ghostsUsed = 0;
				boolean fixedColumns = columns >= SLOT_COLUMNS.size();
				for (Map<Integer, SetupCell> gridRow : setupGrid)
				{
					if (gridRow.isEmpty())
					{
						continue;
					}
					List<Integer> keys = new ArrayList<>(gridRow.keySet());
					Collections.sort(keys);
					int packed = 0;
					for (int key : keys)
					{
						int column = fixedColumns ? key : packed++;
						int x = firstX + (column % columns) * COLUMN_WIDTH;
						int y = top + (row + column / columns) * ROW_HEIGHT;
						SetupCell cell = gridRow.get(key);
						if (cell.widget != null)
						{
							cell.widget.setOriginalX(x);
							cell.widget.setOriginalY(y);
							cell.widget.revalidate();
						}
						else
						{
							placeGhost(items, ghostsUsed++, cell, x, y);
						}
						newEnd = Math.max(newEnd, y + ROW_HEIGHT);
					}
					row += 1 + (keys.size() > 0 && !fixedColumns ? (packed - 1) / columns : 0);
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
			section.rows = lastRow + 1;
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

	/** The Bank Tags view that's open, if any, and how far this plugin stays out of it. */
	private TagView currentTagView()
	{
		String tag = bankTags.getActiveTag();
		return tag == null ? TagView.NONE : TagView.of(tag, bankTags.getActiveLayout() != null, hubLayoutsOn());
	}

	private boolean hubLayoutsOn()
	{
		for (Plugin plugin : pluginManager.getPlugins())
		{
			if (HUB_LAYOUTS_PLUGIN.equals(plugin.getClass().getName()))
			{
				return pluginManager.isPluginActive(plugin);
			}
		}
		return false;
	}

	/**
	 * Leaves the item area exactly as Bank Tags built it. Only this plugin's own widgets are put
	 * away, and what was known about the last layout is dropped so no blank option or drop
	 * acts on it. Widgets hidden for a filter stay listed: they're shown again by the next
	 * layout of the bank itself.
	 */
	private void standDown()
	{
		for (Widget blank : blankWidgets)
		{
			blank.setHidden(true);
		}
		for (Widget ghost : ghostWidgets)
		{
			ghost.setHidden(true);
		}
		blankRefs.clear();
		ghostTips.clear();
		highlighted = null;
		lastView = null;
		itemCells.clear();
		sections.clear();
		setupGrid = null;
		layoutColumns = VANILLA_COLUMNS;
	}

	// Which items the bank drew last time, and where: see forgetOtherViews.
	private String lastView;

	/**
	 * Drops the remembered positions when the bank shows a different view (another tab, a tag,
	 * a search, tabs that grew or shrank, or other items drawn). The memory is there because the bank doesn't
	 * always put items back before a re-layout, but it only holds for the view it came from:
	 * in another view the bank can draw an item exactly where this plugin last put it, and it
	 * would be taken for one of ours.
	 */
	private void forgetOtherViews(Widget[] children)
	{
		Widget title = client.getWidget(InterfaceID.Bankmain.TITLE);
		StringBuilder view = new StringBuilder();
		view.append(title == null ? null : title.getText()).append('|').append(bankTags.getActiveTag())
			.append('|').append(client.getVarbitValue(VarbitID.BANK_CURRENTTAB));
		for (int varbit : TAB_COUNT_VARBITS)
		{
			view.append(',').append(client.getVarbitValue(varbit));
		}
		// The items the bank drew: those showing, plus those this plugin hid for a filter.
		view.append('|');
		for (Widget w : children)
		{
			if (w != null && isItem(w) && !isOurs(w) && (!w.isSelfHidden() || hiddenForSearch.contains(w)))
			{
				view.append(w.getIndex()).append(':').append(w.getItemId()).append(' ');
			}
		}
		String key = view.toString();
		if (!key.equals(lastView))
		{
			layoutMemory.clear();
			lastView = key;
		}
	}

	// Set when this plugin's widgets were hidden for a bank build that hasn't been laid out yet.
	private boolean hiddenForBuild;

	/**
	 * Gives up any blank or ghost widget that something else showed during the bank build:
	 * Bank Tags uses it as a tag tab's icon now. It's made a plain item widget, which is what
	 * Bank Tags expects there, and forgotten; a new one is made when a blank is next needed.
	 */
	private void releaseTaken()
	{
		List<Widget> taken = new ArrayList<>();
		for (Widget w : blankWidgets)
		{
			if (!w.isSelfHidden())
			{
				taken.add(w);
			}
		}
		for (Widget w : ghostWidgets)
		{
			if (!w.isSelfHidden())
			{
				taken.add(w);
			}
		}
		for (Widget w : zoneWidgets)
		{
			if (!w.isSelfHidden())
			{
				taken.add(w);
			}
		}
		for (Widget w : taken)
		{
			w.setType(WidgetType.GRAPHIC);
			w.setFilled(false);
			w.setOpacity(0);
			w.setOnDragCompleteListener((Object[]) null);
			w.revalidate();
			blankRefs.remove(w);
			ghostTips.remove(w);
			if (w == highlighted)
			{
				highlighted = null;
			}
		}
		blankWidgets.removeAll(taken);
		ghostWidgets.removeAll(taken);
		zoneWidgets.removeAll(taken);
		if (!taken.isEmpty())
		{
			log.debug("Released {} widgets taken over during the bank build", taken.size());
		}
	}

	/** True while the bank shows search results, fuzzy or not. */
	private boolean searchShowing()
	{
		Widget title = client.getWidget(InterfaceID.Bankmain.TITLE);
		return title != null && title.getText() != null && title.getText().startsWith("Showing items:");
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
		for (int action = 0; action < BLANK_ACTIONS; action++)
		{
			blank.setAction(action, null);
		}
		if (ref.columnBlank)
		{
			blank.setAction(0, "Remove blank column");
			// Ops only reach a widget whose click mask allows them. DRAG lets it be picked up and
			// moved (the whole column moves); DRAG_ON makes it a drop target.
			blank.setClickMask(WidgetConfig.transmitAction(0) | WidgetConfig.DRAG | WidgetConfig.DRAG_ON);
		}
		else
		{
			// Left-click selects (styleBlank swaps in "Deselect" and adds "Deselect all").
			blank.setAction(OP_SELECT - 1, "Select");
			blank.setAction(OP_SELECT_CHUNK - 1, "Select chunk");
			blank.setAction(OP_SELECT_ROW - 1, "Select row");
			blank.setAction(OP_REMOVE - 1, "Remove blank");
			blank.setAction(OP_REMOVE_ROW - 1, "Remove blank row");
			blank.setAction(OP_REMOVE_COLUMN - 1, "Remove blank column");
			int mask = WidgetConfig.DRAG | WidgetConfig.DRAG_ON;
			for (int action = 0; action < BLANK_ACTIONS; action++)
			{
				mask |= WidgetConfig.transmitAction(action);
			}
			blank.setClickMask(mask);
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
		Section section = sections.get(ref.section);
		int tab = section.tab;
		int cell = cellCode(ref.row, ref.column);
		record("CLICK op " + op + " on " + (ref.columnBlank ? "column" : ref.swap ? "swap" : "normal")
			+ " blank r" + ref.row + " c" + ref.column + " in tab " + tab);
		if (!ref.columnBlank && op == OP_SELECT)
		{
			int grid = GridFlow.cell(ref.row, ref.column);
			if (client.isKeyPressed(KeyCode.KC_SHIFT) && tab == selectedTab && selectAnchor >= 0)
			{
				// Shift-click: every blank in the rectangle from the last blank clicked to this one.
				select(tab, area(section, selectAnchor, grid));
			}
			else if (isSelected(ref))
			{
				selectedCells.remove(grid);
				restyleBlanks();
			}
			else
			{
				select(tab, Collections.singleton(grid));
			}
			selectAnchor = grid;
			return;
		}
		if (!ref.columnBlank && op == OP_SELECT_CHUNK)
		{
			select(tab, chunk(section, GridFlow.cell(ref.row, ref.column)));
			return;
		}
		if (!ref.columnBlank && op == OP_SELECT_ROW)
		{
			Set<Integer> row = new HashSet<>();
			for (int c : section.cells)
			{
				if (GridFlow.rowOf(c) == ref.row && GridFlow.columnOf(c) < layoutColumns && !section.columns.contains(GridFlow.columnOf(c)))
				{
					row.add(c);
				}
			}
			select(tab, row);
			return;
		}
		if (!ref.columnBlank && op == OP_REMOVE_SELECTED)
		{
			if (tab == selectedTab)
			{
				Set<Integer> codes = new HashSet<>();
				for (int c : selectedCells)
				{
					codes.add(cellCode(GridFlow.rowOf(c), GridFlow.columnOf(c)));
				}
				record("REMOVE " + codes.size() + " selected blanks in tab " + tab);
				removeCodes(tab, code -> codes.contains(baseCode(code)));
			}
			clearSelection();
			saveLayouts();
			bankSearch.layoutBank();
			return;
		}
		if (!ref.columnBlank && op == OP_DESELECT_ALL)
		{
			clearSelection();
			restyleBlanks();
			return;
		}
		if (ref.columnBlank || op == OP_REMOVE_COLUMN)
		{
			// "Remove blank column": the column rule and every blank cell in this column.
			removeCodes(tab, code -> baseCode(code) == ref.column
				|| baseCode(code) >= GridFlow.MAX_COLUMNS && GridFlow.columnOf(baseCode(code)) == ref.column);
		}
		else if (op == OP_REMOVE_ROW)
		{
			// "Remove blank row": every blank cell in this row of the tab.
			removeCodes(tab, code -> baseCode(code) >= GridFlow.MAX_COLUMNS
				&& GridFlow.rowOf(baseCode(code)) - 1 == ref.row);
		}
		else
		{
			removeCodes(tab, code -> baseCode(code) == cell);
		}
		// A removed blank mustn't come back selected if a blank is later added in its cell.
		clearSelection();
		saveLayouts();
		bankSearch.layoutBank();
	}

	// Selected blanks: grid cells (GridFlow.cell) of one tab. Dragging a selected blank moves
	// them all; dragging any other blank moves only that one.
	private int selectedTab = -1;
	private final Set<Integer> selectedCells = new HashSet<>();
	// The last blank clicked to select, where a shift-click's rectangle starts.
	private int selectAnchor = -1;

	private boolean isSelected(BlankRef ref)
	{
		return ref != null && !ref.columnBlank && ref.section < sections.size()
			&& sections.get(ref.section).tab == selectedTab && selectedCells.contains(GridFlow.cell(ref.row, ref.column));
	}

	/** Adds cells to the selection. Selecting in another tab starts a new selection. */
	private void select(int tab, Set<Integer> cells)
	{
		if (tab != selectedTab)
		{
			clearSelection();
			selectedTab = tab;
		}
		selectedCells.addAll(cells);
		restyleBlanks();
	}

	private void clearSelection()
	{
		selectedTab = -1;
		selectedCells.clear();
		selectAnchor = -1;
	}

	/** The blank cells in the rectangle with corners {@code a} and {@code b}. */
	private Set<Integer> area(Section section, int a, int b)
	{
		Set<Integer> found = new HashSet<>();
		for (int r = Math.min(GridFlow.rowOf(a), GridFlow.rowOf(b)); r <= Math.max(GridFlow.rowOf(a), GridFlow.rowOf(b)); r++)
		{
			for (int c = Math.min(GridFlow.columnOf(a), GridFlow.columnOf(b)); c <= Math.max(GridFlow.columnOf(a), GridFlow.columnOf(b)); c++)
			{
				if (section.cells.contains(GridFlow.cell(r, c)) && !section.columns.contains(c))
				{
					found.add(GridFlow.cell(r, c));
				}
			}
		}
		return found;
	}

	/** The blank cells joined to {@code start} side by side or above and below. */
	private Set<Integer> chunk(Section section, int start)
	{
		Set<Integer> found = new HashSet<>();
		java.util.ArrayDeque<Integer> todo = new java.util.ArrayDeque<>();
		todo.add(start);
		while (!todo.isEmpty())
		{
			int c = todo.poll();
			int column = GridFlow.columnOf(c);
			if (!section.cells.contains(c) || column >= layoutColumns || section.columns.contains(column) || !found.add(c))
			{
				continue;
			}
			todo.add(c + 1);
			todo.add(c - 1);
			todo.add(c + GridFlow.MAX_COLUMNS);
			todo.add(c - GridFlow.MAX_COLUMNS);
		}
		return found;
	}

	/** Redraws every showing blank, after the selection changed. */
	private void restyleBlanks()
	{
		for (Map.Entry<Widget, BlankRef> e : blankRefs.entrySet())
		{
			styleBlank(e.getKey(), e.getValue());
		}
		// The drop-zone fill was just drawn over, so let the next frame put it back.
		highlighted = null;
	}

	/** A blank (or a column of them) being dragged: where it, or the selection, would land. */
	private static final class BlankMove
	{
		final Section section;
		final boolean column;
		final int fromColumn;
		final int toColumn;
		final Set<Integer> from;
		final Set<Integer> to;
		final boolean valid;

		BlankMove(Section section, boolean column, int fromColumn, int toColumn, Set<Integer> from, Set<Integer> to, boolean valid)
		{
			this.section = section;
			this.column = column;
			this.fromColumn = fromColumn;
			this.toColumn = toColumn;
			this.from = from;
			this.to = to;
			this.valid = valid;
		}

		boolean moves()
		{
			return column ? fromColumn != toColumn : !from.equals(to);
		}
	}

	/**
	 * Where a dragged blank would go if dropped now: the cell under the mouse, in the dragged
	 * blank's own section. A selected blank brings the rest of the selection, keeping its shape.
	 */
	private BlankMove blankMove(Widget dragged)
	{
		BlankRef ref = blankRefs.get(dragged);
		if (ref == null || ref.section >= sections.size() || !sections.get(ref.section).editable)
		{
			return null;
		}
		Section section = sections.get(ref.section);
		int[] at = cellAtMouse(section);
		if (at == null)
		{
			return null;
		}
		int row = at[0];
		int column = at[1];
		if (ref.columnBlank)
		{
			boolean valid = column >= 0 && column < layoutColumns && (column == ref.column || !section.columns.contains(column));
			return new BlankMove(section, true, ref.column, column, Set.of(), Set.of(), valid);
		}

		Set<Integer> from = new HashSet<>();
		if (isSelected(ref))
		{
			for (int c : selectedCells)
			{
				if (section.cells.contains(c))
				{
					from.add(c);
				}
			}
		}
		from.add(GridFlow.cell(ref.row, ref.column));
		int dr = row - ref.row;
		int dc = column - ref.column;
		// With other tabs drawn below ("view all"), blanks stay within their own tab's rows.
		int lastRow = sections.size() > 1 ? section.rows - 1 : Integer.MAX_VALUE;
		Set<Integer> to = new HashSet<>();
		boolean valid = true;
		for (int c : from)
		{
			int r = GridFlow.rowOf(c) + dr;
			int col = GridFlow.columnOf(c) + dc;
			valid &= r >= 0 && r <= lastRow && col >= 0 && col < layoutColumns && !section.columns.contains(col);
			to.add(GridFlow.cell(Math.max(0, r), Math.max(0, Math.min(col, GridFlow.MAX_COLUMNS - 1))));
		}
		return new BlankMove(section, false, 0, 0, from, to, valid);
	}

	/** The grid cell under the mouse in a section, as {row, column}, or null if outside the items. */
	private int[] cellAtMouse(Section section)
	{
		Widget items = client.getWidget(InterfaceID.Bankmain.ITEMS);
		net.runelite.api.Point mouse = client.getMouseCanvasPosition();
		net.runelite.api.Point origin = items == null ? null : items.getCanvasLocation();
		if (mouse == null || origin == null)
		{
			return null;
		}
		int x = mouse.getX() - origin.getX();
		int y = mouse.getY() - origin.getY();
		if (x < 0 || y < 0 || x >= items.getWidth() || y >= items.getHeight())
		{
			return null;
		}
		// A cell is the 36px item plus the gap after it, centred on the item.
		int column = Math.floorDiv(x + items.getScrollX() - section.x + (COLUMN_WIDTH - ITEM_WIDTH) / 2, COLUMN_WIDTH);
		int row = Math.floorDiv(y + items.getScrollY() - section.top + (ROW_HEIGHT - ITEM_HEIGHT) / 2, ROW_HEIGHT);
		return new int[]{row, column};
	}

	/** A dropped blank (or the selection, or a column) moves to the cell under the mouse. */
	private void blankDropped(Widget blank)
	{
		BlankMove move = blankMove(blank);
		hideZones();
		record("BLANK DRAG " + (move == null ? "outside the tab"
			: move.column ? "column " + move.fromColumn + " to " + move.toColumn
			: move.from.size() + " blanks " + move.from + " to " + move.to) + (move != null && !move.valid ? " (doesn't fit)" : ""));
		if (move != null && move.valid && move.moves())
		{
			int tab = move.section.tab;
			if (move.column)
			{
				addCodes(tab, null, Collections.singleton(move.toColumn));
				removeCodes(tab, code -> baseCode(code) == move.fromColumn);
			}
			else
			{
				Set<Integer> added = new HashSet<>();
				for (int c : move.to)
				{
					added.add(cellCode(GridFlow.rowOf(c), GridFlow.columnOf(c)));
				}
				Set<Integer> removed = new HashSet<>();
				for (int c : move.from)
				{
					removed.add(cellCode(GridFlow.rowOf(c), GridFlow.columnOf(c)));
				}
				removed.removeAll(added);
				// Added first: the tab's layout is found through its existing blanks.
				addCodes(tab, null, added);
				removeCodes(tab, code -> removed.contains(baseCode(code)));
				if (tab == selectedTab && selectedCells.containsAll(move.from))
				{
					// The selection moves with its blanks, so it can be nudged again.
					selectedCells.removeAll(move.from);
					selectedCells.addAll(move.to);
					selectAnchor = -1;
				}
			}
			saveLayouts();
		}
		bankSearch.layoutBank();
	}

	// Drop zones: while blanks are dragged, the cells they would land in are filled, light when
	// they fit and red when they don't. Our own rectangles over the items, reused every drag.
	private static final int ZONE_FILL = 0xffffff;
	private static final int ZONE_BAD_FILL = 0xd83a2a;
	private static final int ZONE_OPACITY = 170;
	private final List<Widget> zoneWidgets = new ArrayList<>();
	private boolean zonesShowing;

	private void showZones(BlankMove move)
	{
		Widget items = client.getWidget(InterfaceID.Bankmain.ITEMS);
		if (items == null)
		{
			return;
		}
		Section section = move.section;
		List<int[]> boxes = new ArrayList<>();
		if (move.column)
		{
			boxes.add(new int[]{section.x + move.toColumn * COLUMN_WIDTH, section.top, ITEM_WIDTH,
				Math.max(1, section.rows) * ROW_HEIGHT - (ROW_HEIGHT - ITEM_HEIGHT)});
		}
		else
		{
			for (int c : move.to)
			{
				boxes.add(new int[]{section.x + GridFlow.columnOf(c) * COLUMN_WIDTH, section.top + GridFlow.rowOf(c) * ROW_HEIGHT,
					ITEM_WIDTH, ITEM_HEIGHT});
			}
		}
		for (int i = 0; i < Math.max(boxes.size(), zoneWidgets.size()); i++)
		{
			if (i >= boxes.size())
			{
				zoneWidgets.get(i).setHidden(true);
				continue;
			}
			Widget zone = i < zoneWidgets.size() ? zoneWidgets.get(i) : null;
			if (zone == null || items.getChild(zone.getIndex()) != zone)
			{
				// No listener and no click mask, so it never takes the drop or the mouse.
				zone = items.createChild(WidgetType.RECTANGLE);
				zone.setFilled(true);
				if (i < zoneWidgets.size())
				{
					zoneWidgets.set(i, zone);
				}
				else
				{
					zoneWidgets.add(zone);
				}
			}
			int[] box = boxes.get(i);
			zone.setTextColor(move.valid ? ZONE_FILL : ZONE_BAD_FILL);
			zone.setOpacity(ZONE_OPACITY);
			zone.setOriginalX(box[0]);
			zone.setOriginalY(box[1]);
			zone.setOriginalWidth(box[2]);
			zone.setOriginalHeight(box[3]);
			zone.setHidden(false);
			zone.revalidate();
		}
		zonesShowing = true;
	}

	private void hideZones()
	{
		if (!zonesShowing)
		{
			return;
		}
		for (Widget zone : zoneWidgets)
		{
			zone.setHidden(true);
		}
		zonesShowing = false;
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
		if (event.getActionParam1() == InterfaceID.Bankmain.ITEMS && event.getOption().startsWith("Remove "))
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
		// The game's menus go one level deep, so the directions are listed side by side rather
		// than as Column > Before / After. Each entry is put at the bottom, so this reads top down
		// from the last one added: Before, After, Row above, Row below, Column before, Column
		// after, Block.
		Menu options = addBlank.createSubMenu();
		addOption(options, "Block " + bw + "x" + bh, section.tab, item, block(section, cell.row, cell.column, bw, bh));
		if (cell.column + 1 < layoutColumns)
		{
			addOption(options, "Column after", section.tab, item, Collections.singleton(cell.column + 1));
		}
		addOption(options, "Column before", section.tab, item, Collections.singleton(cell.column));
		addOption(options, "Row below", section.tab, item, block(section, cell.row + 1, 0, layoutColumns, 1));
		addOption(options, "Row above", section.tab, item, block(section, cell.row, 0, layoutColumns, 1));
		addOption(options, "After", section.tab, item, Collections.singleton(cellAfter(section, cell)));
		addOption(options, "Before", section.tab, item, Collections.singleton(cellCode(cell.row, cell.column)));
	}

	private void addOption(Menu menu, String option, int tab, Widget item, Set<Integer> codes)
	{
		menu.createMenuEntry(0)
			.setOption(option)
			.setType(MenuAction.RUNELITE)
			.onClick(e -> addAndRelayout(tab, item, codes));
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
		showGhostTooltip();
		placeQuestHelper();
		Widget over = null;
		BlankMove move = null;
		if (client.isDraggingWidget())
		{
			Widget dragged = client.getDraggedWidget();
			Widget target = client.getDraggedOnWidget();
			if (blankRefs.containsKey(dragged))
			{
				// A blank being moved: its drop zones say where it lands.
				move = blankMove(dragged);
			}
			else if (dragged != null && dragged != target && blankRefs.containsKey(target))
			{
				over = target;
			}
		}
		if (move != null)
		{
			showZones(move);
		}
		else
		{
			hideZones();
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
		boolean selected = isSelected(ref);
		blank.setFilled(selected);
		blank.setTextColor(selected ? SELECTED_FILL : BLANK_OUTLINE);
		blank.setOpacity(selected ? SELECTED_OPACITY : 0);
		if (ref != null && !ref.columnBlank)
		{
			blank.setAction(OP_SELECT - 1, selected ? "Deselect" : "Select");
			blank.setAction(OP_DESELECT_ALL - 1, selectedCells.isEmpty() ? null : "Deselect all");
			blank.setAction(OP_REMOVE_SELECTED - 1, selectedCells.isEmpty() ? null : "Remove selected");
		}
	}

	// Debug recorder: blank actions, drops and their results go to the client log (debug level,
	// so only with RuneLite's --debug) with a [BANKDBG] prefix, so a bad layout can be traced.
	private int[] pendingCheck;

	private void record(String message)
	{
		log.debug("[BANKDBG] {}", message);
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

	// Stored as "key:code,key:code" under the plugin's config group.
	private void loadLayouts()
	{
		layouts.clear();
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
		// With a tag open the bank asks Bank Tags which items to show, not the search text.
		if (!"bankSearchFilter".equals(event.getEventName()) || !config.fuzzySearch() || bankTags.getActiveTag() != null)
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

	/** A cell of the setup grid: a bank item, or a ghost of an item the player doesn't own. */
	private static final class SetupCell
	{
		final Widget widget;
		final int ghostItemId;
		final String tooltip;

		SetupCell(Widget widget, int ghostItemId, String tooltip)
		{
			this.widget = widget;
			this.ghostItemId = ghostItemId;
			this.tooltip = tooltip;
		}
	}

	/**
	 * Each slot has its own column, so the switch rows line up under the main setup. Ammo and
	 * spec weapons get rows of their own, so they never push the gear along.
	 */
	private static final List<String> SLOT_COLUMNS = List.of("head", "cape", "neck", "weapon", "body", "shield", "legs", "hands", "feet", "ring");

	// The setup grid of the last layout: rows of column -> cell. Null when no setup is shown.
	private List<Map<Integer, SetupCell>> setupGrid;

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
	 * noted in the window rather than shown in the bank), plans the switches, and builds the
	 * grid the bank shows. Returns the bank items shown.
	 */
	private Set<Integer> pickSetup(Setups.Setup setup, Widget[] children, java.util.function.Function<Widget, BankFilter.Info> info)
	{
		List<Owned> owned = new ArrayList<>();
		for (Widget child : children)
		{
			// Placeholders don't count: the item isn't there.
			if (child != null && !child.isSelfHidden() && !isOurs(child) && isItem(child) && child.getItemQuantity() > 0)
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
		java.util.function.Function<Owned, BankFilter.Info> ownedInfo = o -> o.widget != null ? info.apply(o.widget) : itemInfo(o.itemId, 1);
		java.util.function.Function<Owned, String> ownedName = o -> itemName(o.itemId);
		Setups.Result<Owned> result = Setups.pick(setup, owned, ownedName, ownedInfo);

		List<Setups.Setup> targets = filterWindow.activeSwitches();
		List<Setups.Result<Owned>> targetResults = new ArrayList<>();
		for (Setups.Setup target : targets)
		{
			targetResults.add(Setups.pick(target, owned, ownedName, ownedInfo));
		}
		List<Setups.Switch<Owned>> plans = Setups.switchItems(result, targetResults, targets, filterWindow.ways());

		List<String> ownedNames = new ArrayList<>();
		for (Owned o : owned)
		{
			ownedNames.add(itemName(o.itemId));
		}
		List<String> notes = new ArrayList<>();
		if (result.setUsed != null)
		{
			notes.add("Using your " + result.setUsed + " set.");
		}

		List<Map<Integer, SetupCell>> grid = new ArrayList<>();
		Map<Integer, SetupCell> ammoRow = new java.util.LinkedHashMap<>();
		Map<Integer, SetupCell> specRow = new java.util.LinkedHashMap<>();
		Set<Integer> shown = new HashSet<>();
		java.util.function.BiConsumer<Map<Integer, SetupCell>, Owned> addAmmo = (row, o) ->
		{
			if (o.widget != null && shown.add(o.widget.getIndex()))
			{
				ammoRow.put(ammoRow.size(), new SetupCell(o.widget, -1, null));
			}
		};

		// Main row
		Map<Integer, SetupCell> main = new HashMap<>();
		for (Map.Entry<String, Owned> pick : result.picks)
		{
			String slot = pick.getKey();
			Owned o = pick.getValue();
			String label = Character.toUpperCase(slot.charAt(0)) + slot.substring(1);
			if (slot.equals("spec"))
			{
				if (o.widget != null && shown.add(o.widget.getIndex()))
				{
					specRow.put(specRow.size(), new SetupCell(o.widget, -1, null));
				}
				continue;
			}
			if (o.widget == null)
			{
				notes.add(label + ": " + itemName(o.itemId) + " (on you)");
			}
			if (result.suggested.contains(slot))
			{
				notes.add(label + ": " + itemName(o.itemId) + " (nothing listed, best stats you own)");
			}
			if (slot.equals("ammo"))
			{
				addAmmo.accept(ammoRow, o);
			}
			else if (o.widget != null && shown.add(o.widget.getIndex()))
			{
				main.put(SLOT_COLUMNS.indexOf(slot), new SetupCell(o.widget, -1, null));
			}
		}
		for (String slot : result.missing)
		{
			SetupCell ghost = ghost(setup, slot, ownedNames, "you own nothing for this slot");
			if (slot.equals("ammo"))
			{
				if (ghost != null)
				{
					ammoRow.put(ammoRow.size(), ghost);
				}
			}
			else if (ghost != null)
			{
				main.put(SLOT_COLUMNS.indexOf(slot), ghost);
			}
		}
		grid.add(main);

		// Switch rows, each slot in its column; a shared switch slot this switch has nothing
		// better for gets a ghost of the best item for it.
		List<String> switchNotes = new ArrayList<>();
		for (int t = 0; t < targets.size(); t++)
		{
			Setups.Switch<Owned> plan = plans.get(t);
			Setups.Setup target = targets.get(t);
			Setups.Result<Owned> targetResult = targetResults.get(t);
			for (Map.Entry<String, Owned> kept : plan.keepWorn)
			{
				notes.add(Character.toUpperCase(kept.getKey().charAt(0)) + kept.getKey().substring(1) + ": "
					+ itemName(kept.getValue().itemId) + " (keep it worn: the main setup leaves that slot empty)");
				if (kept.getKey().equals("ammo"))
				{
					addAmmo.accept(ammoRow, kept.getValue());
				}
				else if (kept.getValue().widget != null && shown.add(kept.getValue().widget.getIndex()))
				{
					main.putIfAbsent(SLOT_COLUMNS.indexOf(kept.getKey()), new SetupCell(kept.getValue().widget, -1, null));
				}
			}
			// The switch's spec weapons too: a melee switch brings the BGS even under ranged.
			for (Map.Entry<String, Owned> pick : targetResult.picks)
			{
				Owned o = pick.getValue();
				if (pick.getKey().equals("spec") && o.widget != null && shown.add(o.widget.getIndex()))
				{
					specRow.put(specRow.size(), new SetupCell(o.widget, -1, null));
				}
			}
			Map<Integer, SetupCell> row = new HashMap<>();
			List<String> names = new ArrayList<>();
			Map<String, Owned> swaps = new HashMap<>();
			for (Map.Entry<String, Owned> swap : plan.swaps)
			{
				swaps.put(swap.getKey(), swap.getValue());
			}
			Map<String, Owned> targetSlots = Setups.bySlot(targetResult);
			for (String slot : plan.slots)
			{
				Owned o = swaps.get(slot);
				if (o != null)
				{
					names.add(itemName(o.itemId) + (o.widget == null ? " (on you)" : ""));
					if (slot.equals("ammo"))
					{
						addAmmo.accept(ammoRow, o);
					}
					else if (o.widget != null)
					{
						shown.add(o.widget.getIndex());
						row.put(SLOT_COLUMNS.indexOf(slot), new SetupCell(o.widget, -1, null));
					}
					continue;
				}
				if (slot.equals("shield") && targetResult.twoHanded || slot.equals("ammo"))
				{
					continue;
				}
				Owned current = targetSlots.get(slot);
				List<String> wanted = target.slots.getOrDefault(slot, List.of());
				boolean best = current != null && !wanted.isEmpty() && Setups.matchesEntry(wanted.get(0), itemName(current.itemId));
				if (!best)
				{
					SetupCell ghost = ghost(target, slot, ownedNames, current == null
						? "you own nothing for this slot" : "your " + itemName(current.itemId) + " is shared with the main setup");
					if (ghost != null)
					{
						row.put(SLOT_COLUMNS.indexOf(slot), ghost);
						names.add("(" + slot + ": nothing better owned)");
					}
				}
			}
			grid.add(row);
			switchNotes.add(target.name + " switch: " + (names.isEmpty() ? "nothing to swap" : String.join(", ", names)));
		}
		if (!ammoRow.isEmpty())
		{
			grid.add(ammoRow);
		}
		if (!specRow.isEmpty())
		{
			grid.add(specRow);
		}
		setupGrid = grid;

		for (String slot : result.missing)
		{
			notes.add(Character.toUpperCase(slot.charAt(0)) + slot.substring(1) + ": nothing suitable owned (faded in the bank)");
		}
		notes.addAll(upgradeNotes(setup, result));
		if (!switchNotes.isEmpty())
		{
			notes.add("Rows: main setup, each switch, then ammo and specs. Faded items: not owned, hover for options.");
		}
		notes.addAll(switchNotes);
		if (notes.isEmpty())
		{
			notes.add("Every slot is from the guide's list.");
		}
		filterWindow.setNotes(notes);
		return shown;
	}

	/**
	 * One line per slot of the main setup that could be better: the cheapest item from the
	 * guide's list that beats what's picked, with its GE price. Prices are per item, from
	 * RuneLite's GE data; a slot filled by the stat goal counts as owning nothing listed.
	 */
	private List<String> upgradeNotes(Setups.Setup setup, Setups.Result<Owned> result)
	{
		Map<String, Owned> picked = Setups.bySlot(result);
		List<String> lines = new ArrayList<>();
		for (String slot : Setups.SLOT_ORDER)
		{
			List<String> wanted = setup.slots.getOrDefault(slot, List.of());
			if (wanted.isEmpty() || slot.equals("shield") && result.twoHanded)
			{
				continue;
			}
			Owned o = picked.get(slot);
			String owned = o == null || result.suggested.contains(slot) ? null : itemName(o.itemId);
			Setups.Upgrade upgrade = Setups.cheapestUpgrade(wanted, owned, name ->
			{
				Integer id = itemIdFor(name);
				return id == null ? 0 : itemManager.getItemPrice(id);
			});
			if (upgrade != null)
			{
				lines.add(Character.toUpperCase(slot.charAt(0)) + slot.substring(1) + ": " + upgrade.name + " "
					+ BankFilter.shortNumber(upgrade.price) + (owned == null ? "" : " (beats your " + owned + ")"));
			}
		}
		if (!lines.isEmpty())
		{
			lines.add(0, "Cheapest upgrades on the GE:");
		}
		return lines;
	}

	/**
	 * A ghost of the best listed item for a slot, with every listed item (best first) in its
	 * tooltip, marking the ones owned. Null until the item's id is known (see itemIdFor).
	 */
	private SetupCell ghost(Setups.Setup setup, String slot, List<String> ownedNames, String why)
	{
		List<String> wanted = setup.slots.getOrDefault(slot, List.of());
		if (wanted.isEmpty())
		{
			return null;
		}
		Integer id = itemIdFor(Setups.names(wanted.get(0)).get(0));
		if (id == null)
		{
			return null;
		}
		StringBuilder tip = new StringBuilder("<col=ff9040>" + setup.name + " " + slot + "</col>: " + why + "</br>Best first:");
		for (String name : wanted)
		{
			boolean have = ownedNames.stream().anyMatch(n -> Setups.matchesEntry(name, n));
			tip.append("</br>").append(have ? "<col=00ff00>" + name + " (you have)</col>" : name);
		}
		return new SetupCell(null, id, tip.toString());
	}

	// Item ids by lower-case name, for ghosts. Built from the game's own item data a few
	// thousand items per tick, so it never stalls the client; no lookups outside the game.
	private final Map<String, Integer> itemIds = new HashMap<>();
	private int itemScanNext;
	private boolean itemScanDone;
	private boolean itemScanWanted;
	private static final int ITEM_SCAN_PER_TICK = 3000;

	private Integer itemIdFor(String name)
	{
		Integer id = itemIds.get(name.toLowerCase(java.util.Locale.ROOT));
		if (id == null && !itemScanDone)
		{
			itemScanWanted = true;
		}
		return id;
	}

	@Subscribe
	public void onClientTick(ClientTick event)
	{
		if (!itemScanWanted || itemScanDone)
		{
			return;
		}
		int end = Math.min(client.getItemCount(), itemScanNext + ITEM_SCAN_PER_TICK);
		for (int id = itemScanNext; id < end; id++)
		{
			ItemComposition item = client.getItemDefinition(id);
			// The real item, not its noted or placeholder copy.
			if (item == null || item.getNote() != -1 || item.getPlaceholderTemplateId() != -1 || item.getName() == null)
			{
				continue;
			}
			itemIds.putIfAbsent(item.getName().toLowerCase(java.util.Locale.ROOT), id);
		}
		itemScanNext = end;
		if (end >= client.getItemCount())
		{
			itemScanDone = true;
			if (filterWindow.activeSetup() != null)
			{
				bankSearch.layoutBank();
			}
		}
	}

	// Ghost widgets: faded copies of items the player doesn't own, shown in a setup's grid.
	private final List<Widget> ghostWidgets = new ArrayList<>();
	private final Map<Widget, String> ghostTips = new HashMap<>();
	private static final int GHOST_OPACITY = 170;

	private boolean isOurs(Widget w)
	{
		return blankRefs.containsKey(w) || ghostTips.containsKey(w) || ghostWidgets.contains(w) || zoneWidgets.contains(w);
	}

	private void placeGhost(Widget items, int index, SetupCell cell, int x, int y)
	{
		Widget ghost = index < ghostWidgets.size() ? ghostWidgets.get(index) : null;
		if (ghost == null || items.getChild(ghost.getIndex()) != ghost)
		{
			ghostTips.remove(ghost);
			ghost = items.createChild(WidgetType.GRAPHIC);
			if (index < ghostWidgets.size())
			{
				ghostWidgets.set(index, ghost);
			}
			else
			{
				ghostWidgets.add(ghost);
			}
		}
		ghostTips.put(ghost, cell.tooltip);
		ghost.setItemId(cell.ghostItemId);
		ghost.setItemQuantity(1);
		ghost.setItemQuantityMode(ItemQuantityMode.NEVER);
		ghost.setOpacity(GHOST_OPACITY);
		ghost.setOriginalX(x);
		ghost.setOriginalY(y);
		ghost.setOriginalWidth(36);
		ghost.setOriginalHeight(32);
		ghost.setHidden(false);
		ghost.revalidate();
	}

	private void showGhostTooltip()
	{
		net.runelite.api.Point mouse = client.getMouseCanvasPosition();
		for (Map.Entry<Widget, String> ghost : ghostTips.entrySet())
		{
			Widget w = ghost.getKey();
			if (!w.isHidden() && w.getBounds() != null && w.getBounds().contains(mouse.getX(), mouse.getY()))
			{
				tooltipManager.add(new Tooltip(ghost.getValue()));
				return;
			}
		}
	}

	// Bank items per variant group (see ItemVariationMapping), for the duplicates filter.
	private final Map<Integer, Integer> variantCounts = new HashMap<>();

	/**
	 * Counts, across the whole bank, how many different items share each variant group. A
	 * placeholder isn't counted: that version isn't there any more.
	 */
	private void countVariants()
	{
		variantCounts.clear();
		ItemContainer bank = client.getItemContainer(InventoryID.BANK);
		if (bank == null)
		{
			return;
		}
		Set<Integer> seen = new HashSet<>();
		for (Item item : bank.getItems())
		{
			if (item.getId() <= 0 || item.getQuantity() <= 0)
			{
				continue;
			}
			int id = itemManager.canonicalize(item.getId());
			if (seen.add(id))
			{
				variantCounts.merge(ItemVariationMapping.map(id), 1, Integer::sum);
			}
		}
	}

	/** What the filter window needs to know about a bank item. */
	/** Asks for a name, then saves what the filter or setup shows as a new Bank Tags tab. */
	private void askTagTabName()
	{
		List<Integer> items = shownItems;
		if (items.isEmpty())
		{
			chat("Nothing to save: turn on a filter or pick a setup that shows items first.");
			return;
		}
		Setups.Setup setup = filterWindow.activeSetup();
		chatboxPanelManager.openTextInput("Name the new tag tab (" + items.size() + " items)")
			.value(setup != null ? setup.group + " " + setup.name : "filtered")
			.onDone((java.util.function.Consumer<String>) name -> clientThread.invoke(() -> saveTagTab(name, items)))
			.build();
	}

	/** Tags the items and adds the tab, unless a tab of that name exists (never merges into it). */
	void saveTagTab(String name, List<Integer> items)
	{
		String tag = Text.standardize(name == null ? "" : name);
		if (tag.isEmpty())
		{
			return;
		}
		if (tabManager.find(tag) != null || !tagManager.getItemsForTag(tag).isEmpty())
		{
			chat("A tag called \"" + tag + "\" already exists: pick another name.");
			return;
		}
		for (int id : items)
		{
			tagManager.addTag(itemManager.canonicalize(id), tag, false);
		}
		TagTab tab = new TagTab();
		tab.setTag(tag);
		tab.setIconItemId(itemManager.canonicalize(items.get(0)));
		tabManager.add(tab);
		tabManager.save();
		chat("Saved " + items.size() + " items as the tag tab \"" + tag + "\". It shows at the end of your tag tabs (reopen the bank if it isn't there yet).");
	}

	private void chat(String message)
	{
		clientThread.invoke(() -> client.addChatMessage(ChatMessageType.GAMEMESSAGE, "", message, null));
	}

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
		info.highAlch = item.getHaPrice();
		info.quantity = quantity;
		info.variantGroup = ItemVariationMapping.map(id);
		info.variants = variantCounts.getOrDefault(info.variantGroup, 0);
		info.storedAt = storage == null ? null : storage.placeFor(item.getName());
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
	/**
	 * The GE highlight's tint for a bank item: true if it can be sold on the GE, false if not,
	 * null when the highlight is off. It only colours items, so it works in tag tabs too.
	 */
	Boolean geSellable(Widget item)
	{
		if (!filterWindow.filter().geHighlight || item == null || item.getParentId() != InterfaceID.Bankmain.ITEMS || !isItem(item) || isOurs(item))
		{
			return null;
		}
		return itemManager.getItemComposition(itemManager.canonicalize(item.getItemId())).isTradeable();
	}

	String statLabel(Widget item)
	{
		BankFilter filter = filterWindow.filter();
		if (tagView == TagView.HANDS_OFF || filterWindow.activeSetup() != null || !filter.hasLabels() || item == null || item.getParentId() != InterfaceID.Bankmain.ITEMS || !isItem(item))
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
