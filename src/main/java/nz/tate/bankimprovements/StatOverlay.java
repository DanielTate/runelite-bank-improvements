package nz.tate.bankimprovements;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import javax.inject.Inject;
import net.runelite.api.widgets.WidgetItem;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.overlay.WidgetItemOverlay;

/** Draws the picked filter stat on each bank item, bottom right, where nothing else is drawn. */
class StatOverlay extends WidgetItemOverlay
{
	private static final Color VALUE = new Color(0x00ff80);
	private static final Color SELLABLE = new Color(60, 200, 60, 200);
	private static final Color SELLABLE_FILL = new Color(60, 200, 60, 45);
	private static final Color UNSELLABLE = new Color(220, 60, 60, 200);
	private static final Color UNSELLABLE_FILL = new Color(220, 60, 60, 45);

	private final BankImprovementsPlugin plugin;

	@Inject
	StatOverlay(BankImprovementsPlugin plugin)
	{
		this.plugin = plugin;
		showOnBank();
	}

	@Override
	public void renderItemOverlay(Graphics2D g, int itemId, WidgetItem item)
	{
		Boolean sellable = plugin.geSellable(item.getWidget());
		if (sellable != null)
		{
			Rectangle b = item.getCanvasBounds();
			g.setColor(sellable ? SELLABLE_FILL : UNSELLABLE_FILL);
			g.fillRect(b.x, b.y, b.width, b.height);
			g.setColor(sellable ? SELLABLE : UNSELLABLE);
			g.drawRect(b.x, b.y, b.width - 1, b.height - 1);
		}
		String label = plugin.statLabel(item.getWidget());
		if (label == null)
		{
			return;
		}
		Rectangle r = item.getCanvasBounds();
		g.setFont(FontManager.getRunescapeSmallFont());
		int x = r.x + r.width - g.getFontMetrics().stringWidth(label);
		int y = r.y + r.height;
		g.setColor(Color.BLACK);
		g.drawString(label, x + 1, y + 1);
		g.setColor(VALUE);
		g.drawString(label, x, y);
	}
}
