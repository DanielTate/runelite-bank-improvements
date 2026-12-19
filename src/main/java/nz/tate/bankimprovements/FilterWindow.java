package nz.tate.bankimprovements;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import javax.inject.Inject;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Client;
import net.runelite.api.EquipmentInventorySlot;
import net.runelite.api.gameval.SpriteID;
import net.runelite.client.game.SpriteManager;
import net.runelite.client.input.KeyListener;
import net.runelite.client.input.MouseListener;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.ui.overlay.tooltip.Tooltip;
import net.runelite.client.ui.overlay.tooltip.TooltipManager;

/**
 * The bank filter window: a game-style window, drawn with the game's own sprites, holding the
 * slot icons, stat buttons and options of a {@link BankFilter}.
 *
 * It's drawn as an overlay rather than built from widgets so it can be dragged anywhere by its
 * title bar or any empty part; clicks inside it are kept from the game.
 */
@Slf4j
class FilterWindow extends Overlay implements MouseListener, KeyListener, net.runelite.client.input.MouseWheelListener
{
	/** An equipment-slot toggle, placed like the slots in the player's equipment tab. */
	enum Slot
	{
		HEAD("Head", EquipmentInventorySlot.HEAD, SpriteID.Wornicons.HEAD, 1, 0),
		CAPE("Cape", EquipmentInventorySlot.CAPE, SpriteID.Wornicons.CAPE, 0, 1),
		NECK("Neck", EquipmentInventorySlot.AMULET, SpriteID.Wornicons.NECK, 1, 1),
		AMMO("Ammo", EquipmentInventorySlot.AMMO, SpriteID.Wornicons.AMMUNITION, 2, 1),
		WEAPON("Weapon", EquipmentInventorySlot.WEAPON, SpriteID.Wornicons.WEAPON, 0, 2),
		BODY("Body", EquipmentInventorySlot.BODY, SpriteID.Wornicons.TORSO, 1, 2),
		SHIELD("Shield", EquipmentInventorySlot.SHIELD, SpriteID.Wornicons.SHIELD, 2, 2),
		LEGS("Legs", EquipmentInventorySlot.LEGS, SpriteID.Wornicons.LEGS, 1, 3),
		HANDS("Hands", EquipmentInventorySlot.GLOVES, SpriteID.Wornicons.HANDS, 0, 4),
		FEET("Feet", EquipmentInventorySlot.BOOTS, SpriteID.Wornicons.FEET, 1, 4),
		RING("Ring", EquipmentInventorySlot.RING, SpriteID.Wornicons.RING, 2, 4);

		final String label;
		final int slotIdx;
		final int sprite;
		final int column;
		final int row;

		Slot(String label, EquipmentInventorySlot slot, int sprite, int column, int row)
		{
			this.label = label;
			this.slotIdx = slot.getSlotIdx();
			this.sprite = sprite;
			this.column = column;
			this.row = row;
		}
	}

	/** Something clickable, at a position relative to the window's content area. */
	private static final class Control
	{
		final Rectangle area;
		final Supplier<String> label;
		final int sprite;
		final BooleanSupplier on;
		final Runnable click;
		final Supplier<String> tooltip;
		// A stat's weight, drawn as "x2" or "x3" on the button; 0 or 1 draws nothing.
		final IntSupplier badge;
		BooleanSupplier visible = () -> true;

		Control(Rectangle area, Supplier<String> label, int sprite, BooleanSupplier on, Runnable click, Supplier<String> tooltip)
		{
			this(area, label, sprite, on, click, tooltip, () -> 0);
		}

		Control(Rectangle area, Supplier<String> label, int sprite, BooleanSupplier on, Runnable click, Supplier<String> tooltip, IntSupplier badge)
		{
			this.area = area;
			this.label = label;
			this.sprite = sprite;
			this.on = on;
			this.click = click;
			this.tooltip = tooltip;
			this.badge = badge;
		}
	}

	private static final class Label
	{
		final String text;
		final int x;
		final int y;

		Label(String text, int x, int y)
		{
			this.text = text;
			this.x = x;
			this.y = y;
		}
	}

	// Equipment tab spacing: 36px tiles with small gaps.
	private static final int TILE = 36;
	private static final int CELL_X = 41;
	private static final int CELL_Y = 39;
	private static final int DOLL_WIDTH = 2 * CELL_X + TILE;
	private static final int DOLL_HEIGHT = 4 * CELL_Y + TILE;
	private static final int COLUMN_GAP = 14;

	private static final int BUTTON_WIDTH = 54;
	private static final int WIDE_BUTTON_WIDTH = 92;
	private static final int BUTTON_HEIGHT = 18;
	private static final int BUTTON_GAP = 3;
	private static final int LABEL_HEIGHT = 14;
	private static final int PANEL_WIDTH = 5 * BUTTON_WIDTH + 4 * BUTTON_GAP;

	private static final int TITLE_HEIGHT = 24;
	private static final int TAB_WIDTH = 70;
	private static final int TAB_HEIGHT = 20;
	// Space between the tab buttons and the tab's content.
	private static final int TAB_SPACE = TAB_HEIGHT + 8;
	private static final int PADDING = 10;
	private static final String TITLE = "Bank filters";

	private static final Color ORANGE = new Color(0xff981f);
	private static final Color BACKGROUND = new Color(0x3e3529);
	private static final Color DIVIDER = new Color(0x2a241b);
	private static final Color BUTTON = new Color(0x4b4237);
	private static final Color BUTTON_HOVER = new Color(0x5a5043);
	private static final Color BUTTON_ON = new Color(0x7a5222);
	private static final Color BUTTON_EDGE = new Color(0x1e1a14);
	private static final Color BUTTON_LIGHT = new Color(0x655b4c);

	// The dark stone tile behind game windows.
	private static final int SPRITE_BACKGROUND = 297;
	private static final int SPRITE_TILE = 170;
	private static final int SPRITE_TILE_SELECTED = 179;
	private static final int SPRITE_CLOSE = 535;
	private static final int SPRITE_CLOSE_HOVER = 536;

	private final Client client;
	private final SpriteManager spriteManager;
	private final TooltipManager tooltipManager;
	private final Map<Integer, BufferedImage> sprites = new HashMap<>();

	private final BankFilter filter = new BankFilter();
	enum Tab
	{
		FILTERS("Filters"), SETUPS("Setups");

		final String label;

		Tab(String label)
		{
			this.label = label;
		}
	}

	private Tab tab = Tab.FILTERS;
	private final Map<Tab, List<Control>> tabControls = new HashMap<>();
	private final Map<Tab, List<Label>> tabLabels = new HashMap<>();
	private List<Control> controls;
	private List<Label> labels;
	private final List<Control> tabButtons = new ArrayList<>();
	private int ways = 3;
	static final int MAX_WAYS = 8;
	private int notesTop;
	private volatile List<String> notes = new ArrayList<>();
	private int contentWidth;
	private int contentHeight;

	private Runnable onChange = () -> { };
	private Runnable onSaveAsTag = () -> { };
	private boolean open;
	private boolean bankOpen;
	private volatile boolean paused;
	private Point position;
	private Point dragOffset;
	private Point mouse;

	@Inject
	FilterWindow(Client client, SpriteManager spriteManager, TooltipManager tooltipManager)
	{
		this.client = client;
		this.spriteManager = spriteManager;
		this.tooltipManager = tooltipManager;
		setPosition(OverlayPosition.DYNAMIC);
		setLayer(OverlayLayer.ABOVE_WIDGETS);
		setMovable(false);
		useTab(Tab.SETUPS);
		useTab(Tab.FILTERS);
		buildControls();
		int x = 0;
		for (Tab t : Tab.values())
		{
			tabButtons.add(new Control(new Rectangle(x, 0, TAB_WIDTH, TAB_HEIGHT), () -> t.label, -1, () -> tab == t,
				() -> tab = t, () -> t == Tab.FILTERS ? "Filter and sort by slot and stats" : "Best gear you own for a raid or boss"));
			x += TAB_WIDTH + BUTTON_GAP;
		}
	}

	private void useTab(Tab t)
	{
		controls = tabControls.computeIfAbsent(t, k -> new ArrayList<>());
		labels = tabLabels.computeIfAbsent(t, k -> new ArrayList<>());
	}

	// Setups tab: a category, an activity from its list, then the styles. The style rows are
	// fixed, so the tab stays the same size however many raids and bosses there are.
	static final List<String> CATEGORIES = List.of("Raids", "Bosses");
	private static final List<String> STYLES = List.of("Melee", "Ranged", "Magic");
	private static final int LIST_ROWS = 6;
	private static final int LIST_ROW_HEIGHT = 18;
	private static final int SCROLLBAR_WIDTH = 10;
	private static final int RECENT_MAX = 3;
	private List<Setups.Setup> allSetups = new ArrayList<>();
	private String category = CATEGORIES.get(0);
	private String activity;
	private String mainStyle = STYLES.get(0);
	private final java.util.Set<String> switchStyles = new java.util.HashSet<>();
	private final java.util.LinkedList<String> recent = new java.util.LinkedList<>();
	private int listScroll;
	private Rectangle listArea;

	// Search box over the activity list. Keys only go to it while it has focus (it's clicked),
	// so typing in chat is never affected.
	private static final int SEARCH_HEIGHT = 16;
	static final int SEARCH_MAX = 30;
	private Rectangle searchArea;
	private volatile String searchText = "";
	private volatile boolean searchFocused;

	// Pinned activities (right-click > Pin), kept at the top of their category's list.
	private final java.util.LinkedHashSet<String> pinned = new java.util.LinkedHashSet<>();
	private java.util.function.Consumer<List<String>> onPinsChanged = pins -> { };

	/** Builds the Setups tab: category tabs, activity list, style rows. */
	void setSetups(List<Setups.Setup> setups)
	{
		allSetups = setups;
		useTab(Tab.SETUPS);
		controls.clear();
		labels.clear();
		int y = 0;
		int x = 0;
		for (String c : CATEGORIES)
		{
			controls.add(new Control(new Rectangle(x, y, TAB_WIDTH, BUTTON_HEIGHT), () -> c, -1, () -> category.equals(c),
				() ->
				{
					category = c;
					listScroll = 0;
					searchText = "";
				},
				() -> c.equals("Raids") ? "Raid setups" : "Boss setups"));
			x += TAB_WIDTH + BUTTON_GAP;
		}
		y += BUTTON_HEIGHT + 6;
		searchArea = new Rectangle(0, y, contentWidth, SEARCH_HEIGHT);
		y += SEARCH_HEIGHT + 3;
		listArea = new Rectangle(0, y, contentWidth, LIST_ROWS * LIST_ROW_HEIGHT);
		y += listArea.height + 8;

		labels.add(new Label("Main style", 0, y));
		y += LABEL_HEIGHT;
		int column = 0;
		for (String style : STYLES)
		{
			Control control = new Control(new Rectangle(column++ * (WIDE_BUTTON_WIDTH + BUTTON_GAP), y, WIDE_BUTTON_WIDTH, BUTTON_HEIGHT),
				() -> style, -1, () -> style.equals(mainStyle),
				() ->
				{
					mainStyle = style;
					switchStyles.remove(style);
				},
				() -> setupFor(activity, style) == null ? (activity == null ? "Pick an activity first" : activity + " has no " + style.toLowerCase() + " setup")
					: "Wear the " + style.toLowerCase() + " setup for " + activity);
			controls.add(control);
		}
		y += BUTTON_HEIGHT + BUTTON_GAP + 4;

		labels.add(new Label("Switch to (each on its own row in the bank)", 0, y));
		y += LABEL_HEIGHT;
		column = 0;
		for (String style : STYLES)
		{
			Control control = new Control(new Rectangle(column++ * (WIDE_BUTTON_WIDTH + BUTTON_GAP), y, WIDE_BUTTON_WIDTH, BUTTON_HEIGHT),
				() -> style, -1, () -> switchStyles.contains(style) && !style.equals(mainStyle),
				() ->
				{
					if (style.equals(mainStyle))
					{
						return;
					}
					if (!switchStyles.remove(style))
					{
						switchStyles.add(style);
					}
				},
				() -> style.equals(mainStyle) ? "This is the main style" : (switchStyles.contains(style) ? "Stop showing " : "Show ") + ways + " items to switch to " + style.toLowerCase());
			controls.add(control);
		}
		controls.add(new Control(new Rectangle(column * (WIDE_BUTTON_WIDTH + BUTTON_GAP), y, contentWidth - column * (WIDE_BUTTON_WIDTH + BUTTON_GAP), BUTTON_HEIGHT),
			() -> ways + "-way", -1, () -> false,
			() -> ways = ways % MAX_WAYS + 1,
			() -> "Items per switch: click to cycle 1 to " + MAX_WAYS));
		y += BUTTON_HEIGHT + BUTTON_GAP + 4;
		controls.add(new Control(new Rectangle(0, y, WIDE_BUTTON_WIDTH, BUTTON_HEIGHT), () -> "Save as tag", -1, () -> false,
			() -> onSaveAsTag.run(),
			() -> activity == null ? "Pick an activity first: saves the setup's items as a new Bank Tags tab" : "Save the items shown as a new Bank Tags tab"));
		y += BUTTON_HEIGHT + BUTTON_GAP + 6;
		notesTop = y;
		// Room for a note per slot, plus an upgrade line per slot.
		contentHeight = Math.max(contentHeight, notesTop + (2 * Setups.SLOT_ORDER.size() + 6) * 14);
		useTab(tab);
	}

	private Setups.Setup setupFor(String activity, String style)
	{
		for (Setups.Setup setup : allSetups)
		{
			if (setup.group.equals(activity) && setup.name.equals(style))
			{
				return setup;
			}
		}
		return null;
	}

	/**
	 * The rows of the activity list. While searching: every category's matches, best first.
	 * Otherwise the category's activities: pinned ones first, then recently used, then A-Z.
	 */
	List<String> activities()
	{
		String search = searchText.trim();
		if (!search.isEmpty())
		{
			Map<String, Integer> scores = new HashMap<>();
			for (Setups.Setup setup : allSetups)
			{
				int score = searchScore(search, setup.group);
				if (score != FuzzyMatcher.NO_MATCH)
				{
					scores.put(setup.group, score);
				}
			}
			List<String> matches = new ArrayList<>(scores.keySet());
			matches.sort(java.util.Comparator.comparingInt((String name) -> scores.get(name)).thenComparing(name -> name));
			return matches;
		}
		java.util.TreeSet<String> all = new java.util.TreeSet<>();
		for (Setups.Setup setup : allSetups)
		{
			if (setup.category().equals(category))
			{
				all.add(setup.group);
			}
		}
		List<String> list = new ArrayList<>();
		for (String p : pinned)
		{
			if (all.remove(p))
			{
				list.add(p);
			}
		}
		for (String r : recent)
		{
			if (all.remove(r))
			{
				list.add(r);
			}
		}
		list.addAll(all);
		return list;
	}

	/**
	 * How well an activity matches the search, lower is better: its initials ("cox", "tob")
	 * match first, otherwise typo-tolerant matching as in the bank search.
	 */
	static int searchScore(String search, String activity)
	{
		String clean = search.toLowerCase(java.util.Locale.ROOT).replace(" ", "");
		String initials = initials(activity);
		if (initials.length() > 1 && initials.equals(clean))
		{
			return 0;
		}
		return FuzzyMatcher.score(search, activity);
	}

	private static String initials(String name)
	{
		StringBuilder sb = new StringBuilder();
		for (String word : FuzzyMatcher.words(name))
		{
			sb.append(word.charAt(0));
		}
		return sb.toString();
	}

	/** The grey note on the right of a row: the category while searching, else pinned or recent. */
	String rowNote(String activity)
	{
		if (!searchText.trim().isEmpty())
		{
			for (Setups.Setup setup : allSetups)
			{
				if (setup.group.equals(activity))
				{
					return setup.category();
				}
			}
			return null;
		}
		return pinned.contains(activity) ? "pinned" : recent.contains(activity) ? "recent" : null;
	}

	boolean isPinned(String activity)
	{
		return pinned.contains(activity);
	}

	void togglePin(String activity)
	{
		if (!pinned.remove(activity))
		{
			pinned.add(activity);
		}
		onPinsChanged.accept(new ArrayList<>(pinned));
	}

	/** Pins saved from an earlier session, and where to save them when they change. */
	void setPins(List<String> pins, java.util.function.Consumer<List<String>> onPinsChanged)
	{
		pinned.clear();
		pinned.addAll(pins);
		this.onPinsChanged = onPinsChanged;
	}

	String searchText()
	{
		return searchText;
	}

	boolean isSearchFocused()
	{
		return searchFocused;
	}

	String activity()
	{
		return activity;
	}

	/** Picks an activity, from the right-click menu's "Select" or Enter in the search box. */
	void select(String picked)
	{
		if (!picked.equals(activity))
		{
			pickActivity(picked);
		}
		onChange.run();
	}

	/** The activity row under a point on the game canvas, or null. */
	String activityAt(Point p)
	{
		if (!showing() || tab != Tab.SETUPS || listArea == null || p == null)
		{
			return null;
		}
		Point origin = setupsOrigin(bounds());
		Rectangle box = new Rectangle(listArea);
		box.translate(origin.x, origin.y);
		if (!box.contains(p) || p.x >= box.x + box.width - SCROLLBAR_WIDTH - 1)
		{
			return null;
		}
		int row = (p.y - box.y - 1) / LIST_ROW_HEIGHT;
		List<String> list = activities();
		int index = listScroll + row;
		return row >= 0 && row < LIST_ROWS && index < list.size() ? list.get(index) : null;
	}

	private void drawSearch(Graphics2D g, Point origin)
	{
		Rectangle box = new Rectangle(searchArea);
		box.translate(origin.x, origin.y);
		g.setColor(new Color(0x2b251c));
		g.fillRect(box.x, box.y, box.width, box.height);
		g.setColor(searchFocused ? BUTTON_LIGHT : BUTTON_EDGE);
		g.drawRect(box.x, box.y, box.width - 1, box.height - 1);
		FontMetrics fm = g.getFontMetrics();
		int textY = box.y + (box.height + fm.getAscent()) / 2 - 1;
		String text = searchText;
		if (text.isEmpty() && !searchFocused)
		{
			shadowText(g, "Search all activities", box.x + 5, textY, Color.GRAY);
			return;
		}
		// A blinking caret while focused, like the game's own input boxes.
		boolean caret = searchFocused && System.currentTimeMillis() / 500 % 2 == 0;
		shadowText(g, text + (caret ? "*" : ""), box.x + 5, textY, Color.WHITE);
	}


	private void pickActivity(String picked)
	{
		activity = picked.equals(activity) ? null : picked;
		if (activity != null)
		{
			recent.remove(activity);
			recent.addFirst(activity);
			while (recent.size() > RECENT_MAX)
			{
				recent.removeLast();
			}
		}
	}

	private void drawList(Graphics2D g, Point origin)
	{
		Rectangle box = new Rectangle(listArea);
		box.translate(origin.x, origin.y);
		g.setColor(new Color(0x2b251c));
		g.fillRect(box.x, box.y, box.width, box.height);
		g.setColor(BUTTON_EDGE);
		g.drawRect(box.x, box.y, box.width - 1, box.height - 1);

		List<String> list = activities();
		listScroll = Math.max(0, Math.min(listScroll, list.size() - LIST_ROWS));
		FontMetrics fm = g.getFontMetrics();
		if (list.isEmpty())
		{
			String empty = searchText.trim().isEmpty() ? "No " + category.toLowerCase() + " yet" : "No activity matches \"" + searchText.trim() + "\"";
			shadowText(g, empty, box.x + 6, box.y + 13, Color.GRAY);
		}
		for (int i = 0; i < LIST_ROWS && listScroll + i < list.size(); i++)
		{
			int index = listScroll + i;
			String name = list.get(index);
			Rectangle row = new Rectangle(box.x + 1, box.y + 1 + i * LIST_ROW_HEIGHT, box.width - SCROLLBAR_WIDTH - 2, LIST_ROW_HEIGHT);
			boolean over = mouse != null && row.contains(mouse);
			if (name.equals(activity))
			{
				g.setColor(BUTTON_ON);
				g.fillRect(row.x, row.y, row.width, row.height);
			}
			else if (over)
			{
				g.setColor(BUTTON_HOVER);
				g.fillRect(row.x, row.y, row.width, row.height);
			}
			int textY = row.y + (row.height + fm.getAscent()) / 2 - 1;
			shadowText(g, name, row.x + 5, textY, name.equals(activity) ? Color.WHITE : ORANGE);
			String note = rowNote(name);
			if (note != null)
			{
				shadowText(g, note, row.x + row.width - fm.stringWidth(note) - 5, textY, Color.GRAY);
			}
		}

		// Scrollbar: a track with a thumb sized to the visible share of the list.
		Rectangle track = new Rectangle(box.x + box.width - SCROLLBAR_WIDTH - 1, box.y + 1, SCROLLBAR_WIDTH, box.height - 2);
		g.setColor(new Color(0x1e1a14));
		g.fillRect(track.x, track.y, track.width, track.height);
		if (list.size() > LIST_ROWS)
		{
			int thumbHeight = Math.max(12, track.height * LIST_ROWS / list.size());
			int thumbY = track.y + (track.height - thumbHeight) * listScroll / (list.size() - LIST_ROWS);
			g.setColor(BUTTON_LIGHT);
			g.fillRect(track.x + 1, thumbY, track.width - 2, thumbHeight);
		}
	}

	/** Handles a click in the activity list; true if it was one. */
	private boolean clickList(Point p, Point origin)
	{
		Rectangle box = new Rectangle(listArea);
		box.translate(origin.x, origin.y);
		if (!box.contains(p))
		{
			return false;
		}
		List<String> list = activities();
		int index = listScroll + (p.y - box.y - 1) / LIST_ROW_HEIGHT;
		if (p.x < box.x + box.width - SCROLLBAR_WIDTH - 1 && index >= 0 && index < list.size())
		{
			pickActivity(list.get(index));
		}
		else if (p.x >= box.x + box.width - SCROLLBAR_WIDTH - 1)
		{
			// Scrollbar: click above or below the middle to page.
			listScroll += p.y < box.y + box.height / 2 ? -LIST_ROWS : LIST_ROWS;
		}
		return true;
	}

	@Override
	public java.awt.event.MouseWheelEvent mouseWheelMoved(java.awt.event.MouseWheelEvent e)
	{
		if (!showing() || tab != Tab.SETUPS || listArea == null)
		{
			return e;
		}
		Rectangle b = bounds();
		if (!b.contains(e.getPoint()))
		{
			return e;
		}
		Point origin = setupsOrigin(b);
		Rectangle box = new Rectangle(listArea);
		box.translate(origin.x, origin.y);
		if (box.contains(e.getPoint()))
		{
			listScroll += e.getWheelRotation();
		}
		// Over the window the wheel never scrolls the bank or zooms the camera.
		e.consume();
		return e;
	}

	private Point setupsOrigin(Rectangle b)
	{
		Point tabsOrigin = contentOrigin(b);
		return new Point(tabsOrigin.x, tabsOrigin.y + TAB_SPACE);
	}

	/** The switch setups to show with the main one, each as {@link #ways()} items. */
	List<Setups.Setup> activeSwitches()
	{
		List<Setups.Setup> active = new ArrayList<>();
		if (activeSetup() == null)
		{
			return active;
		}
		for (String style : STYLES)
		{
			Setups.Setup s = setupFor(activity, style);
			if (s != null && switchStyles.contains(style) && !style.equals(mainStyle))
			{
				active.add(s);
			}
		}
		return active;
	}

	int ways()
	{
		return ways;
	}

	/** The setup to show, or null when the Setups tab isn't in use. */
	Setups.Setup activeSetup()
	{
		return open && tab == Tab.SETUPS && activity != null ? setupFor(activity, mainStyle) : null;
	}

	/** Lines shown under the setup buttons: slots the bank has nothing for. */
	void setNotes(List<String> notes)
	{
		this.notes = notes;
	}

	private void buildControls()
	{
		for (Slot slot : Slot.values())
		{
			controls.add(new Control(new Rectangle(slot.column * CELL_X, slot.row * CELL_Y, TILE, TILE), null, slot.sprite,
				() -> filter.slots.contains(slot.slotIdx),
				() ->
				{
					if (!filter.slots.remove(slot.slotIdx))
					{
						filter.slots.add(slot.slotIdx);
					}
				},
				() -> (filter.slots.contains(slot.slotIdx) ? "Stop showing " : "Show ") + slot.label.toLowerCase() + " items"));
		}

		int x = DOLL_WIDTH + COLUMN_GAP;
		int y = 0;
		BankFilter.Stat[] stats = BankFilter.Stat.values();
		y = statRow("Attack bonus", stats, 0, 5, x, y);
		y = statRow("Defence bonus", stats, 5, 10, x, y);
		y = statRow("Other", stats, 10, 15, x, y);
		y = statRow(null, stats, 15, stats.length, x, y - LABEL_HEIGHT);

		labels.add(new Label("Options", x, y));
		y += LABEL_HEIGHT;
		int[] columns = {x, x + WIDE_BUTTON_WIDTH + BUTTON_GAP, x + 2 * (WIDE_BUTTON_WIDTH + BUTTON_GAP)};
		option(columns[0], y, () -> "Best per slot", () -> filter.bestPerSlot,
			() -> filter.bestPerSlot = !filter.bestPerSlot,
			() -> !filter.hasStats() ? "Pick a stat first: keeps only the best item in each slot" : "Keep only the best item in each slot");
		option(columns[1], y, () -> "Stackable", () -> filter.stackableOnly,
			() -> filter.stackableOnly = !filter.stackableOnly, () -> "Only stackable items");
		option(columns[2], y, () -> "No placeholders", () -> filter.hidePlaceholders,
			() -> filter.hidePlaceholders = !filter.hidePlaceholders, () -> "Hide placeholders");
		y += BUTTON_HEIGHT + BUTTON_GAP;
		option(columns[0], y, () -> filter.trade.label, () -> filter.trade != BankFilter.Trade.ANY,
			() -> filter.trade = BankFilter.Trade.values()[(filter.trade.ordinal() + 1) % BankFilter.Trade.values().length],
			() -> "Click to cycle: any, tradeable (can be sold on the GE), untradeable");
		option(columns[1], y, () -> filter.hands.label, () -> filter.hands != BankFilter.Hands.ANY,
			() -> filter.hands = BankFilter.Hands.values()[(filter.hands.ordinal() + 1) % BankFilter.Hands.values().length],
			() -> "Click to cycle: either setup, 1-handed weapon + shield, 2-handed weapon (no shield)");
		option(columns[2], y, () -> BankFilter.PRICE_LABELS[filter.priceStep], () -> filter.priceStep > 0,
			() -> filter.priceStep = (filter.priceStep + 1) % BankFilter.PRICE_STEPS.length,
			() -> "Click to cycle the lowest GE price per item");
		y += BUTTON_HEIGHT + BUTTON_GAP;
		option(columns[0], y, () -> "F2P only", () -> filter.freeToPlayOnly,
			() -> filter.freeToPlayOnly = !filter.freeToPlayOnly, () -> "Only free-to-play items");
		option(columns[1], y, () -> !filter.alchOverGe ? "Alch > GE" : filter.countNatureRune ? "Alch - nature" : "Alch > GE",
			() -> filter.alchOverGe,
			() ->
			{
				// Off, then alch over GE price, then the same with a nature rune taken off, then off.
				if (!filter.alchOverGe)
				{
					filter.alchOverGe = true;
				}
				else if (!filter.countNatureRune)
				{
					filter.countNatureRune = true;
				}
				else
				{
					filter.alchOverGe = false;
					filter.countNatureRune = false;
				}
			},
			() -> "Click to cycle: high alch above GE price; the same minus a nature rune (real profit); off");
		option(columns[2], y, () -> "GE highlight", () -> filter.geHighlight,
			() -> filter.geHighlight = !filter.geHighlight,
			() -> "Tint items: green can be sold on the GE, red can't");
		y += BUTTON_HEIGHT + BUTTON_GAP;
		option(columns[0], y, () -> "By value", () -> filter.byValue,
			() -> filter.byValue = !filter.byValue,
			() -> "Most valuable stacks first (GE price x amount), value drawn on each item");
		option(columns[1], y, () -> "Duplicates", () -> filter.duplicates,
			() -> filter.duplicates = !filter.duplicates,
			() -> "Only items with another version in the bank (charges, ornament kits), side by side. Use view-all to see every tab");
		option(columns[2], y, () -> "Elsewhere", () -> filter.storeElsewhere,
			() -> filter.storeElsewhere = !filter.storeElsewhere,
			() -> "Items you could keep outside the bank (leprechaun, seed vault, POH, pets), grouped by place. Some POH spots need the whole set");
		y += BUTTON_HEIGHT + BUTTON_GAP;
		option(columns[0], y, () -> "Save as tag", () -> false, () -> onSaveAsTag.run(),
			() -> !filter.active() ? "Turn on a filter first: saves the items it shows as a new Bank Tags tab" : "Save the items shown as a new Bank Tags tab");
		option(columns[2], y, () -> "Clear all", () -> false, filter::clear, () -> "Turn every filter off");
		y += BUTTON_HEIGHT;

		contentWidth = DOLL_WIDTH + COLUMN_GAP + PANEL_WIDTH;
		contentHeight = Math.max(DOLL_HEIGHT, y);
	}

	private int statRow(String label, BankFilter.Stat[] stats, int from, int to, int x, int y)
	{
		if (label != null)
		{
			labels.add(new Label(label, x, y));
		}
		y += LABEL_HEIGHT;
		for (int i = from; i < to; i++)
		{
			BankFilter.Stat stat = stats[i];
			Rectangle area = new Rectangle(x + (i - from) * (BUTTON_WIDTH + BUTTON_GAP), y, BUTTON_WIDTH, BUTTON_HEIGHT);
			controls.add(new Control(area, () -> stat.label, -1, () -> filter.weight(stat) > 0,
				() -> filter.cycle(stat),
				() -> filter.weight(stat) == 0 ? "Rank by " + stat.description + " (click again to weigh it more)"
					: filter.weight(stat) < BankFilter.MAX_WEIGHT ? "Counts x" + filter.weight(stat) + " in the total: click for x" + (filter.weight(stat) + 1)
					: "Counts x" + BankFilter.MAX_WEIGHT + " in the total: click to turn off",
				() -> filter.weight(stat)));
		}
		return y + BUTTON_HEIGHT + BUTTON_GAP + 2;
	}

	private void option(int x, int y, Supplier<String> label, BooleanSupplier on, Runnable click, Supplier<String> tooltip)
	{
		controls.add(new Control(new Rectangle(x, y, WIDE_BUTTON_WIDTH, BUTTON_HEIGHT), label, -1, on, click, tooltip));
	}

	void setOnSaveAsTag(Runnable onSaveAsTag)
	{
		this.onSaveAsTag = onSaveAsTag;
	}

	void setOnChange(Runnable onChange)
	{
		this.onChange = onChange;
	}

	BankFilter filter()
	{
		return filter;
	}

	boolean isOpen()
	{
		return open;
	}

	void toggleOpen()
	{
		setOpen(!open);
	}

	/** Closing the window also turns its filters off, so nothing is hidden out of sight. */
	void setOpen(boolean open)
	{
		this.open = open;
		dragOffset = null;
		if (!open)
		{
			filter.clear();
			activity = null;
			switchStyles.clear();
			searchFocused = false;
			searchText = "";
		}
		onChange.run();
	}

	void setBankOpen(boolean bankOpen)
	{
		this.bankOpen = bankOpen;
		// Called on every bank relayout, which happens mid-drag too: only a closed bank ends a drag.
		if (!bankOpen)
		{
			dragOffset = null;
			searchFocused = false;
		}
	}

	/** Filters and setups don't apply while Bank Tags is laying the bank out; the title says so. */
	void setPaused(boolean paused)
	{
		this.paused = paused;
	}

	private boolean showing()
	{
		return open && bankOpen;
	}

	@Override
	public Dimension render(Graphics2D g)
	{
		if (!showing())
		{
			return null;
		}
		Rectangle bounds = bounds();

		g.setColor(BACKGROUND);
		g.fillRect(bounds.x, bounds.y, bounds.width, bounds.height);
		BufferedImage background = sprite(SPRITE_BACKGROUND);
		if (background != null)
		{
			tile(g, background, bounds);
		}
		drawBorder(g, bounds);

		// Title bar
		Rectangle title = titleBar(bounds);
		g.setColor(DIVIDER);
		g.drawLine(title.x, title.y + title.height, title.x + title.width, title.y + title.height);
		g.setFont(FontManager.getRunescapeBoldFont());
		FontMetrics fm = g.getFontMetrics();
		String titleText = paused ? TITLE + " (paused)" : TITLE;
		shadowText(g, titleText, title.x + (title.width - fm.stringWidth(titleText)) / 2,
			title.y + (title.height + fm.getAscent()) / 2 - 2, ORANGE);

		Rectangle close = closeButton(bounds);
		BufferedImage closeImage = sprite(mouse != null && close.contains(mouse) ? SPRITE_CLOSE_HOVER : SPRITE_CLOSE);
		if (closeImage != null)
		{
			g.drawImage(closeImage, close.x, close.y, null);
		}

		Point tabsOrigin = contentOrigin(bounds);
		g.setFont(FontManager.getRunescapeSmallFont());
		Control hoveredTab = null;
		for (Control control : tabButtons)
		{
			Rectangle r = new Rectangle(control.area);
			r.translate(tabsOrigin.x, tabsOrigin.y);
			boolean over = mouse != null && r.contains(mouse);
			hoveredTab = over ? control : hoveredTab;
			drawButton(g, r, control, over);
		}
		g.setColor(DIVIDER);
		g.drawLine(tabsOrigin.x, tabsOrigin.y + TAB_HEIGHT + 3, tabsOrigin.x + contentWidth, tabsOrigin.y + TAB_HEIGHT + 3);

		Point origin = new Point(tabsOrigin.x, tabsOrigin.y + TAB_SPACE);
		if (tab == Tab.SETUPS)
		{
			int y = origin.y + notesTop + 11;
			drawSearch(g, origin);
			drawList(g, origin);
			List<String> lines = activity == null ? List.of("Pick an activity to see the best gear you own for it.")
				: activeSetup() == null ? List.of(activity + " has no " + mainStyle.toLowerCase() + " setup.") : notes;
			FontMetrics small = g.getFontMetrics();
			for (String note : lines)
			{
				for (String line : wrap(note, small, contentWidth))
				{
					shadowText(g, line, origin.x, y, Color.WHITE);
					y += 14;
				}
			}
		}
		for (Label label : labels)
		{
			shadowText(g, label.text, origin.x + label.x, origin.y + label.y + 11, ORANGE);
		}

		Control hovered = hoveredTab;
		for (Control control : controls)
		{
			if (!control.visible.getAsBoolean())
			{
				continue;
			}
			Rectangle r = new Rectangle(control.area);
			r.translate(origin.x, origin.y);
			boolean over = mouse != null && r.contains(mouse);
			if (over)
			{
				hovered = control;
			}
			if (control.sprite >= 0)
			{
				drawTile(g, r, control);
			}
			else
			{
				drawButton(g, r, control, over);
			}
		}
		if (hovered != null && dragOffset == null)
		{
			tooltipManager.add(new Tooltip(hovered.tooltip.get()));
		}
		return null;
	}

	private void drawTile(Graphics2D g, Rectangle r, Control control)
	{
		BufferedImage tile = sprite(control.on.getAsBoolean() ? SPRITE_TILE_SELECTED : SPRITE_TILE);
		if (tile != null)
		{
			g.drawImage(tile, r.x, r.y, r.width, r.height, null);
		}
		BufferedImage icon = sprite(control.sprite);
		if (icon != null)
		{
			g.drawImage(icon, r.x + (r.width - icon.getWidth()) / 2, r.y + (r.height - icon.getHeight()) / 2, null);
		}
	}

	private void drawButton(Graphics2D g, Rectangle r, Control control, boolean over)
	{
		boolean on = control.on.getAsBoolean();
		g.setColor(on ? BUTTON_ON : over ? BUTTON_HOVER : BUTTON);
		g.fillRect(r.x, r.y, r.width, r.height);
		g.setColor(BUTTON_LIGHT);
		g.drawLine(r.x + 1, r.y + 1, r.x + r.width - 2, r.y + 1);
		g.drawLine(r.x + 1, r.y + 1, r.x + 1, r.y + r.height - 2);
		g.setColor(BUTTON_EDGE);
		g.drawRect(r.x, r.y, r.width - 1, r.height - 1);
		String text = control.label.get();
		FontMetrics fm = g.getFontMetrics();
		int textY = r.y + (r.height + fm.getAscent()) / 2 - 1;
		int badge = control.badge.getAsInt();
		if (badge > 1)
		{
			String weight = "x" + badge;
			int weightWidth = fm.stringWidth(weight);
			int textX = r.x + (r.width - weightWidth - 2 - fm.stringWidth(text)) / 2;
			shadowText(g, text, textX, textY, Color.WHITE);
			shadowText(g, weight, r.x + r.width - weightWidth - 3, textY, Color.YELLOW);
			return;
		}
		shadowText(g, text, r.x + (r.width - fm.stringWidth(text)) / 2, textY, on ? Color.WHITE : ORANGE);
	}

	/** Splits text into lines no wider than {@code width}, at spaces; later lines are indented. */
	private static List<String> wrap(String text, FontMetrics fm, int width)
	{
		List<String> lines = new ArrayList<>();
		StringBuilder line = new StringBuilder();
		for (String word : text.split(" "))
		{
			String next = line.length() == 0 ? word : line + " " + word;
			if (fm.stringWidth(next) > width && line.length() > 0)
			{
				lines.add(line.toString());
				line = new StringBuilder("   " + word);
			}
			else
			{
				line = new StringBuilder(next);
			}
		}
		lines.add(line.toString());
		return lines;
	}

	private static void shadowText(Graphics2D g, String text, int x, int y, Color colour)
	{
		g.setColor(Color.BLACK);
		g.drawString(text, x + 1, y + 1);
		g.setColor(colour);
		g.drawString(text, x, y);
	}

	private void drawBorder(Graphics2D g, Rectangle b)
	{
		BufferedImage top = sprite(SpriteID.Steelborder2.EDGE_TOP);
		BufferedImage side = sprite(SpriteID.Steelborder2.EDGE_RIGHT);
		if (top != null)
		{
			for (int x = b.x; x < b.x + b.width; x += top.getWidth())
			{
				int w = Math.min(top.getWidth(), b.x + b.width - x);
				g.drawImage(top, x, b.y, x + w, b.y + top.getHeight(), 0, 0, w, top.getHeight(), null);
				// Bottom edge: the top edge flipped.
				g.drawImage(top, x, b.y + b.height, x + w, b.y + b.height - top.getHeight(), 0, 0, w, top.getHeight(), null);
			}
		}
		if (side != null)
		{
			for (int y = b.y; y < b.y + b.height; y += side.getHeight())
			{
				int h = Math.min(side.getHeight(), b.y + b.height - y);
				g.drawImage(side, b.x + b.width - side.getWidth(), y, b.x + b.width, y + h, 0, 0, side.getWidth(), h, null);
				// Left edge: the right edge flipped.
				g.drawImage(side, b.x + side.getWidth(), y, b.x, y + h, 0, 0, side.getWidth(), h, null);
			}
		}
		int[] corners = {SpriteID.Steelborder.TOP_LEFT, SpriteID.Steelborder.TOP_RIGHT,
			SpriteID.Steelborder.BOTTOM_LEFT, SpriteID.Steelborder.BOTTOM_RIGHT};
		for (int i = 0; i < corners.length; i++)
		{
			BufferedImage c = sprite(corners[i]);
			if (c == null)
			{
				continue;
			}
			int x = i % 2 == 0 ? b.x : b.x + b.width - c.getWidth();
			int y = i < 2 ? b.y : b.y + b.height - c.getHeight();
			g.drawImage(c, x, y, null);
		}
	}

	private static void tile(Graphics2D g, BufferedImage image, Rectangle area)
	{
		Graphics2D clip = (Graphics2D) g.create();
		clip.clipRect(area.x, area.y, area.width, area.height);
		for (int y = area.y; y < area.y + area.height; y += image.getHeight())
		{
			for (int x = area.x; x < area.x + area.width; x += image.getWidth())
			{
				clip.drawImage(image, x, y, null);
			}
		}
		clip.dispose();
	}

	private BufferedImage sprite(int id)
	{
		BufferedImage image = sprites.get(id);
		if (image == null)
		{
			image = spriteManager.getSprite(id, 0);
			if (image != null)
			{
				sprites.put(id, image);
			}
		}
		return image;
	}

	private int borderX()
	{
		BufferedImage side = sprite(SpriteID.Steelborder2.EDGE_RIGHT);
		return side == null ? 6 : side.getWidth();
	}

	private int borderY()
	{
		BufferedImage top = sprite(SpriteID.Steelborder2.EDGE_TOP);
		return top == null ? 6 : top.getHeight();
	}

	private Rectangle bounds()
	{
		int width = contentWidth + PADDING * 2 + borderX() * 2;
		int height = TITLE_HEIGHT + TAB_SPACE + contentHeight + PADDING * 2 + borderY() * 2;
		if (position == null)
		{
			// First time: to the left of the middle of the game view, beside the bank.
			position = new Point(Math.max(0, client.getCanvasWidth() / 2 - 300 - width), Math.max(0, client.getCanvasHeight() / 2 - height / 2));
		}
		int x = Math.max(0, Math.min(position.x, client.getCanvasWidth() - width));
		int y = Math.max(0, Math.min(position.y, client.getCanvasHeight() - height));
		return new Rectangle(x, y, width, height);
	}

	private Point contentOrigin(Rectangle b)
	{
		return new Point(b.x + borderX() + PADDING, b.y + borderY() + TITLE_HEIGHT + PADDING);
	}

	private Rectangle titleBar(Rectangle b)
	{
		return new Rectangle(b.x + borderX(), b.y + borderY(), b.width - borderX() * 2, TITLE_HEIGHT);
	}

	private Rectangle closeButton(Rectangle b)
	{
		Rectangle title = titleBar(b);
		BufferedImage close = sprite(SPRITE_CLOSE);
		int w = close == null ? 16 : close.getWidth();
		int h = close == null ? 16 : close.getHeight();
		return new Rectangle(title.x + title.width - w - 2, title.y + (title.height - h) / 2, w, h);
	}

	// Mouse: the window takes every press inside it, so the game never sees those clicks.

	@Override
	public MouseEvent mousePressed(MouseEvent e)
	{
		if (!showing())
		{
			return e;
		}
		Rectangle b = bounds();
		Point p = e.getPoint();
		if (!b.contains(p))
		{
			// A click anywhere else gives the keys back to the game.
			searchFocused = false;
			return e;
		}
		if (e.getButton() == MouseEvent.BUTTON3 && activityAt(p) != null)
		{
			// Let the game open its menu: the plugin fills it with Select and Pin.
			return e;
		}
		e.consume();
		if (e.getButton() != MouseEvent.BUTTON1)
		{
			return e;
		}
		Rectangle search = searchArea == null || tab != Tab.SETUPS ? null : new Rectangle(searchArea);
		if (search != null)
		{
			Point so = setupsOrigin(b);
			search.translate(so.x, so.y);
		}
		searchFocused = search != null && search.contains(p);
		if (searchFocused)
		{
			return e;
		}
		if (closeButton(b).contains(p))
		{
			setOpen(false);
			return e;
		}
		Point tabsOrigin = contentOrigin(b);
		for (Control control : tabButtons)
		{
			Rectangle r = new Rectangle(control.area);
			r.translate(tabsOrigin.x, tabsOrigin.y);
			if (r.contains(p))
			{
				control.click.run();
				useTab(tab);
				searchFocused = false;
				onChange.run();
				return e;
			}
		}
		Point origin = new Point(tabsOrigin.x, tabsOrigin.y + TAB_SPACE);
		if (tab == Tab.SETUPS && listArea != null && clickList(p, origin))
		{
			onChange.run();
			return e;
		}
		for (Control control : controls)
		{
			if (!control.visible.getAsBoolean())
			{
				continue;
			}
			Rectangle r = new Rectangle(control.area);
			r.translate(origin.x, origin.y);
			if (r.contains(p))
			{
				control.click.run();
				onChange.run();
				return e;
			}
		}
		// Anywhere that isn't a button drags the window, like the title bar of a desktop window.
		dragOffset = new Point(p.x - b.x, p.y - b.y);
		return e;
	}

	@Override
	public MouseEvent mouseDragged(MouseEvent e)
	{
		mouse = e.getPoint();
		if (dragOffset != null)
		{
			position = new Point(e.getX() - dragOffset.x, e.getY() - dragOffset.y);
			e.consume();
		}
		return e;
	}

	@Override
	public MouseEvent mouseReleased(MouseEvent e)
	{
		if (dragOffset != null)
		{
			dragOffset = null;
			e.consume();
			return e;
		}
		return consumeInside(e);
	}

	@Override
	public MouseEvent mouseClicked(MouseEvent e)
	{
		return consumeInside(e);
	}

	@Override
	public MouseEvent mouseMoved(MouseEvent e)
	{
		mouse = e.getPoint();
		return e;
	}

	@Override
	public MouseEvent mouseEntered(MouseEvent e)
	{
		return e;
	}

	@Override
	public MouseEvent mouseExited(MouseEvent e)
	{
		mouse = null;
		return e;
	}

	// Keys: only while the search box has focus. Every key is taken then, so nothing typed
	// reaches chat or moves the camera.

	@Override
	public void keyTyped(KeyEvent e)
	{
		if (!typing())
		{
			return;
		}
		char c = e.getKeyChar();
		if (c >= ' ' && c != KeyEvent.CHAR_UNDEFINED && c != 127 && searchText.length() < SEARCH_MAX)
		{
			searchText = searchText + c;
			listScroll = 0;
		}
		e.consume();
	}

	@Override
	public void keyPressed(KeyEvent e)
	{
		if (!typing())
		{
			return;
		}
		switch (e.getKeyCode())
		{
			case KeyEvent.VK_BACK_SPACE:
				if (!searchText.isEmpty())
				{
					searchText = searchText.substring(0, searchText.length() - 1);
					listScroll = 0;
				}
				break;
			case KeyEvent.VK_ESCAPE:
				// First clears the text, then lets go of the keys.
				if (searchText.isEmpty())
				{
					searchFocused = false;
				}
				searchText = "";
				listScroll = 0;
				break;
			case KeyEvent.VK_ENTER:
			{
				List<String> list = activities();
				if (!list.isEmpty())
				{
					select(list.get(0));
				}
				searchFocused = false;
				break;
			}
			default:
				break;
		}
		e.consume();
	}

	@Override
	public void keyReleased(KeyEvent e)
	{
		if (typing())
		{
			e.consume();
		}
	}

	private boolean typing()
	{
		return searchFocused && showing() && tab == Tab.SETUPS;
	}

	/** True while the mouse is over the window, so the game's menu can be emptied there. */
	boolean isMouseOver()
	{
		return showing() && mouse != null && bounds().contains(mouse);
	}

	private MouseEvent consumeInside(MouseEvent e)
	{
		if (showing() && bounds().contains(e.getPoint()))
		{
			e.consume();
		}
		return e;
	}
}
