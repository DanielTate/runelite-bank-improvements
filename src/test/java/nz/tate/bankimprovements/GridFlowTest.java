package nz.tate.bankimprovements;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.Test;

public class GridFlowTest
{
	private static Set<Integer> cells(int... rowCol)
	{
		Set<Integer> out = new HashSet<>();
		for (int i = 0; i < rowCol.length; i += 2)
		{
			out.add(GridFlow.cell(rowCol[i], rowCol[i + 1]));
		}
		return out;
	}

	private static Set<Integer> block(int row, int column, int width, int height)
	{
		Set<Integer> out = new HashSet<>();
		for (int r = row; r < row + height; r++)
		{
			for (int c = column; c < column + width; c++)
			{
				out.add(GridFlow.cell(r, c));
			}
		}
		return out;
	}

	private static List<int[]> itemCells(List<GridFlow.Slot> slots)
	{
		List<int[]> out = new ArrayList<>();
		for (GridFlow.Slot s : slots)
		{
			if (!s.blank)
			{
				out.add(new int[]{s.row, s.column});
			}
		}
		return out;
	}

	private static Set<Integer> blankCells(List<GridFlow.Slot> slots)
	{
		Set<Integer> out = new HashSet<>();
		for (GridFlow.Slot s : slots)
		{
			if (s.blank)
			{
				out.add(GridFlow.cell(s.row, s.column));
			}
		}
		return out;
	}

	@Test
	public void itemsFillRowsWithNoBlanks()
	{
		List<int[]> items = itemCells(GridFlow.flow(4, 6, Collections.emptySet(), Collections.emptySet()));
		assertEquals(6, items.size());
		assertArrayEqual(new int[]{0, 0}, items.get(0));
		assertArrayEqual(new int[]{0, 3}, items.get(3));
		assertArrayEqual(new int[]{1, 1}, items.get(5));
	}

	@Test
	public void blockStaysABlockWhateverTheItemCount()
	{
		Set<Integer> block = block(0, 4, 3, 5);
		for (int items = 0; items < 80; items++)
		{
			List<GridFlow.Slot> slots = GridFlow.flow(12, items, Collections.emptySet(), block);
			assertTrue("every block cell shows with " + items + " items", blankCells(slots).containsAll(block));
			for (int[] item : itemCells(slots))
			{
				assertFalse("no item inside the block", block.contains(GridFlow.cell(item[0], item[1])));
			}
			assertEquals(items, itemCells(slots).size());
		}
	}

	@Test
	public void blankColumnIsEmptyInEveryRow()
	{
		List<GridFlow.Slot> slots = GridFlow.flow(4, 10, new HashSet<>(Arrays.asList(1)), Collections.emptySet());
		for (int[] item : itemCells(slots))
		{
			assertTrue(item[1] != 1);
		}
		// 10 items in 3 free columns: rows 0-3, column 1 blank in each.
		assertTrue(blankCells(slots).containsAll(cells(0, 1, 1, 1, 2, 1, 3, 1)));
	}

	@Test
	public void everyColumnBlankIsIgnored()
	{
		List<GridFlow.Slot> slots = GridFlow.flow(2, 3, new HashSet<>(Arrays.asList(0, 1)), Collections.emptySet());
		assertEquals(3, itemCells(slots).size());
	}

	@Test
	public void blanksBelowTheItemsStillShow()
	{
		List<GridFlow.Slot> slots = GridFlow.flow(4, 2, Collections.emptySet(), cells(3, 2));
		assertTrue(blankCells(slots).contains(GridFlow.cell(3, 2)));
	}

	@Test
	public void freeCellsBeforeSkipsBlanks()
	{
		Set<Integer> blanks = cells(0, 1);
		Set<Integer> cols = new HashSet<>(Arrays.asList(3));
		// Row 0: c0 free, c1 blank, c2 free, c3 column. Row 1: c0 free, c1 free.
		assertEquals(0, GridFlow.freeCellsBefore(4, cols, blanks, 0, 0));
		assertEquals(1, GridFlow.freeCellsBefore(4, cols, blanks, 0, 2));
		assertEquals(2, GridFlow.freeCellsBefore(4, cols, blanks, 1, 0));
		assertEquals(4, GridFlow.freeCellsBefore(4, cols, blanks, 1, 2));
	}

	/** Simulates insert mode as seen in game: the dragged item lands just before the target. */
	private static List<Integer> insert(List<Integer> order, int dragged, int target)
	{
		List<Integer> out = new ArrayList<>(order);
		out.remove(Integer.valueOf(dragged));
		out.add(out.indexOf(target), dragged);
		return out;
	}

	/** Insert mode can't put an item after the last one: the very end isn't reachable. */
	private static boolean reachable(List<Integer> tab, int dragged, int want)
	{
		int others = tab.contains(dragged) ? tab.size() - 1 : tab.size();
		boolean alreadyLast = tab.indexOf(dragged) == tab.size() - 1;
		return want < others || alreadyLast;
	}

	@Test
	public void dropLandsAtTheWantedIndexWithinATab()
	{
		List<Integer> tab = Arrays.asList(10, 11, 12, 13, 14, 15);
		for (int dragged : tab)
		{
			for (int want = 0; want < tab.size(); want++)
			{
				if (!reachable(tab, dragged, want))
				{
					continue;
				}
				int target = GridFlow.dropTarget(tab, dragged, want);
				List<Integer> after = target == GridFlow.NO_MOVE ? tab : insert(tab, dragged, target);
				assertEquals("item " + dragged + " to index " + want, want, after.indexOf(dragged));
			}
		}
	}

	@Test
	public void dropFromAnotherTabLandsAtTheWantedIndex()
	{
		List<Integer> tab = Arrays.asList(10, 11, 12, 13);
		for (int from : new int[]{2, 30})
		{
			for (int want = 0; want < tab.size(); want++)
			{
				int target = GridFlow.dropTarget(tab, from, want);
				List<Integer> all = new ArrayList<>(tab);
				all.add(from < 10 ? 0 : all.size(), from);
				List<Integer> moved = insert(all, from, target);
				moved.retainAll(new ArrayList<Integer>()
				{{
					addAll(tab);
					add(from);
				}});
				assertEquals("from " + from + " to " + want, want, moved.indexOf(from));
			}
		}
	}

	/** Cell of each item, by item, after laying out {@code order}. */
	private static java.util.Map<Integer, Integer> cellsByItem(List<Integer> order, int columns, Set<Integer> blanks)
	{
		java.util.Map<Integer, Integer> out = new java.util.HashMap<>();
		List<int[]> cells = itemCells(GridFlow.flow(columns, order.size(), Collections.emptySet(), blanks));
		for (int i = 0; i < order.size(); i++)
		{
			out.put(order.get(i), GridFlow.cell(cells.get(i)[0], cells.get(i)[1]));
		}
		return out;
	}

	@Test
	public void swapBlankKeepsEveryOtherItemInPlace()
	{
		int columns = 5;
		List<Integer> order = new ArrayList<>();
		for (int i = 0; i < 17; i++)
		{
			order.add(100 + i);
		}
		Set<Integer> blanks = cells(0, 2, 1, 4, 2, 0, 3, 3);
		java.util.Map<Integer, Integer> before = cellsByItem(order, columns, blanks);

		for (int blank : new ArrayList<>(blanks))
		{
			for (int dragged : order)
			{
				// The item goes to the blank's cell, the blank to the item's old cell.
				Set<Integer> after = new HashSet<>(blanks);
				after.remove(blank);
				after.add(before.get(dragged));
				int index = GridFlow.freeCellsBefore(columns, Collections.emptySet(), after,
					GridFlow.rowOf(blank), GridFlow.columnOf(blank));
				if (!reachable(order, dragged, index))
				{
					continue;
				}
				int target = GridFlow.dropTarget(order, dragged, index);
				List<Integer> moved = target == GridFlow.NO_MOVE ? order : insert(order, dragged, target);

				java.util.Map<Integer, Integer> now = cellsByItem(moved, columns, after);
				assertEquals("dragged item lands on the blank", blank, (int) now.get(dragged));
				for (int other : order)
				{
					if (other != dragged)
					{
						assertEquals("item " + other + " stays put", before.get(other), now.get(other));
					}
				}
			}
		}
	}

	private static void assertArrayEqual(int[] expected, int[] actual)
	{
		assertEquals(Arrays.toString(expected), Arrays.toString(actual));
	}
}
