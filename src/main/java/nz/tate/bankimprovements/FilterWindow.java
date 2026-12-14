package nz.tate.bankimprovements;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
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
 * The bank filter window: a game-style window, drawn with the game's own sprites, holding
 * toggle icons. With any turned on the bank shows only items matching one of them.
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

	// Equipment tab spacing: 36px tiles with small gaps.
	private static final int TILE = 36;
	private static final int CELL_X = 41;
	private static final int CELL_Y = 39;
	private static final int GRID_COLUMNS = 3;
	private static final int GRID_ROWS = 5;
	private static final int TITLE_HEIGHT = 24;
	private static final int PADDING = 10;
	private static final int MIN_INNER_WIDTH = 150;
	private static final String TITLE = "Bank filters";
	private static final Color TITLE_COLOUR = new Color(0xff981f);
	private static final Color BACKGROUND = new Color(0x3e3529);
	private static final Color DIVIDER = new Color(0x2a241b);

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

	private final Set<Slot> selected = EnumSet.noneOf(Slot.class);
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
	}

	void setOnChange(Runnable onChange)
	{
		this.onChange = onChange;
	}

	/** The game slot indexes turned on, empty when not filtering. */
	Set<Integer> selectedSlots()
	{
		Set<Integer> slots = new java.util.HashSet<>();
		for (Slot slot : selected)
		{
			slots.add(slot.slotIdx);
		}
		return slots;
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
		if (!open && !selected.isEmpty())
		{
			selected.clear();
			onChange.run();
		}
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
		int textX = title.x + (title.width - fm.stringWidth(TITLE)) / 2;
		int textY = title.y + (title.height + fm.getAscent()) / 2 - 2;
		g.setColor(Color.BLACK);
		g.drawString(TITLE, textX + 1, textY + 1);
		g.setColor(TITLE_COLOUR);
		g.drawString(TITLE, textX, textY);

		Rectangle close = closeButton(bounds);
		BufferedImage closeImage = sprite(mouse != null && close.contains(mouse) ? SPRITE_CLOSE_HOVER : SPRITE_CLOSE);
		if (closeImage != null)
		{
			g.drawImage(closeImage, close.x, close.y, null);
		}

		// Slot toggles
		Slot hovered = null;
		for (Slot slot : Slot.values())
		{
			Rectangle r = tileBounds(bounds, slot);
			BufferedImage tile = sprite(selected.contains(slot) ? SPRITE_TILE_SELECTED : SPRITE_TILE);
			if (tile != null)
			{
				g.drawImage(tile, r.x, r.y, r.width, r.height, null);
			}
			BufferedImage icon = sprite(slot.sprite);
			if (icon != null)
			{
				g.drawImage(icon, r.x + (r.width - icon.getWidth()) / 2, r.y + (r.height - icon.getHeight()) / 2, null);
			}
			if (mouse != null && r.contains(mouse))
			{
				hovered = slot;
			}
		}
		if (hovered != null && dragOffset == null)
		{
			tooltipManager.add(new Tooltip((selected.contains(hovered) ? "Hide " : "Show only ") + hovered.label.toLowerCase() + " items"));
		}
		return null;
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
		int gridWidth = (GRID_COLUMNS - 1) * CELL_X + TILE;
		int gridHeight = (GRID_ROWS - 1) * CELL_Y + TILE;
		int width = Math.max(MIN_INNER_WIDTH, gridWidth + PADDING * 2) + borderX() * 2;
		int height = TITLE_HEIGHT + gridHeight + PADDING * 2 + borderY() * 2;
		if (position == null)
		{
			// First time: to the left of the middle of the game view, beside the bank.
			position = new Point(Math.max(0, client.getCanvasWidth() / 2 - 420), Math.max(0, client.getCanvasHeight() / 2 - height / 2));
		}
		int x = Math.max(0, Math.min(position.x, client.getCanvasWidth() - width));
		int y = Math.max(0, Math.min(position.y, client.getCanvasHeight() - height));
		return new Rectangle(x, y, width, height);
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

	private Rectangle tileBounds(Rectangle b, Slot slot)
	{
		int gridWidth = (GRID_COLUMNS - 1) * CELL_X + TILE;
		int left = b.x + (b.width - gridWidth) / 2;
		int top = b.y + borderY() + TITLE_HEIGHT + PADDING;
		return new Rectangle(left + slot.column * CELL_X, top + slot.row * CELL_Y, TILE, TILE);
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
		log.info("[BANKDBG] FILTER press at {},{} button {} (window {},{})", p.x - b.x, p.y - b.y, e.getButton(), b.x, b.y);
		if (e.getButton() != MouseEvent.BUTTON1)
		{
			return e;
		}
		if (closeButton(b).contains(p))
		{
			setOpen(false);
			return e;
		}
		for (Slot slot : Slot.values())
		{
			if (tileBounds(b, slot).contains(p))
			{
				if (!selected.remove(slot))
				{
					selected.add(slot);
				}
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
			log.debug("[BANKDBG] FILTER drag to {}", position);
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
