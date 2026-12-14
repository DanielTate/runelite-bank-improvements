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
