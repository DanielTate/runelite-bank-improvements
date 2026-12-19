package nz.tate.bankimprovements;

import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.JPanel;
import net.runelite.api.Client;
import net.runelite.client.game.SpriteManager;
import net.runelite.client.ui.overlay.tooltip.TooltipManager;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import org.junit.Before;
import org.junit.Test;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The Setups tab's search box, pinning and the keys and clicks that drive them. */
public class ActivitySearchTest
{
	private static final JPanel SOURCE = new JPanel();

	private FilterWindow window;
	private final List<List<String>> saved = new ArrayList<>();
	private final AtomicInteger changes = new AtomicInteger();

	private static Setups.Setup setup(String group, String style, String category)
	{
		Setups.Setup s = new Setups.Setup();
		s.group = group;
		s.name = style;
		s.category = category;
		return s;
	}

	@Before
	public void setUp() throws Exception
	{
		Client client = mock(Client.class);
		when(client.getCanvasWidth()).thenReturn(1600);
		when(client.getCanvasHeight()).thenReturn(900);
		window = new FilterWindow(client, mock(SpriteManager.class), mock(TooltipManager.class));
		List<Setups.Setup> setups = new ArrayList<>();
		for (String raid : List.of("Chambers of Xeric", "Theatre of Blood", "Tombs of Amascut"))
		{
			for (String style : List.of("Melee", "Ranged", "Magic"))
			{
				setups.add(setup(raid, style, null));
			}
		}
		for (String boss : List.of("Vorkath", "Zulrah", "General Graardor", "Kree'arra", "Commander Zilyana",
			"K'ril Tsutsaroth", "Nex", "Corporeal Beast", "Phantom Muspah", "Duke Sucellus", "The Leviathan",
			"The Whisperer", "Vardorvis", "Alchemical Hydra", "Cerberus"))
		{
			setups.add(setup(boss, "Ranged", "Bosses"));
		}
		window.setSetups(setups);
		window.setPins(List.of(), saved::add);
		window.setOnChange(changes::incrementAndGet);
		window.setOpen(true);
		window.setBankOpen(true);
		Field tab = FilterWindow.class.getDeclaredField("tab");
		tab.setAccessible(true);
		tab.set(window, FilterWindow.Tab.SETUPS);
		Method use = FilterWindow.class.getDeclaredMethod("useTab", FilterWindow.Tab.class);
		use.setAccessible(true);
		use.invoke(window, FilterWindow.Tab.SETUPS);
		changes.set(0);
	}

	// ---- Geometry, from the window's own layout ----

	private Rectangle bounds() throws Exception
	{
		Method m = FilterWindow.class.getDeclaredMethod("bounds");
		m.setAccessible(true);
		return (Rectangle) m.invoke(window);
	}

	private Rectangle area(String field) throws Exception
	{
		Method origin = FilterWindow.class.getDeclaredMethod("setupsOrigin", Rectangle.class);
		origin.setAccessible(true);
		Point o = (Point) origin.invoke(window, bounds());
		Field f = FilterWindow.class.getDeclaredField(field);
		f.setAccessible(true);
		Rectangle r = new Rectangle((Rectangle) f.get(window));
		r.translate(o.x, o.y);
		return r;
	}

	private Point searchBox() throws Exception
	{
		Rectangle r = area("searchArea");
		return new Point(r.x + 10, r.y + r.height / 2);
	}

	private Point row(int i) throws Exception
	{
		Rectangle r = area("listArea");
		return new Point(r.x + 20, r.y + 1 + i * 18 + 9);
	}

	private MouseEvent press(Point p, int button)
	{
		MouseEvent e = new MouseEvent(SOURCE, MouseEvent.MOUSE_PRESSED, 0, 0, p.x, p.y, 1, false, button);
		window.mousePressed(e);
		return e;
	}

	private KeyEvent type(char c)
	{
		KeyEvent e = new KeyEvent(SOURCE, KeyEvent.KEY_TYPED, 0, 0, KeyEvent.VK_UNDEFINED, c);
		window.keyTyped(e);
		return e;
	}

	private void type(String text)
	{
		for (char c : text.toCharArray())
		{
			assertTrue("'" + c + "' taken", type(c).isConsumed());
		}
	}

	private KeyEvent key(int code)
	{
		KeyEvent e = new KeyEvent(SOURCE, KeyEvent.KEY_PRESSED, 0, 0, code, KeyEvent.CHAR_UNDEFINED);
		window.keyPressed(e);
		return e;
	}

	// ---- Matching ----

	@Test
	public void initialsFindRaids()
	{
		assertEquals(0, FilterWindow.searchScore("cox", "Chambers of Xeric"));
		assertEquals(0, FilterWindow.searchScore("tob", "Theatre of Blood"));
		assertEquals(0, FilterWindow.searchScore("TOA", "Tombs of Amascut"));
		assertEquals(0, FilterWindow.searchScore("t o b", "Theatre of Blood"));
		assertEquals(FuzzyMatcher.NO_MATCH, FilterWindow.searchScore("cox", "Theatre of Blood"));
	}

	@Test
	public void fuzzyNamesAndTypos()
	{
		assertNotEquals(FuzzyMatcher.NO_MATCH, FilterWindow.searchScore("vork", "Vorkath"));
		assertNotEquals(FuzzyMatcher.NO_MATCH, FilterWindow.searchScore("vorkth", "Vorkath"));
		assertNotEquals(FuzzyMatcher.NO_MATCH, FilterWindow.searchScore("zul", "Zulrah"));
		assertNotEquals(FuzzyMatcher.NO_MATCH, FilterWindow.searchScore("graador", "General Graardor"));
		assertNotEquals(FuzzyMatcher.NO_MATCH, FilterWindow.searchScore("kril", "K'ril Tsutsaroth"));
		assertNotEquals(FuzzyMatcher.NO_MATCH, FilterWindow.searchScore("kreearra", "Kree'arra"));
		assertNotEquals(FuzzyMatcher.NO_MATCH, FilterWindow.searchScore("leviathan", "The Leviathan"));
		assertEquals(FuzzyMatcher.NO_MATCH, FilterWindow.searchScore("xyzzy", "Vorkath"));
		// A single letter only matches as typed.
		assertNotEquals(FuzzyMatcher.NO_MATCH, FilterWindow.searchScore("v", "Vorkath"));
		assertEquals(FuzzyMatcher.NO_MATCH, FilterWindow.searchScore("q", "Vorkath"));
	}

	@Test
	public void searchCoversEveryCategoryBestFirst() throws Exception
	{
		press(searchBox(), MouseEvent.BUTTON1);
		type("vork");
		assertEquals(List.of("Vorkath"), window.activities());
		assertEquals("Bosses", window.rowNote("Vorkath"));
		key(KeyEvent.VK_ESCAPE);
		type("the");
		List<String> list = window.activities();
		// Names starting with the search come before names that only contain it.
		assertEquals(List.of("The Leviathan", "The Whisperer", "Theatre of Blood"), list.subList(0, 3));
		assertEquals("Raids", window.rowNote("Theatre of Blood"));
	}

	@Test
	public void noMatchesIsAnEmptyList() throws Exception
	{
		press(searchBox(), MouseEvent.BUTTON1);
		type("qqqqq");
		assertTrue(window.activities().isEmpty());
	}

	// ---- Pinning ----

	@Test
	public void pinnedComeFirstThenRecentThenAToZ() throws Exception
	{
		assertEquals(List.of("Chambers of Xeric", "Theatre of Blood", "Tombs of Amascut"), window.activities());
		window.select("Theatre of Blood");
		assertEquals(List.of("Theatre of Blood", "Chambers of Xeric", "Tombs of Amascut"), window.activities());
		assertEquals("recent", window.rowNote("Theatre of Blood"));

		window.togglePin("Tombs of Amascut");
		assertEquals(List.of("Tombs of Amascut", "Theatre of Blood", "Chambers of Xeric"), window.activities());
		assertEquals("pinned", window.rowNote("Tombs of Amascut"));
		assertEquals(List.of("Tombs of Amascut"), saved.get(saved.size() - 1));

		// Pinned and recently used: listed once, as pinned.
		window.select("Tombs of Amascut");
		assertEquals(List.of("Tombs of Amascut", "Theatre of Blood", "Chambers of Xeric"), window.activities());
		assertEquals("pinned", window.rowNote("Tombs of Amascut"));

		window.togglePin("Tombs of Amascut");
		assertFalse(window.isPinned("Tombs of Amascut"));
		assertEquals(List.of(), saved.get(saved.size() - 1));
		assertEquals("recent", window.rowNote("Tombs of Amascut"));
	}

	@Test
	public void pinsKeepTheirOrderAndOnlyShowInTheirCategory()
	{
		window.togglePin("Theatre of Blood");
		window.togglePin("Vorkath");
		window.togglePin("Chambers of Xeric");
		assertEquals(List.of("Theatre of Blood", "Vorkath", "Chambers of Xeric"), saved.get(saved.size() - 1));
		assertEquals(List.of("Theatre of Blood", "Chambers of Xeric", "Tombs of Amascut"), window.activities());
	}

	@Test
	public void savedPinsLoad()
	{
		window.setPins(List.of("Tombs of Amascut", "Unknown boss"), saved::add);
		assertTrue(window.isPinned("Tombs of Amascut"));
		assertEquals("Tombs of Amascut", window.activities().get(0));
		// A pin for an activity that no longer exists is harmless.
		assertEquals(3, window.activities().size());
	}

	@Test
	public void pinsAreKeptWhenTheWindowCloses()
	{
		window.togglePin("Vorkath");
		window.setOpen(false);
		window.setOpen(true);
		assertTrue(window.isPinned("Vorkath"));
	}

	// ---- Keys ----

	@Test
	public void keysGoToTheGameUntilTheBoxIsClicked() throws Exception
	{
		KeyEvent e = type('a');
		assertFalse(e.isConsumed());
		assertEquals("", window.searchText());
		assertFalse(key(KeyEvent.VK_ENTER).isConsumed());

		press(searchBox(), MouseEvent.BUTTON1);
		assertTrue(window.isSearchFocused());
		assertTrue(type('a').isConsumed());
		assertEquals("a", window.searchText());
	}

	@Test
	public void typingEditing() throws Exception
	{
		press(searchBox(), MouseEvent.BUTTON1);
		type("zulrahh");
		assertTrue(key(KeyEvent.VK_BACK_SPACE).isConsumed());
		assertEquals("zulrah", window.searchText());
		for (int i = 0; i < 10; i++)
		{
			key(KeyEvent.VK_BACK_SPACE);
		}
		assertEquals("", window.searchText());
		// Control characters (tab, backspace as a typed char) aren't text.
		type('\t');
		type('\b');
		type((char) 127);
		assertEquals("", window.searchText());
		// Other keys are swallowed too, so the camera doesn't move while typing.
		assertTrue(key(KeyEvent.VK_LEFT).isConsumed());
		assertTrue(key(KeyEvent.VK_F1).isConsumed());
	}

	@Test
	public void searchHasAMaximumLength() throws Exception
	{
		press(searchBox(), MouseEvent.BUTTON1);
		for (int i = 0; i < 50; i++)
		{
			type('x');
		}
		assertEquals(FilterWindow.SEARCH_MAX, window.searchText().length());
	}

	@Test
	public void escapeClearsThenLetsGo() throws Exception
	{
		press(searchBox(), MouseEvent.BUTTON1);
		type("tob");
		key(KeyEvent.VK_ESCAPE);
		assertEquals("", window.searchText());
		assertTrue(window.isSearchFocused());
		key(KeyEvent.VK_ESCAPE);
		assertFalse(window.isSearchFocused());
		assertFalse(type('x').isConsumed());
	}

	@Test
	public void enterPicksTheBestMatch() throws Exception
	{
		press(searchBox(), MouseEvent.BUTTON1);
		type("tob");
		key(KeyEvent.VK_ENTER);
		assertEquals("Theatre of Blood", window.activity());
		assertFalse(window.isSearchFocused());
		assertTrue(changes.get() > 0);
		assertNotEquals(null, window.activeSetup());
	}

	@Test
	public void enterWithNoMatchPicksNothing() throws Exception
	{
		press(searchBox(), MouseEvent.BUTTON1);
		type("qqqqq");
		key(KeyEvent.VK_ENTER);
		assertNull(window.activity());
		assertFalse(window.isSearchFocused());
	}

	@Test
	public void clickingAnywhereElseLetsGoOfTheKeys() throws Exception
	{
		press(searchBox(), MouseEvent.BUTTON1);
		press(new Point(1, 1), MouseEvent.BUTTON1);
		assertFalse(window.isSearchFocused());

		press(searchBox(), MouseEvent.BUTTON1);
		press(row(0), MouseEvent.BUTTON1);
		assertFalse(window.isSearchFocused());
	}

	@Test
	public void closingTheWindowOrBankLetsGo() throws Exception
	{
		press(searchBox(), MouseEvent.BUTTON1);
		type("vork");
		window.setBankOpen(false);
		assertFalse(window.isSearchFocused());
		assertFalse(type('x').isConsumed());

		window.setBankOpen(true);
		press(searchBox(), MouseEvent.BUTTON1);
		window.setOpen(false);
		assertFalse(window.isSearchFocused());
		assertEquals("", window.searchText());
	}

	@Test
	public void categoryClickClearsTheSearch() throws Exception
	{
		press(searchBox(), MouseEvent.BUTTON1);
		type("vork");
		Rectangle list = area("listArea");
		// The category buttons sit above the search box, starting at its left edge.
		Rectangle search = area("searchArea");
		press(new Point(search.x + 5, search.y - 12), MouseEvent.BUTTON1);
		assertEquals("", window.searchText());
		assertFalse(window.isSearchFocused());
		assertTrue(list.y > search.y);
	}

	// ---- Mouse on the list ----

	@Test
	public void leftClickPicksAndRightClickIsLeftToTheMenu() throws Exception
	{
		assertEquals("Chambers of Xeric", window.activityAt(row(0)));
		assertEquals("Tombs of Amascut", window.activityAt(row(2)));
		assertNull("empty row", window.activityAt(row(4)));

		MouseEvent right = press(row(1), MouseEvent.BUTTON3);
		assertFalse("the game opens its menu", right.isConsumed());
		assertNull(window.activity());

		MouseEvent left = press(row(1), MouseEvent.BUTTON1);
		assertTrue(left.isConsumed());
		assertEquals("Theatre of Blood", window.activity());

		// Right-click on an empty row or the window's background stays inside the window.
		assertTrue(press(row(5), MouseEvent.BUTTON3).isConsumed());
		Rectangle b = bounds();
		assertTrue(press(new Point(b.x + b.width - 20, b.y + b.height - 20), MouseEvent.BUTTON3).isConsumed());
	}

	@Test
	public void rowsFollowTheSearch() throws Exception
	{
		press(searchBox(), MouseEvent.BUTTON1);
		type("zul");
		// Best first: Zulrah as typed, then Zilyana (one letter off).
		assertEquals("Zulrah", window.activityAt(row(0)));
		assertEquals("Commander Zilyana", window.activityAt(row(1)));
		assertNull(window.activityAt(row(2)));
		type("rah");
		assertEquals("Zulrah", window.activityAt(row(0)));
		assertNull(window.activityAt(row(1)));
	}

	@Test
	public void scrollbarIsNotARow() throws Exception
	{
		Rectangle list = area("listArea");
		assertNull(window.activityAt(new Point(list.x + list.width - 3, row(0).y)));
	}

	@Test
	public void nothingWhileOnTheFiltersTab() throws Exception
	{
		Field tab = FilterWindow.class.getDeclaredField("tab");
		tab.setAccessible(true);
		Point box = searchBox();
		tab.set(window, FilterWindow.Tab.FILTERS);
		assertNull(window.activityAt(row(0)));
		press(box, MouseEvent.BUTTON1);
		assertFalse(window.isSearchFocused());
		assertFalse(type('x').isConsumed());
	}
}
