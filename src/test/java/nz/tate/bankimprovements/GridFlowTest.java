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

	/**
	 * Simulates insert mode as recorded in game: the dragged item takes the target's slot and
	 * the items between shift (slot 132 dropped on 135 ended in 135, the target in 134).
	 */
	private static List<Integer> insert(List<Integer> order, int dragged, int target)
	{
		List<Integer> out = new ArrayList<>(order);
		int to = out.indexOf(target);
		out.remove(Integer.valueOf(dragged));
		out.add(to, dragged);
		return out;
	}

	/** Within a tab every index is reachable. */
	private static boolean reachable(List<Integer> tab, int dragged, int want)
	{
		return true;
	}

	@Test
	public void recordedBootsMove()
	{
		// Recorded: tab slots 94..219, boots in slot 132 wanted at index 40. Aimed at slot 135,
		// the game put the boots in slot 135 (index 41, one late). The simulator must agree...
		List<Integer> tab = new ArrayList<>();
		for (int slot = 94; slot <= 219; slot++)
		{
			tab.add(slot);
		}
		assertEquals(41, insert(tab, 132, 135).indexOf(132));
		// ...and the right aim is slot 134, which lands them at index 40.
		int target = GridFlow.dropTarget(tab, 132, 40);
		assertEquals(134, target);
		assertEquals(40, insert(tab, 132, target).indexOf(132));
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
		// From a later slot (e.g. untabbed items), every index but the very end is reachable.
		for (int want = 0; want < tab.size(); want++)
		{
			int target = GridFlow.dropTarget(tab, 30, want);
			List<Integer> all = new ArrayList<>(tab);
			all.add(30);
			assertEquals(want, insert(all, 30, target).indexOf(30));
		}
		// From an earlier slot, every index but the very start is reachable.
		for (int want = 1; want <= tab.size(); want++)
		{
			int target = GridFlow.dropTarget(tab, 2, want);
			List<Integer> all = new ArrayList<>();
			all.add(2);
			all.addAll(tab);
			assertEquals(want, insert(all, 2, target).indexOf(2));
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
