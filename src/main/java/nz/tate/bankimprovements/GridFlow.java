package nz.tate.bankimprovements;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * Lays a tab's items into a grid around blank cells that stay where they were put.
 *
 * A tab's blanks are fixed grid cells (row, column), plus blank columns that are empty in every
 * row. Items fill the free cells in reading order, so adding, removing or moving items never
 * moves a blank, and a block of blanks always stays a block.
 */
final class GridFlow
{
	/** Columns are 0..63, so a cell packs into one int. */
	static final int MAX_COLUMNS = 64;

	private GridFlow()
	{
	}

	static int cell(int row, int column)
	{
		return row * MAX_COLUMNS + column;
	}

	static int rowOf(int cell)
	{
		return cell / MAX_COLUMNS;
	}

	static int columnOf(int cell)
	{
		return cell % MAX_COLUMNS;
	}

	/** One grid position in the result: an item (in order) or a blank. */
	static final class Slot
	{
		final int row;
		final int column;
		final boolean blank;
		/** For blanks: part of a blank column rather than a single blank cell. */
		final boolean columnBlank;

		Slot(int row, int column, boolean blank, boolean columnBlank)
		{
			this.row = row;
			this.column = column;
			this.blank = blank;
			this.columnBlank = columnBlank;
		}
	}

	/**
	 * Positions for {@code items} items and every blank that should show: blanks between items,
	 * and blanks below the last item down to the lowest blank cell. Items come out in order.
	 */
	static List<Slot> flow(int columns, int items, Set<Integer> blankColumns, Set<Integer> blankCells)
	{
		Set<Integer> cols = usable(columns, blankColumns);
		int lowestBlankRow = -1;
		for (int c : blankCells)
		{
			if (columnOf(c) < columns)
			{
				lowestBlankRow = Math.max(lowestBlankRow, rowOf(c));
			}
		}

		List<Slot> out = new ArrayList<>();
		int placed = 0;
		int lastItemRow = -1;
		for (int row = 0; ; row++)
		{
			if (placed == items && row > Math.max(lowestBlankRow, lastItemRow))
			{
				return out;
			}
			for (int column = 0; column < columns; column++)
			{
				if (cols.contains(column))
				{
					out.add(new Slot(row, column, true, true));
				}
				else if (blankCells.contains(cell(row, column)))
				{
					out.add(new Slot(row, column, true, false));
				}
				else if (placed < items)
				{
					out.add(new Slot(row, column, false, false));
					placed++;
					lastItemRow = row;
				}
			}
		}
	}

	/**
	 * How many item cells come before {@code (row, column)} in reading order: the index an item
	 * must have in its tab to be drawn in that cell.
	 */
	static int freeCellsBefore(int columns, Set<Integer> blankColumns, Set<Integer> blankCells, int row, int column)
	{
		Set<Integer> cols = usable(columns, blankColumns);
		int free = 0;
		for (int r = 0; r <= row; r++)
		{
			for (int c = 0; c < columns && (r < row || c < column); c++)
			{
				if (!cols.contains(c) && !blankCells.contains(cell(r, c)))
				{
					free++;
				}
			}
		}
		return free;
	}

	/** Blank columns that fit, but never every column, or nothing could be placed. */
	static Set<Integer> usable(int columns, Set<Integer> blankColumns)
	{
		int fitting = 0;
		for (int c : blankColumns)
		{
			if (c < columns)
			{
				fitting++;
			}
		}
		return fitting < columns ? blankColumns : Collections.emptySet();
	}

	/** Result of {@link #dropTarget}: nothing to send, the item is already in place. */
	static final int NO_MOVE = -1;

	/**
	 * Which bank slot to drop an item on, in insert mode, so it ends up at index {@code index}
	 * among the target tab's items.
	 *
	 * Insert mode moves the dragged item into the target's slot and shifts the items between.
	 * Seen in game (2026-12-14, recorded): boots in slot 132 dropped on slot 135 ended in slot
	 * 135, the target moved back to 134. So from a lower slot it lands just after the target,
	 * from a higher slot just before it.
	 *
	 * @param tabSlots the target tab's item slots in order, which may include the dragged item
	 * @param dragged the dragged item's slot
	 * @param index where the item should end up among the tab's other items
	 * @return the slot to drop on, or {@link #NO_MOVE}
	 */
	static int dropTarget(List<Integer> tabSlots, int dragged, int index)
	{
		List<Integer> others = new ArrayList<>(tabSlots);
		boolean sameTab = others.remove(Integer.valueOf(dragged));
		int n = others.size();
		if (n == 0)
		{
			return NO_MOVE;
		}
		int k = Math.min(index, n);
		if (k < n && dragged > others.get(k))
		{
			return others.get(k);
		}
		if (k > 0 && dragged < others.get(k - 1))
		{
			return others.get(k - 1);
		}
		// Same tab: already there. From another tab the very start (from a lower slot) or end
		// (from a higher slot) can't be reached exactly, so get as close as insert mode allows.
		return sameTab ? NO_MOVE : others.get(Math.min(k, n - 1));
	}
}
