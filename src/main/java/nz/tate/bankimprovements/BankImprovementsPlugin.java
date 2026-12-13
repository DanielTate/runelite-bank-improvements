package nz.tate.bankimprovements;

import com.google.inject.Provides;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.inject.Inject;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Client;
import net.runelite.api.ScriptID;
import net.runelite.api.events.ScriptCallbackEvent;
import net.runelite.api.events.ScriptPostFired;
import net.runelite.api.events.WidgetClosed;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.VarClientID;
import net.runelite.api.widgets.Widget;
import net.runelite.api.widgets.WidgetSizeMode;
import net.runelite.api.widgets.WidgetType;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.game.ItemManager;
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

	@Inject
	private Client client;

	@Inject
	private ClientThread clientThread;

	@Inject
	private BankImprovementsConfig config;

	@Inject
	private ItemManager itemManager;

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
		clientThread.invokeLater(() ->
		{
			apply(0, true);
			restoreContainers();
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
		}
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

		// Search results are one best-first list, so tab headers, separator lines and empty-slot
		// fillers are hidden while searching and shown again once the search is cleared.
		if (search == null)
		{
			for (Widget w : hiddenForSearch)
			{
				w.setHidden(false);
			}
			hiddenForSearch.clear();
		}

		List<Widget> visible = new ArrayList<>();
		for (Widget child : children)
		{
			if (child == null || child.isSelfHidden())
			{
				continue;
			}
			if (search != null && !isItem(child))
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
		Comparator<Widget> bankOrder = Comparator.comparingInt(Widget::getOriginalY).thenComparingInt(Widget::getOriginalX);
		if (search != null)
		{
			// Searching: best matches first, bank order between equal matches.
			visible.sort(Comparator.comparingInt((Widget w) -> searchRank(search, w)).thenComparing(bankOrder));
		}
		else
		{
			visible.sort(bankOrder);
		}

		int firstX = Integer.MAX_VALUE;
		int firstY = Integer.MAX_VALUE;
		for (Widget w : visible)
		{
			if (isItem(w))
			{
				firstX = Math.min(firstX, w.getOriginalX());
				firstY = Math.min(firstY, w.getOriginalY());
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
					// Sorted search results start from the top row, not the best match's old row.
					rowY = search != null ? firstY + SEARCH_TOP_GAP : w.getOriginalY() + shift;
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
				int rowEnd = firstX + columns * COLUMN_WIDTH - ROW_GAP;
				if (inSection && w.getType() == WidgetType.RECTANGLE && w.getOriginalY() == lastOriginalRowY)
				{
					// Fills the empty slots after a tab's last item: move it to follow the new last
					// item and run to the new row end. The section carries on after it.
					int x = firstX + column * COLUMN_WIDTH;
					w.setOriginalX(x);
					w.setOriginalY(rowY);
					w.setOriginalWidth(Math.max(0, rowEnd - x));
					w.revalidate();
					continue;
				}
				if (inSection)
				{
					shift = rowY - lastOriginalRowY;
					inSection = false;
				}
				w.setOriginalY(w.getOriginalY() + shift);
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

		int scrollHeight = Math.max(newEnd + bottomPadding, items.getHeight());
		items.setScrollHeight(scrollHeight);
		int scrollY = Math.min(items.getScrollY(), Math.max(0, scrollHeight - items.getHeight()));
		items.setScrollY(scrollY);
		items.revalidateScroll();
		// Redraw the scrollbar for the new height, outside the script that is running now.
		clientThread.invokeLater(() ->
			client.runScript(ScriptID.UPDATE_SCROLLBAR, InterfaceID.Bankmain.SCROLLBAR, InterfaceID.Bankmain.ITEMS, scrollY));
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

	private String itemName(int itemId)
	{
		return itemManager.getItemComposition(itemManager.canonicalize(itemId)).getName();
	}

	private static boolean isItem(Widget w)
	{
		return w.getItemId() > -1 && w.getType() == WidgetType.GRAPHIC;
	}
}
