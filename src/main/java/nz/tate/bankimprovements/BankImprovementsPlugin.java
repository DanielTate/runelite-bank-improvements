package nz.tate.bankimprovements;

import com.google.inject.Provides;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import javax.inject.Inject;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Client;
import net.runelite.api.ScriptID;
import net.runelite.api.events.ScriptPostFired;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.api.widgets.WidgetType;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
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

	// Keeps a little of the game view visible either side of the bank.
	private static final int VIEW_MARGIN = 16;

	@Inject
	private Client client;

	@Inject
	private ClientThread clientThread;

	@Inject
	private BankImprovementsConfig config;

	@Provides
	BankImprovementsConfig provideConfig(ConfigManager configManager)
	{
		return configManager.getConfig(BankImprovementsConfig.class);
	}

	@Override
	protected void startUp()
	{
		clientThread.invokeLater(() -> widen(true));
	}

	@Override
	protected void shutDown()
	{
		clientThread.invokeLater(() -> apply(0, true));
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
		universe.revalidate();

		if (relayout)
		{
			layoutItems(items, VANILLA_COLUMNS + extraColumns, extra);
		}
	}

	private int fitToView(int extraColumns)
	{
		Widget root = client.getWidget(InterfaceID.Bankmain.INFINITE);
		if (root == null || root.getWidth() <= 0)
		{
			return extraColumns;
		}
		int room = (root.getWidth() - VIEW_MARGIN - UNIVERSE_WIDTH) / COLUMN_WIDTH;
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
	private void layoutItems(Widget items, int columns, int extraWidth)
	{
		Widget[] children = items.getDynamicChildren();
		if (children == null || children.length == 0)
		{
			return;
		}

		List<Widget> visible = new ArrayList<>();
		for (Widget child : children)
		{
			if (child != null && !child.isSelfHidden())
			{
				visible.add(child);
			}
		}
		if (visible.isEmpty())
		{
			return;
		}
		visible.sort(Comparator.comparingInt(Widget::getOriginalY).thenComparingInt(Widget::getOriginalX));

		int firstX = Integer.MAX_VALUE;
		for (Widget w : visible)
		{
			if (isItem(w))
			{
				firstX = Math.min(firstX, w.getOriginalX());
			}
		}
		if (firstX == Integer.MAX_VALUE)
		{
			return;
		}

		int originalEnd = 0;
		for (Widget w : visible)
		{
			originalEnd = Math.max(originalEnd, w.getOriginalY() + w.getOriginalHeight());
		}
		int bottomPadding = Math.max(0, items.getScrollHeight() - originalEnd);

		int shift = 0;
		int column = 0;
		int rowY = 0;
		int lastOriginalRowY = 0;
		boolean inSection = false;
		int newEnd = 0;

		for (Widget w : visible)
		{
			if (isItem(w))
			{
				if (!inSection)
				{
					rowY = w.getOriginalY() + shift;
					column = 0;
					inSection = true;
				}
				else if (column == columns)
				{
					rowY += ROW_HEIGHT;
					column = 0;
				}
				lastOriginalRowY = w.getOriginalY();
				w.setOriginalX(firstX + column * COLUMN_WIDTH);
				w.setOriginalY(rowY);
				column++;
			}
			else
			{
				if (inSection)
				{
					shift = (rowY + ROW_HEIGHT) - (lastOriginalRowY + ROW_HEIGHT);
					inSection = false;
				}
				w.setOriginalY(w.getOriginalY() + shift);
				if (w.getType() == WidgetType.LINE || w.getType() == WidgetType.RECTANGLE)
				{
					w.setOriginalWidth(w.getOriginalWidth() + extraWidth);
				}
			}
			w.revalidate();
			newEnd = Math.max(newEnd, w.getOriginalY() + w.getOriginalHeight());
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

	private static boolean isItem(Widget w)
	{
		return w.getItemId() > -1 && w.getType() == WidgetType.GRAPHIC;
	}
}
