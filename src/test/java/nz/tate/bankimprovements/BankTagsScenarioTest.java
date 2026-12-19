package nz.tate.bankimprovements;

import com.banktaglayouts.BankTagLayoutsPlugin;
import com.google.gson.Gson;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
import net.runelite.api.Client;
import net.runelite.api.Item;
import net.runelite.api.ItemComposition;
import net.runelite.api.ItemContainer;
import net.runelite.api.Menu;
import net.runelite.api.MenuEntry;
import net.runelite.api.ScriptID;
import net.runelite.api.events.MenuEntryAdded;
import net.runelite.api.events.ScriptCallbackEvent;
import net.runelite.api.events.ScriptPostFired;
import net.runelite.api.events.ScriptPreFired;
import net.runelite.api.events.WidgetDrag;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.gameval.VarClientID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.api.widgets.Widget;
import net.runelite.api.widgets.WidgetType;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.game.ItemManager;
import net.runelite.client.game.SpriteManager;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginManager;
import net.runelite.client.plugins.bank.BankSearch;
import net.runelite.client.plugins.banktags.BankTagsService;
import net.runelite.client.plugins.banktags.TagManager;
import net.runelite.client.plugins.banktags.tabs.TabManager;
import net.runelite.client.plugins.banktags.tabs.TagTab;
import net.runelite.client.plugins.banktags.tabs.Layout;
import net.runelite.client.ui.overlay.tooltip.TooltipManager;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The plugin against a simulated bank, with RuneLite's Bank Tags and the hub's Bank Tag Layouts
 * acting on it the way their sources do. Each "build" runs the plugin's pre-build hook, then
 * what the game and Bank Tags do inside the bank's build script, then the plugin's post-build
 * hook, then (when on) the hub plugin, which runs after every other plugin.
 *
 * The bank: 30 items (ids 1000 + slot). Tab 1 holds slots 0-19, slots 20-29 are untabbed. A
 * saved blank sits in tab 1 at row 1, column 2.
 */
public class BankTagsScenarioTest
{
	private static final int SLOTS = 30;
	private static final int TAB1 = 20;
	private static final int FIRST_X = 51;
	private static final int COL = 48;
	private static final int ROW = 36;
	// Blank cell code (row + 1) * 64 + column, keyed by tab 1's first item.
	private static final String SAVED_BLANK = ((1000 << 1) + ":" + (2 * 64 + 2));

	private Client client;
	private BankTagsService bankTags;
	private PluginManager pluginManager;
	private BankImprovementsConfig config;
	private FilterWindow filterWindow;
	private BankImprovementsPlugin plugin;
	private final Map<Integer, Widget> widgets = new HashMap<>();
	private Widget items;
	private Widget title;
	private final Plugin hubPlugin = new BankTagLayoutsPlugin();
	private boolean hubOn;
	private boolean wide = true;
	private int currentTab = 1;
	private String activeTag;
	private Layout activeLayout;
	private String search = "";
	private final AtomicInteger menusAdded = new AtomicInteger();
	private int[] intStack = new int[8];
	private Object[] objectStack = new Object[4];
	// Bank Tags' tag tab list: the item container child index it starts at, fixed the first time.
	private int tagTabFirstChildIdx = -1;
	// Items with real names; the rest are "Item <id>". 1003 and 1007 can go to the leprechaun.
	private static final Map<Integer, String> NAMES = Map.of(1005, "Ghommal's hilt 1", 1003, "Rake", 1007, "Watering can(8)");
	private TagManager tagManager;
	private TabManager tabManager;

	@Before
	public void setUp() throws Exception
	{
		client = mock(Client.class);
		bankTags = mock(BankTagsService.class);
		pluginManager = mock(PluginManager.class);
		config = mock(BankImprovementsConfig.class);
		ItemManager itemManager = mock(ItemManager.class);
		ConfigManager configManager = mock(ConfigManager.class);

		when(config.wideBank()).thenAnswer(a -> wide);
		when(config.extraColumns()).thenReturn(4);
		when(config.fuzzySearch()).thenReturn(true);
		when(config.blockWidth()).thenReturn(3);
		when(config.blockHeight()).thenReturn(5);
		when(configManager.getConfiguration(BankImprovementsConfig.GROUP, "blankLayouts")).thenReturn(SAVED_BLANK);

		when(bankTags.getActiveTag()).thenAnswer(a -> activeTag);
		when(bankTags.getActiveLayout()).thenAnswer(a -> activeLayout);
		when(pluginManager.getPlugins()).thenReturn(List.of(hubPlugin));
		when(pluginManager.isPluginActive(hubPlugin)).thenAnswer(a -> hubOn);

		when(itemManager.canonicalize(anyInt())).thenAnswer(a -> a.getArgument(0));
		when(itemManager.getItemPrice(anyInt())).thenAnswer(a -> (int) a.getArgument(0) % 2 == 0 ? 500L : 0L);
		when(itemManager.getItemComposition(anyInt())).thenAnswer(a ->
		{
			int id = a.getArgument(0);
			ItemComposition c = mock(ItemComposition.class);
			when(c.getName()).thenReturn(NAMES.getOrDefault(id, "Item " + id));
			when(c.getPlaceholderTemplateId()).thenReturn(-1);
			when(c.getNote()).thenReturn(-1);
			// Even slots can be sold on the GE; slot n alchs for 100 * n over a GE price of 500.
			when(c.isTradeable()).thenReturn(id % 2 == 0);
			when(c.getHaPrice()).thenReturn(100 * (id - 1000));
			return c;
		});

		Item[] bank = new Item[SLOTS];
		for (int i = 0; i < SLOTS; i++)
		{
			bank[i] = new Item(1000 + i, 1);
		}
		ItemContainer container = mock(ItemContainer.class);
		when(container.getItems()).thenReturn(bank);
		when(client.getItemContainer(InventoryID.BANK)).thenReturn(container);
		when(client.getVarbitValue(anyInt())).thenAnswer(a ->
		{
			int varbit = a.getArgument(0);
			if (varbit == VarbitID.BANK_CURRENTTAB)
			{
				return currentTab;
			}
			return varbit == VarbitID.BANK_TAB_1 ? TAB1 : 0;
		});
		when(client.getVarcStrValue(VarClientID.MESLAYERINPUT)).thenAnswer(a -> search);
		when(client.getViewportWidth()).thenReturn(1600);
		when(client.getWidget(anyInt())).thenAnswer(a -> widgets.get((Integer) a.getArgument(0)));
		when(client.getMenu()).thenAnswer(a ->
		{
			menusAdded.incrementAndGet();
			return mock(Menu.class, RETURNS_DEEP_STUBS);
		});
		when(client.getIntStack()).thenAnswer(a -> intStack);
		when(client.getIntStackSize()).thenAnswer(a -> intStack.length);
		when(client.getObjectStack()).thenAnswer(a -> objectStack);
		when(client.getObjectStackSize()).thenAnswer(a -> objectStack.length);

		buildInterface();

		filterWindow = new FilterWindow(client, mock(SpriteManager.class), mock(TooltipManager.class));
		plugin = new BankImprovementsPlugin();
		inject("client", client);
		inject("clientThread", mock(ClientThread.class));
		inject("config", config);
		inject("itemManager", itemManager);
		inject("configManager", configManager);
		inject("bankTags", bankTags);
		inject("pluginManager", pluginManager);
		inject("bankSearch", mock(BankSearch.class));
		inject("filterWindow", filterWindow);
		inject("storage", Storage.load(new Gson()));
		tagManager = mock(TagManager.class);
		tabManager = mock(TabManager.class);
		inject("tagManager", tagManager);
		inject("tabManager", tabManager);
		Method load = BankImprovementsPlugin.class.getDeclaredMethod("loadLayouts");
		load.setAccessible(true);
		load.invoke(plugin);
	}

	private void inject(String field, Object value) throws Exception
	{
		Field f = BankImprovementsPlugin.class.getDeclaredField(field);
		f.setAccessible(true);
		f.set(plugin, value);
	}

	@SuppressWarnings("unchecked")
	private <T> T field(String name) throws Exception
	{
		Field f = BankImprovementsPlugin.class.getDeclaredField(name);
		f.setAccessible(true);
		return (T) f.get(plugin);
	}

	private void buildInterface()
	{
		Widget modal = FakeWidget.create(0x00a40010, WidgetType.LAYER, null, -1);
		modal.setOriginalWidth(512);
		Widget root = FakeWidget.create(InterfaceID.Bankmain.INFINITE, WidgetType.LAYER, modal, -1);
		Widget universe = FakeWidget.create(InterfaceID.Bankmain.UNIVERSE, WidgetType.LAYER, root, -1);
		title = FakeWidget.create(InterfaceID.Bankmain.TITLE, WidgetType.TEXT, universe, -1);
		items = FakeWidget.create(InterfaceID.Bankmain.ITEMS, WidgetType.LAYER, universe, -1);
		items.setOriginalHeight(300);
		for (int id : new int[]{InterfaceID.Bankmain.TABS, InterfaceID.Bankmain.TABS_LINE0})
		{
			widgets.put(id, FakeWidget.create(id, WidgetType.LAYER, universe, -1));
		}
		widgets.put(InterfaceID.Bankmain.UNIVERSE, universe);
		widgets.put(InterfaceID.Bankmain.TITLE, title);
		widgets.put(InterfaceID.Bankmain.ITEMS, items);
		widgets.put(InterfaceID.Bankmain.INFINITE, root);
		for (int slot = 0; slot < SLOTS; slot++)
		{
			Widget w = FakeWidget.addChild(items, WidgetType.GRAPHIC);
			w.setItemId(1000 + slot);
			w.setItemQuantity(1);
			w.setOriginalWidth(36);
			w.setOriginalHeight(32);
			w.setHidden(true);
		}
	}

	// ---- What the game and the other plugins do during a bank build ----

	private void prepareBuild()
	{
		plugin.onScriptPreFired(new ScriptPreFired(ScriptID.BANKMAIN_BUILD));
	}

	private void finishBuild()
	{
		plugin.onScriptPostFired(new ScriptPostFired(ScriptID.BANKMAIN_BUILD));
	}

	/** The game drawing a set of bank slots in its own 8 columns, the rest hidden. */
	private void gameDraws(List<Integer> slots)
	{
		for (int slot = 0; slot < SLOTS; slot++)
		{
			items.getChild(slot).setHidden(true);
		}
		for (int i = 0; i < slots.size(); i++)
		{
			Widget w = items.getChild(slots.get(i));
			w.setHidden(false);
			w.setOriginalX(FIRST_X + (i % 8) * COL);
			w.setOriginalY((i / 8) * ROW);
		}
		// Bank Tags, on every build: its tag icons (from the first icon to the first missing
		// child) are hidden unless the list of tag tabs is open.
		if (tagTabFirstChildIdx != -1)
		{
			Widget w;
			int idx = tagTabFirstChildIdx;
			while ((w = items.getChild(idx++)) != null)
			{
				w.setHidden(true);
			}
		}
	}

	private static List<Integer> range(int from, int to)
	{
		List<Integer> list = new ArrayList<>();
		for (int i = from; i < to; i++)
		{
			list.add(i);
		}
		return list;
	}

	/** The bank on one of its own tabs. */
	private void showTab(int tab)
	{
		activeTag = null;
		activeLayout = null;
		currentTab = tab;
		prepareBuild();
		title.setText("Tab " + tab);
		gameDraws(tab == 1 ? range(0, TAB1) : tab == 0 ? range(0, SLOTS) : List.of());
		finishBuild();
	}

	/** Bank search results ("Showing items: ..."). */
	private void showSearch(String text, List<Integer> matches)
	{
		activeTag = null;
		activeLayout = null;
		currentTab = 0;
		search = text;
		prepareBuild();
		title.setText("Showing items: " + text);
		gameDraws(matches);
		finishBuild();
		search = "";
	}

	/** A tag tab with no layout: the bank's single-tab view of the tagged items. */
	private void showPlainTag(String tag, List<Integer> slots)
	{
		activeTag = tag;
		activeLayout = null;
		currentTab = 0;
		prepareBuild();
		title.setText("Tag tab <col=ff0000>" + tag + "</col>");
		gameDraws(slots);
		finishBuild();
		if (hubOn && !tag.startsWith("_invsetup_"))
		{
			hubLaysOut(slots);
		}
	}

	/**
	 * A tag tab with a core Bank Tags layout. Bank Tags hides every item, then shows the laid out
	 * ones at their cells in 8 columns, gaps included, during the build.
	 */
	private Map<Integer, int[]> showLayoutTag(String tag, Map<Integer, Integer> slotToCell)
	{
		activeTag = tag;
		activeLayout = mock(Layout.class);
		currentTab = 0;
		prepareBuild();
		title.setText("Tag tab <col=ff0000>" + tag + "</col>");
		gameDraws(new ArrayList<>(slotToCell.keySet()));
		for (int slot = 0; slot < SLOTS; slot++)
		{
			items.getChild(slot).setHidden(true);
		}
		Map<Integer, int[]> placed = new LinkedHashMap<>();
		slotToCell.forEach((slot, cell) ->
		{
			Widget w = items.getChild(slot);
			w.setHidden(false);
			w.setOriginalX(FIRST_X + (cell % 8) * COL);
			w.setOriginalY((cell / 8) * ROW);
			placed.put(slot, new int[]{w.getOriginalX(), w.getOriginalY()});
		});
		finishBuild();
		return placed;
	}

	/** Bank Tags' list of tag tabs: every item hidden, one icon per tag after the items. */
	private List<Widget> showTagTabList(int tags)
	{
		activeTag = "tagtabs";
		activeLayout = null;
		currentTab = 0;
		prepareBuild();
		title.setText("Tag tab tab");
		for (Widget w : items.getChildren())
		{
			w.setHidden(true);
		}
		if (tagTabFirstChildIdx == -1)
		{
			tagTabFirstChildIdx = items.getChildren().length;
		}
		List<Widget> icons = new ArrayList<>();
		int idx = tagTabFirstChildIdx;
		for (int t = 0; t < tags; t++)
		{
			Widget icon = items.getChild(idx++);
			if (icon == null)
			{
				icon = items.createChild(-1, WidgetType.GRAPHIC);
				icon.setOriginalWidth(36);
				icon.setOriginalHeight(32);
			}
			icon.setHidden(false);
			icon.setOriginalX(FIRST_X + (t % 8) * COL);
			icon.setOriginalY((t / 8) * ROW);
			icon.setName("tag " + t);
			icon.setItemId(2000 + t);
			icon.setItemQuantity(-1);
			icons.add(icon);
		}
		finishBuild();
		return icons;
	}

	/** The hub plugin: after everyone else, the shown items go to its own 8-column cells. */
	private void hubLaysOut(List<Integer> slots)
	{
		for (int i = 0; i < slots.size(); i++)
		{
			Widget w = items.getChild(slots.get(i));
			w.setOriginalX(FIRST_X + ((i * 3) % 8) * COL);
			w.setOriginalY((i * 3 / 8) * ROW);
		}
	}

	// ---- Reading the result ----

	private Map<Integer, int[]> itemPositions()
	{
		Map<Integer, int[]> out = new LinkedHashMap<>();
		for (int slot = 0; slot < SLOTS; slot++)
		{
			Widget w = items.getChild(slot);
			out.put(slot, new int[]{w.getOriginalX(), w.getOriginalY(), w.isSelfHidden() ? 1 : 0});
		}
		return out;
	}

	private void assertSamePositions(Map<Integer, int[]> before, Map<Integer, int[]> after)
	{
		for (int slot : before.keySet())
		{
			assertTrue("slot " + slot + " moved: " + Arrays.toString(before.get(slot)) + " -> " + Arrays.toString(after.get(slot)),
				Arrays.equals(before.get(slot), after.get(slot)));
		}
	}

	/** This plugin's own widgets (blanks and ghosts) that are showing. */
	private List<Widget> oursShowing() throws Exception
	{
		List<Widget> out = new ArrayList<>();
		List<Widget> blanks = field("blankWidgets");
		List<Widget> ghosts = field("ghostWidgets");
		for (Widget w : blanks)
		{
			if (!w.isSelfHidden())
			{
				out.add(w);
			}
		}
		for (Widget w : ghosts)
		{
			if (!w.isSelfHidden())
			{
				out.add(w);
			}
		}
		return out;
	}

	/** Where tab 1's items and its blank should be: reading order, skipping cell (1, 2). */
	private void assertTab1Flow(int columns) throws Exception
	{
		int cell = 0;
		for (int slot = 0; slot < TAB1; slot++)
		{
			if (cell == columns + 2)
			{
				cell++;
			}
			Widget w = items.getChild(slot);
			assertFalse("slot " + slot + " hidden", w.isSelfHidden());
			assertEquals("slot " + slot + " x", FIRST_X + (cell % columns) * COL, w.getOriginalX());
			assertEquals("slot " + slot + " y", (cell / columns) * ROW, w.getOriginalY());
			cell++;
		}
		List<Widget> ours = oursShowing();
		assertEquals("one blank showing", 1, ours.size());
		assertEquals(FIRST_X + 2 * COL, ours.get(0).getOriginalX());
		assertEquals(ROW, ours.get(0).getOriginalY());
		assertEquals(WidgetType.RECTANGLE, ours.get(0).getType());
	}

	/** Tagged items laid out in reading order across {@code columns}, no blanks. */
	private void assertFlow(List<Integer> slots, int columns) throws Exception
	{
		for (int i = 0; i < slots.size(); i++)
		{
			Widget w = items.getChild(slots.get(i));
			assertFalse(w.isSelfHidden());
			assertEquals("slot " + slots.get(i) + " x", FIRST_X + (i % columns) * COL, w.getOriginalX());
			assertEquals("slot " + slots.get(i) + " y", (i / columns) * ROW, w.getOriginalY());
		}
		assertTrue("no blanks in a tag tab", oursShowing().isEmpty());
	}

	private boolean addBlankOfferedFor(int slot)
	{
		MenuEntry entry = mock(MenuEntry.class);
		when(entry.getOption()).thenReturn("Examine");
		when(entry.getParam1()).thenReturn(InterfaceID.Bankmain.ITEMS);
		when(entry.getParam0()).thenReturn(slot);
		when(entry.getTarget()).thenReturn("Item");
		int before = menusAdded.get();
		plugin.onMenuEntryAdded(new MenuEntryAdded(entry));
		return menusAdded.get() > before;
	}

	private int columns()
	{
		return wide ? 12 : 8;
	}

	private static Map<Integer, Integer> coreLayout()
	{
		Map<Integer, Integer> m = new LinkedHashMap<>();
		// Gaps on purpose: 0, 3, 9, 17 and 30 are what a player arranged.
		m.put(0, 0);
		m.put(4, 3);
		m.put(7, 9);
		m.put(21, 17);
		m.put(25, 30);
		return m;
	}

	// ---- Scenarios ----

	@Test
	public void ownTabStillGetsWideBankAndBlanks() throws Exception
	{
		showTab(1);
		assertTab1Flow(12);
		assertTrue(addBlankOfferedFor(3));
	}

	@Test
	public void ownTabNarrowKeepsBlanks() throws Exception
	{
		wide = false;
		showTab(1);
		assertTab1Flow(8);
	}

	@Test
	public void coreLayoutIsLeftExactlyAsBankTagsPlacedIt() throws Exception
	{
		for (boolean w : new boolean[]{true, false})
		{
			wide = w;
			showTab(1);
			Map<Integer, int[]> placed = showLayoutTag("pvm", coreLayout());
			Map<Integer, int[]> after = itemPositions();
			for (Map.Entry<Integer, int[]> e : placed.entrySet())
			{
				int[] p = after.get(e.getKey());
				assertEquals(e.getValue()[0], p[0]);
				assertEquals(e.getValue()[1], p[1]);
				assertEquals(0, p[2]);
			}
			for (int slot = 0; slot < SLOTS; slot++)
			{
				if (!placed.containsKey(slot))
				{
					assertEquals("slot " + slot + " stays hidden", 1, after.get(slot)[2]);
				}
			}
			assertTrue(oursShowing().isEmpty());
			assertFalse(addBlankOfferedFor(0));
			assertFalse(addBlankOfferedFor(4));
		}
	}

	@Test
	public void coreLayoutSurvivesRepeatedRebuildsAndResizes() throws Exception
	{
		Map<Integer, int[]> first = null;
		for (int i = 0; i < 25; i++)
		{
			showLayoutTag("pvm", coreLayout());
			plugin.onScriptPostFired(new ScriptPostFired(ScriptID.BANKMAIN_SIZE_CHECK));
			Map<Integer, int[]> now = itemPositions();
			if (first != null)
			{
				assertSamePositions(first, now);
			}
			first = now;
		}
	}

	@Test
	public void blanksComeBackAfterLeavingALayout() throws Exception
	{
		showTab(1);
		assertTab1Flow(12);
		showLayoutTag("pvm", coreLayout());
		assertTrue(oursShowing().isEmpty());
		showTab(1);
		assertTab1Flow(12);
		assertTrue(addBlankOfferedFor(5));
	}

	@Test
	public void tagTabListIsLeftAlone() throws Exception
	{
		showTab(1);
		List<Widget> icons = showTagTabList(5);
		for (int t = 0; t < icons.size(); t++)
		{
			Widget icon = icons.get(t);
			assertFalse(icon.isSelfHidden());
			assertEquals(FIRST_X + (t % 8) * COL, icon.getOriginalX());
			assertEquals(2000 + t, icon.getItemId());
			assertEquals(WidgetType.GRAPHIC, icon.getType());
		}
		for (int slot = 0; slot < SLOTS; slot++)
		{
			assertTrue(items.getChild(slot).isSelfHidden());
		}
		assertTrue(oursShowing().isEmpty());
	}

	/**
	 * Bank Tags fixes where its tag icons start the first time the list opens. A blank made
	 * after that sits where a later icon goes; when the list grows, Bank Tags takes it.
	 */
	@Test
	public void blankTakenOverByATagIconIsHandedOver() throws Exception
	{
		showTagTabList(1);
		showTab(1);
		List<Widget> blanks = field("blankWidgets");
		Widget blank = blanks.get(0);
		assertEquals(tagTabFirstChildIdx + 1, blank.getIndex());

		List<Widget> icons = showTagTabList(3);
		assertTrue("the blank became the second icon", icons.get(1) == blank);
		assertEquals(WidgetType.GRAPHIC, blank.getType());
		assertEquals(2001, blank.getItemId());
		assertFalse(blank.isSelfHidden());
		assertEquals(FIRST_X + COL, blank.getOriginalX());
		Map<Widget, ?> refs = field("blankRefs");
		assertFalse(refs.containsKey(blank));
		assertFalse(((List<Widget>) field("blankWidgets")).contains(blank));

		// Back on the tab a fresh blank is made; the icon is never touched again.
		showTab(1);
		assertTab1Flow(12);
		Widget fresh = ((List<Widget>) field("blankWidgets")).get(0);
		assertNotSame(blank, fresh);
		icons = showTagTabList(3);
		assertTrue(icons.get(1) == blank);
		assertEquals(2001, blank.getItemId());
		assertTrue(oursShowing().isEmpty());
	}

	@Test
	public void plainTagFlowsIntoTheWideBankWithoutBlanks() throws Exception
	{
		List<Integer> tagged = List.of(0, 1, 2, 5, 8, 13, 19, 22, 23, 27);
		for (boolean w : new boolean[]{true, false})
		{
			wide = w;
			showPlainTag("pvm", tagged);
			assertFlow(tagged, columns());
			assertFalse(addBlankOfferedFor(0));
		}
	}

	@Test
	public void plainTagWhileOnTab1StillHasNoBlanks() throws Exception
	{
		// Some setups leave the bank's current tab set while a tag is open.
		List<Integer> tagged = range(0, TAB1);
		activeTag = "pvm";
		currentTab = 1;
		prepareBuild();
		title.setText("Tag tab <col=ff0000>pvm</col>");
		gameDraws(tagged);
		finishBuild();
		assertFlow(tagged, 12);
		assertFalse(addBlankOfferedFor(3));
	}

	@Test
	public void hubPluginLaysOutEveryTagTab() throws Exception
	{
		hubOn = true;
		List<Integer> tagged = List.of(0, 1, 2, 5, 8, 13);
		activeTag = "pvm";
		prepareBuild();
		title.setText("Tag tab <col=ff0000>pvm</col>");
		gameDraws(tagged);
		Map<Integer, int[]> built = itemPositions();
		finishBuild();
		assertSamePositions(built, itemPositions());
		assertTrue(oursShowing().isEmpty());
		hubLaysOut(tagged);
		Map<Integer, int[]> hub = itemPositions();
		plugin.onScriptPostFired(new ScriptPostFired(ScriptID.BANKMAIN_SIZE_CHECK));
		assertSamePositions(hub, itemPositions());
		assertFalse(addBlankOfferedFor(0));
	}

	@Test
	public void hubPluginOffMeansPlainTagsFlowAgain() throws Exception
	{
		List<Integer> tagged = List.of(3, 4, 9, 11, 12, 14, 15, 16, 17, 18, 20, 21, 24);
		hubOn = true;
		showPlainTag("pvm", tagged);
		hubOn = false;
		showPlainTag("pvm", tagged);
		assertFlow(tagged, 12);
	}

	@Test
	public void inventorySetupsTagFlowsEvenWithTheHubPlugin() throws Exception
	{
		hubOn = true;
		List<Integer> tagged = List.of(1, 2, 3, 10, 26);
		showPlainTag("_invsetup_Vorkath", tagged);
		assertFlow(tagged, 12);
	}

	@Test
	public void inventorySetupsWithItsOwnLayoutIsLeftAlone() throws Exception
	{
		Map<Integer, int[]> placed = showLayoutTag("_invsetup_Vorkath", coreLayout());
		Map<Integer, int[]> after = itemPositions();
		placed.forEach((slot, p) ->
		{
			assertEquals(p[0], after.get(slot)[0]);
			assertEquals(p[1], after.get(slot)[1]);
		});
	}

	@Test
	public void filtersPauseInALayoutAndComeBackAfter() throws Exception
	{
		filterWindow.setOpen(true);
		// Weapons only: none of the test items are equipment, so the filter hides them all.
		filterWindow.filter().slots.add(3);
		Map<Integer, int[]> placed = showLayoutTag("pvm", coreLayout());
		Map<Integer, int[]> after = itemPositions();
		placed.forEach((slot, p) -> assertEquals("slot " + slot + " still shown", 0, after.get(slot)[2]));
		assertTrue(isPaused());

		showTab(1);
		assertFalse(isPaused());
		for (int slot = 0; slot < TAB1; slot++)
		{
			assertTrue("filtered out: " + slot, items.getChild(slot).isSelfHidden());
		}
		filterWindow.filter().clear();
		showTab(1);
		assertTab1Flow(12);
	}

	@Test
	public void statLabelsAreOffInALayout() throws Exception
	{
		filterWindow.filter().weights.put(BankFilter.Stat.values()[0], 1);
		showLayoutTag("pvm", coreLayout());
		assertNull(plugin.statLabel(items.getChild(0)));
	}

	private boolean isPaused() throws Exception
	{
		Field f = FilterWindow.class.getDeclaredField("paused");
		f.setAccessible(true);
		return (Boolean) f.get(filterWindow);
	}

	@Test
	public void droppingOnAStaleBlankInALayoutDoesNothing() throws Exception
	{
		showTab(1);
		Widget blank = oursShowing().get(0);
		showLayoutTag("pvm", coreLayout());
		when(client.getMouseCurrentButton()).thenReturn(0);
		when(client.getDraggedWidget()).thenReturn(items.getChild(0));
		when(client.getDraggedOnWidget()).thenReturn(blank);
		plugin.onWidgetDrag(new WidgetDrag());
		verify(client, never()).setDraggedOnWidget(any());
	}

	@Test
	public void fuzzySearchStaysOutOfTagTabs()
	{
		intStack = new int[]{0, 0, 1005};
		objectStack = new Object[]{"gom"};
		ScriptCallbackEvent event = new ScriptCallbackEvent();
		event.setEventName("bankSearchFilter");

		activeTag = "pvm";
		plugin.onScriptCallbackEvent(event);
		assertEquals("tag tab: Bank Tags decides", 0, intStack[1]);

		activeTag = "tagtabs";
		plugin.onScriptCallbackEvent(event);
		assertEquals(0, intStack[1]);

		activeTag = null;
		plugin.onScriptCallbackEvent(event);
		assertEquals("plain bank: fuzzy match", 1, intStack[1]);
	}

	@Test
	public void tagSearchesAreNeverFuzzy()
	{
		intStack = new int[]{0, 0, 1005};
		objectStack = new Object[]{"tag:gom"};
		ScriptCallbackEvent event = new ScriptCallbackEvent();
		event.setEventName("bankSearchFilter");
		plugin.onScriptCallbackEvent(event);
		assertEquals(0, intStack[1]);
	}

	@Test
	public void searchResultsHaveNoBlankOptions() throws Exception
	{
		showSearch("item", range(0, 12));
		assertTrue(oursShowing().isEmpty());
		assertFalse(addBlankOfferedFor(0));
	}

	@Test
	public void viewAllWithoutSeparatorsHasNoBlanks() throws Exception
	{
		showTab(0);
		assertTrue(oursShowing().isEmpty());
		assertFalse(addBlankOfferedFor(0));
		for (int slot = 0; slot < SLOTS; slot++)
		{
			assertEquals(FIRST_X + (slot % 12) * COL, items.getChild(slot).getOriginalX());
		}
	}

	@Test
	public void wideToggleWhileInALayoutMovesNothing() throws Exception
	{
		showLayoutTag("pvm", coreLayout());
		Map<Integer, int[]> before = itemPositions();
		for (int i = 0; i < 6; i++)
		{
			wide = !wide;
			// What a config change does: re-lay the bank without a rebuild.
			Method widen = BankImprovementsPlugin.class.getDeclaredMethod("widen", boolean.class);
			widen.setAccessible(true);
			widen.invoke(plugin, true);
			assertSamePositions(before, itemPositions());
			assertTrue(oursShowing().isEmpty());
		}
	}

	private void relayoutWithoutRebuild() throws Exception
	{
		Method widen = BankImprovementsPlugin.class.getDeclaredMethod("widen", boolean.class);
		widen.setAccessible(true);
		widen.invoke(plugin, true);
	}

	/** A settings change re-lays the bank without the game putting items back first. */
	@Test
	public void relayoutWithoutRebuildNeverCompounds() throws Exception
	{
		showTab(1);
		for (int i = 0; i < 10; i++)
		{
			relayoutWithoutRebuild();
			assertTab1Flow(12);
		}
		wide = false;
		relayoutWithoutRebuild();
		assertTab1Flow(8);
		wide = true;
		relayoutWithoutRebuild();
		assertTab1Flow(12);
	}

	@Test
	public void relayoutWithoutRebuildInAPlainTag() throws Exception
	{
		List<Integer> tagged = List.of(2, 3, 5, 7, 11, 13, 17, 19, 23, 29);
		showPlainTag("primes", tagged);
		for (int i = 0; i < 10; i++)
		{
			wide = i % 3 != 0;
			relayoutWithoutRebuild();
			assertFlow(tagged, columns());
		}
	}

	@Test
	public void sameTagWithOtherItemsTaggedIsLaidOutFresh() throws Exception
	{
		showPlainTag("pvm", List.of(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13));
		showPlainTag("pvm", List.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13));
		assertFlow(List.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13), 12);
		showPlainTag("pvm", List.of(0, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21));
		assertFlow(List.of(0, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21), 12);
	}

	@Test
	public void everyTagSizeFlows() throws Exception
	{
		for (int size = 1; size <= SLOTS; size++)
		{
			for (int start = 0; start + size <= SLOTS; start += 7)
			{
				List<Integer> tagged = range(start, start + size);
				showPlainTag("t" + size, tagged);
				assertFlow(tagged, 12);
				showTab(1);
				assertTab1Flow(12);
			}
		}
	}

	/** Right-click on an activity in the Setups list: Select on top, then Pin or Unpin, then Cancel. */
	@Test
	public void activityRightClickMenu() throws Exception
	{
		Setups.Setup vorkath = new Setups.Setup();
		vorkath.group = "Vorkath";
		vorkath.name = "Melee";
		vorkath.category = "Raids";
		filterWindow.setSetups(List.of(vorkath));
		List<String> pins = new ArrayList<>();
		filterWindow.setPins(List.of(), p ->
		{
			pins.clear();
			pins.addAll(p);
		});
		filterWindow.setOpen(true);
		filterWindow.setBankOpen(true);
		Field tab = FilterWindow.class.getDeclaredField("tab");
		tab.setAccessible(true);
		tab.set(filterWindow, FilterWindow.Tab.SETUPS);
		when(client.getCanvasWidth()).thenReturn(1600);
		when(client.getCanvasHeight()).thenReturn(900);

		Method bounds = FilterWindow.class.getDeclaredMethod("bounds");
		bounds.setAccessible(true);
		Method origin = FilterWindow.class.getDeclaredMethod("setupsOrigin", java.awt.Rectangle.class);
		origin.setAccessible(true);
		java.awt.Point o = (java.awt.Point) origin.invoke(filterWindow, bounds.invoke(filterWindow));
		Field listArea = FilterWindow.class.getDeclaredField("listArea");
		listArea.setAccessible(true);
		java.awt.Rectangle list = (java.awt.Rectangle) listArea.get(filterWindow);
		java.awt.Point row = new java.awt.Point(o.x + list.x + 20, o.y + list.y + 10);
		filterWindow.mouseMoved(new java.awt.event.MouseEvent(new javax.swing.JPanel(), java.awt.event.MouseEvent.MOUSE_MOVED,
			0, 0, row.x, row.y, 0, false));
		when(client.getMouseCanvasPosition()).thenReturn(new net.runelite.api.Point(row.x, row.y));

		Menu menu = mock(Menu.class);
		List<MenuEntry> created = new ArrayList<>();
		when(client.getMenu()).thenReturn(menu);
		when(menu.createMenuEntry(anyInt())).thenAnswer(a ->
		{
			MenuEntry entry = mock(MenuEntry.class, org.mockito.Answers.RETURNS_SELF);
			created.add(entry);
			return entry;
		});
		plugin.onPostMenuSort(new net.runelite.api.events.PostMenuSort());
		verify(menu).setMenuEntries(new MenuEntry[0]);
		assertEquals(3, created.size());
		verify(created.get(0)).setOption("Cancel");
		verify(created.get(1)).setOption("Pin");
		verify(created.get(2)).setOption("Select");

		// Clicking Pin: the entry's onClick runs the plugin's callback.
		org.mockito.ArgumentCaptor<java.util.function.Consumer<MenuEntry>> click = org.mockito.ArgumentCaptor.forClass(java.util.function.Consumer.class);
		verify(created.get(1)).onClick(click.capture());
		click.getValue().accept(created.get(1));
		assertEquals(List.of("Vorkath"), pins);

		created.clear();
		plugin.onPostMenuSort(new net.runelite.api.events.PostMenuSort());
		verify(created.get(1)).setOption("Unpin");
		verify(created.get(2)).onClick(click.capture());
		click.getValue().accept(created.get(2));
		assertTrue(filterWindow.activeSetup() == vorkath);

		// With the menu already open nothing is changed.
		when(client.isMenuOpen()).thenReturn(true);
		created.clear();
		plugin.onPostMenuSort(new net.runelite.api.events.PostMenuSort());
		assertTrue(created.isEmpty());
	}

	/** Alch > GE: only tradeable items alching above 500, biggest margin first, margin drawn. */
	@Test
	public void alchOverGeInTheBank() throws Exception
	{
		filterWindow.setOpen(true);
		filterWindow.filter().alchOverGe = true;
		showTab(1);
		// Tab 1 is slots 0-19: tradeable (even) with 100 * slot > 500 means 6, 8, ... 18.
		List<Integer> expected = List.of(18, 16, 14, 12, 10, 8, 6);
		for (int slot = 0; slot < TAB1; slot++)
		{
			assertEquals("slot " + slot, !expected.contains(slot), items.getChild(slot).isSelfHidden());
		}
		for (int i = 0; i < expected.size(); i++)
		{
			Widget w = items.getChild(expected.get(i));
			assertEquals(FIRST_X + i * COL, w.getOriginalX());
			// Filter results start just under the tab line.
			assertEquals(6, w.getOriginalY());
		}
		assertEquals("+1.3k", plugin.statLabel(items.getChild(18)));
		assertEquals("+100", plugin.statLabel(items.getChild(6)));
		assertTrue(oursShowing().isEmpty());

		filterWindow.filter().alchOverGe = false;
		showTab(1);
		assertTab1Flow(12);
		assertNull(plugin.statLabel(items.getChild(18)));
	}

	/** Elsewhere: only items another place can hold, labelled with the place. */
	@Test
	public void storeElsewhereShowsLeprechaunItems() throws Exception
	{
		filterWindow.setOpen(true);
		filterWindow.filter().storeElsewhere = true;
		showTab(1);
		for (int slot = 0; slot < TAB1; slot++)
		{
			assertEquals("slot " + slot, slot != 3 && slot != 7, items.getChild(slot).isSelfHidden());
		}
		assertEquals(FIRST_X, items.getChild(3).getOriginalX());
		assertEquals(FIRST_X + COL, items.getChild(7).getOriginalX());
		assertEquals("Tools", plugin.statLabel(items.getChild(7)));
		assertEquals(List.of(1003, 1007), field("shownItems"));

		filterWindow.filter().storeElsewhere = false;
		showTab(1);
		assertTab1Flow(12);
		assertEquals("nothing to save without a filter", List.of(), field("shownItems"));
	}

	@Test
	public void savedFilterBecomesANewTagTab() throws Exception
	{
		filterWindow.setOpen(true);
		filterWindow.filter().storeElsewhere = true;
		showTab(1);
		when(tagManager.getItemsForTag(anyString())).thenReturn(List.of());
		plugin.saveTagTab("Spare Tools", field("shownItems"));
		verify(tagManager).addTag(1003, "spare tools", false);
		verify(tagManager).addTag(1007, "spare tools", false);
		ArgumentCaptor<TagTab> tab = ArgumentCaptor.forClass(TagTab.class);
		verify(tabManager).add(tab.capture());
		assertEquals("spare tools", tab.getValue().getTag());
		assertEquals(1003, tab.getValue().getIconItemId());
		verify(tabManager).save();
	}

	@Test
	public void savingNeverMergesIntoAnExistingTag() throws Exception
	{
		when(tagManager.getItemsForTag("pvm")).thenReturn(List.of(1001));
		plugin.saveTagTab("PvM", List.of(1003));
		plugin.saveTagTab("  ", List.of(1003));
		verify(tagManager, never()).addTag(anyInt(), anyString(), anyBoolean());
		verify(tabManager, never()).add(any());
		verify(tabManager, never()).save();
	}

	@Test
	public void geHighlightColoursWithoutMovingAnything() throws Exception
	{
		showTab(1);
		Map<Integer, int[]> before = itemPositions();
		assertNull(plugin.geSellable(items.getChild(0)));
		filterWindow.filter().geHighlight = true;
		showTab(1);
		assertSamePositions(before, itemPositions());
		assertTab1Flow(12);
		assertEquals(Boolean.TRUE, plugin.geSellable(items.getChild(0)));
		assertEquals(Boolean.FALSE, plugin.geSellable(items.getChild(1)));
		// Our blank spaces are never tinted.
		assertNull(plugin.geSellable(oursShowing().get(0)));

		// It only colours, so it stays on in a Bank Tags layout.
		Map<Integer, int[]> placed = showLayoutTag("pvm", coreLayout());
		assertEquals(Boolean.TRUE, plugin.geSellable(items.getChild(0)));
		assertEquals(Boolean.TRUE, plugin.geSellable(items.getChild(4)));
		assertEquals(Boolean.FALSE, plugin.geSellable(items.getChild(7)));
		placed.forEach((slot, p) -> assertEquals(p[0], itemPositions().get(slot)[0]));

		filterWindow.setOpen(false);
		assertNull("closing the window turns it off", plugin.geSellable(items.getChild(0)));
	}

	@Test
	public void bankTagsPluginOffIsJustTheBank() throws Exception
	{
		// Bank Tags turned off: its service reports no tag, whatever was open before.
		activeTag = null;
		showTab(1);
		assertTab1Flow(12);
	}

	@Test
	public void manyBlanksAndALayoutTag() throws Exception
	{
		// Fill tab 1's first row with blanks (via the saved layout) and check none leak into a layout.
		ConfigManager cm = field("configManager");
		StringBuilder sb = new StringBuilder(SAVED_BLANK);
		for (int c = 0; c < 12; c++)
		{
			sb.append(',').append(1000 << 1).append(':').append(64 * 4 + c);
		}
		when(cm.getConfiguration(BankImprovementsConfig.GROUP, "blankLayouts")).thenReturn(sb.toString());
		Method load = BankImprovementsPlugin.class.getDeclaredMethod("loadLayouts");
		load.setAccessible(true);
		load.invoke(plugin);
		showTab(1);
		assertEquals(13, oursShowing().size());
		showLayoutTag("pvm", coreLayout());
		assertTrue(oursShowing().isEmpty());
		showTagTabList(20);
		assertTrue(oursShowing().isEmpty());
		showTab(1);
		assertEquals(13, oursShowing().size());
	}

	/**
	 * A long random walk through every view, with the hub plugin and wide bank flipping, checking
	 * after each step that the view is exactly what it should be.
	 */
	@Test
	public void randomWalkThroughEveryView() throws Exception
	{
		for (long seed = 1; seed <= 20; seed++)
		{
			setUp();
			tagTabFirstChildIdx = -1;
			Random random = new Random(seed);
			int tagCount = 1;
			for (int step = 0; step < 150; step++)
			{
				if (random.nextInt(8) == 0)
				{
					wide = !wide;
				}
				if (random.nextInt(10) == 0)
				{
					hubOn = !hubOn;
				}
				String where = "seed " + seed + " step " + step;
				switch (random.nextInt(7))
				{
					case 0:
					case 1:
						showTab(1);
						assertTab1Flow(columns());
						assertTrue(where, addBlankOfferedFor(random.nextInt(TAB1)));
						break;
					case 2:
					{
						Map<Integer, int[]> placed = showLayoutTag("pvm", coreLayout());
						Map<Integer, int[]> now = itemPositions();
						for (Map.Entry<Integer, int[]> e : placed.entrySet())
						{
							assertEquals(where, e.getValue()[0], now.get(e.getKey())[0]);
							assertEquals(where, e.getValue()[1], now.get(e.getKey())[1]);
						}
						assertTrue(where, oursShowing().isEmpty());
						break;
					}
					case 3:
					{
						tagCount = Math.min(40, tagCount + random.nextInt(4));
						List<Widget> icons = showTagTabList(tagCount);
						for (int t = 0; t < icons.size(); t++)
						{
							assertEquals(where, 2000 + t, icons.get(t).getItemId());
							assertEquals(where, WidgetType.GRAPHIC, icons.get(t).getType());
							assertFalse(where, icons.get(t).isSelfHidden());
						}
						assertTrue(where, oursShowing().isEmpty());
						break;
					}
					case 4:
					{
						List<Integer> tagged = new ArrayList<>();
						for (int s = 0; s < SLOTS; s++)
						{
							if (random.nextBoolean())
							{
								tagged.add(s);
							}
						}
						if (tagged.isEmpty())
						{
							tagged.add(0);
						}
						activeTag = "pvm";
						activeLayout = null;
						currentTab = 0;
						prepareBuild();
						title.setText("Tag tab <col=ff0000>pvm</col>");
						gameDraws(tagged);
						Map<Integer, int[]> built = itemPositions();
						finishBuild();
						if (hubOn)
						{
							assertSamePositions(built, itemPositions());
							assertTrue(where, oursShowing().isEmpty());
						}
						else
						{
							assertFlow(tagged, columns());
						}
						assertFalse(where, addBlankOfferedFor(tagged.get(0)));
						break;
					}
					case 5:
						showSearch("item", range(random.nextInt(10), 10 + random.nextInt(20)));
						assertTrue(where, oursShowing().isEmpty());
						break;
					default:
						showTab(0);
						assertTrue(where, oursShowing().isEmpty());
						break;
				}
				// Nothing of ours is ever left over: at most the one saved blank is tracked.
				List<Widget> blanks = field("blankWidgets");
				assertTrue(where + " blanks tracked " + blanks.size(), blanks.size() <= 1);
			}
		}
	}
}
