package nz.tate.bankimprovements;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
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
class FilterWindow extends Overlay implements MouseListener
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
	private Setups.Setup selectedSetup;
	private final java.util.Set<Setups.Setup> switches = new java.util.HashSet<>();
	private int ways = 3;
	static final int MAX_WAYS = 8;
	private int notesTop;
	private volatile List<String> notes = new ArrayList<>();
	private int contentWidth;
	private int contentHeight;

	private Runnable onChange = () -> { };
	private boolean open;
	private boolean bankOpen;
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

	/** Builds the Setups tab from the bundled setups, grouped by raid or boss. */
	void setSetups(List<Setups.Setup> setups)
	{
		useTab(Tab.SETUPS);
		controls.clear();
		labels.clear();
		int y = 0;
		int column = 0;
		String group = null;
		for (Setups.Setup setup : setups)
		{
			if (!setup.group.equals(group))
			{
				if (group != null)
				{
					y += BUTTON_HEIGHT + BUTTON_GAP + 2;
				}
				group = setup.group;
				labels.add(new Label(group, 0, y));
				y += LABEL_HEIGHT;
				column = 0;
			}
			else if (column == 3)
			{
				column = 0;
				y += BUTTON_HEIGHT + BUTTON_GAP;
			}
			controls.add(new Control(new Rectangle(column * (WIDE_BUTTON_WIDTH + BUTTON_GAP), y, WIDE_BUTTON_WIDTH, BUTTON_HEIGHT),
				() -> setup.name, -1, () -> selectedSetup == setup,
				() -> selectedSetup = selectedSetup == setup ? null : setup,
				() -> selectedSetup == setup ? "Stop showing this setup" : "Show the best gear you own for " + setup.title()));
			column++;
		}
		y += BUTTON_HEIGHT + BUTTON_GAP + 4;

		// Switches: other setups of the main setup's group, swapped to N items at a time.
		labels.add(new Label("Switch to (shown after the main setup)", 0, y));
		y += LABEL_HEIGHT;
		Map<String, Integer> columnInGroup = new HashMap<>();
		for (Setups.Setup setup : setups)
		{
			int c = columnInGroup.merge(setup.group, 1, Integer::sum) - 1;
			Control control = new Control(new Rectangle(c * (WIDE_BUTTON_WIDTH + BUTTON_GAP), y, WIDE_BUTTON_WIDTH, BUTTON_HEIGHT),
				() -> setup.name, -1, () -> switches.contains(setup),
				() ->
				{
					if (!switches.remove(setup))
					{
						switches.add(setup);
					}
				},
				() -> (switches.contains(setup) ? "Stop showing " : "Show ") + ways + " items to switch to " + setup.name);
			control.visible = () -> selectedSetup != null && selectedSetup != setup && selectedSetup.group.equals(setup.group);
			controls.add(control);
		}
		y += BUTTON_HEIGHT + BUTTON_GAP;
		controls.add(new Control(new Rectangle(0, y, WIDE_BUTTON_WIDTH, BUTTON_HEIGHT),
			() -> ways + "-way", -1, () -> false,
			() -> ways = ways % MAX_WAYS + 1,
			() -> "Items per switch: click to cycle 1 to " + MAX_WAYS));
		y += BUTTON_HEIGHT + BUTTON_GAP + 6;
		notesTop = y;
		// Room for a note per slot.
		contentHeight = Math.max(contentHeight, notesTop + (Setups.SLOT_ORDER.size() + 6) * 14);
		useTab(tab);
	}

	/** The switch setups to show with the main one, each as {@link #ways()} items. */
	List<Setups.Setup> activeSwitches()
	{
		Setups.Setup main = activeSetup();
		List<Setups.Setup> active = new ArrayList<>();
		for (Setups.Setup s : switches)
		{
			if (main != null && s != main && s.group.equals(main.group))
			{
				active.add(s);
			}
		}
		active.sort(java.util.Comparator.comparing(s -> s.name));
		return active;
	}

	int ways()
	{
		return ways;
	}

	/** The setup to show, or null when the Setups tab isn't in use. */
	Setups.Setup activeSetup()
	{
		return open && tab == Tab.SETUPS ? selectedSetup : null;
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
			() -> "Click to cycle: any, tradeable, untradeable");
		option(columns[1], y, () -> filter.hands.label, () -> filter.hands != BankFilter.Hands.ANY,
			() -> filter.hands = BankFilter.Hands.values()[(filter.hands.ordinal() + 1) % BankFilter.Hands.values().length],
			() -> "Click to cycle: either setup, 1-handed weapon + shield, 2-handed weapon (no shield)");
		option(columns[2], y, () -> BankFilter.PRICE_LABELS[filter.priceStep], () -> filter.priceStep > 0,
			() -> filter.priceStep = (filter.priceStep + 1) % BankFilter.PRICE_STEPS.length,
			() -> "Click to cycle the lowest GE price per item");
		y += BUTTON_HEIGHT + BUTTON_GAP;
		option(columns[0], y, () -> "F2P only", () -> filter.freeToPlayOnly,
			() -> filter.freeToPlayOnly = !filter.freeToPlayOnly, () -> "Only free-to-play items");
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
			selectedSetup = null;
			switches.clear();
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
		}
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
		shadowText(g, TITLE, title.x + (title.width - fm.stringWidth(TITLE)) / 2,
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
			List<String> lines = selectedSetup == null ? List.of("Pick a setup to see the best gear you own for it.") : notes;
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
			return e;
		}
		e.consume();
		if (e.getButton() != MouseEvent.BUTTON1)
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
				onChange.run();
				return e;
			}
		}
		Point origin = new Point(tabsOrigin.x, tabsOrigin.y + TAB_SPACE);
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
