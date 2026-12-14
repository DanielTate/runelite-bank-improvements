package nz.tate.bankimprovements;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.Test;

public class BankFilterTest
{
	private static BankFilter.Info gear(int slot, double rangedStrength)
	{
		BankFilter.Info i = new BankFilter.Info();
		i.equipable = true;
		i.slot = slot;
		i.rangedStrength = rangedStrength;
		i.tradeable = true;
		return i;
	}

	@Test
	public void slotsOrTogetherAndStatNarrows()
	{
		BankFilter f = new BankFilter();
		f.slots.add(10);
		f.slots.add(9);
		assertTrue(f.matches(gear(10, 0)));
		assertTrue(f.matches(gear(9, 0)));
		assertFalse(f.matches(gear(0, 5)));

		f.stat = BankFilter.Stat.RANGED_STRENGTH;
		assertFalse("boots without ranged strength drop out", f.matches(gear(10, 0)));
		assertTrue(f.matches(gear(10, 2)));
	}

	@Test
	public void nonGearNeverMatchesAStat()
	{
		BankFilter f = new BankFilter();
		f.stat = BankFilter.Stat.WEIGHT;
		assertFalse(f.matches(new BankFilter.Info()));
		assertTrue(f.matches(gear(10, 0)));
	}

	@Test
	public void bestFirstAndOnePerSlot()
	{
		BankFilter f = new BankFilter();
		f.stat = BankFilter.Stat.RANGED_STRENGTH;
		f.bestPerSlot = true;
		List<BankFilter.Info> items = new ArrayList<>(Arrays.asList(gear(10, 2), gear(0, 3), gear(10, 5), gear(0, 1)));
		items.sort(f.order());
		List<BankFilter.Info> kept = f.keepBest(items, i -> i);
		assertEquals(Arrays.asList(5.0, 3.0), kept.stream().map(i -> i.rangedStrength).collect(Collectors.toList()));
	}

	@Test
	public void lighterFirstForWeight()
	{
		BankFilter f = new BankFilter();
		f.stat = BankFilter.Stat.WEIGHT;
		BankFilter.Info heavy = gear(4, 0);
		heavy.weight = 9;
		BankFilter.Info negative = gear(4, 0);
		negative.weight = -4.5;
		List<BankFilter.Info> items = new ArrayList<>(Arrays.asList(heavy, negative));
		items.sort(f.order());
		assertEquals(negative, items.get(0));
	}

	@Test
	public void handsAndTradeAndPrice()
	{
		BankFilter f = new BankFilter();
		BankFilter.Info bow = gear(BankFilter.WEAPON_SLOT, 0);
		bow.twoHanded = true;
		bow.price = 2_000_000;
		f.hands = BankFilter.Hands.ONE;
		assertFalse(f.matches(bow));
		f.hands = BankFilter.Hands.TWO;
		assertTrue(f.matches(bow));
		f.trade = BankFilter.Trade.UNTRADEABLE;
		assertFalse(f.matches(bow));
		f.trade = BankFilter.Trade.ANY;
		f.priceStep = 3;
		assertFalse(f.matches(bow));
		f.priceStep = 2;
		assertTrue(f.matches(bow));
	}
}
