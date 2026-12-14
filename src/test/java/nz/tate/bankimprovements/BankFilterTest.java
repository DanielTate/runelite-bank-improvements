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

		f.weights.put(BankFilter.Stat.RANGED_STRENGTH, 1);
		assertFalse("boots without ranged strength drop out", f.matches(gear(10, 0)));
		assertTrue(f.matches(gear(10, 2)));
	}

	@Test
	public void nonGearNeverMatchesAStat()
	{
		BankFilter f = new BankFilter();
		f.weights.put(BankFilter.Stat.WEIGHT, 1);
		assertFalse(f.matches(new BankFilter.Info()));
		assertTrue(f.matches(gear(10, 0)));
	}

	@Test
	public void bestFirstAndOnePerSlot()
	{
		BankFilter f = new BankFilter();
		f.weights.put(BankFilter.Stat.RANGED_STRENGTH, 1);
		f.bestPerSlot = true;
		List<BankFilter.Info> items = new ArrayList<>(Arrays.asList(gear(10, 2), gear(0, 3), gear(10, 5), gear(0, 1)));
		items.sort(f.order());
		List<BankFilter.Info> kept = f.keepBest(items, i -> i);
		assertEquals(Arrays.asList(5.0, 3.0), kept.stream().map(i -> i.rangedStrength).collect(Collectors.toList()));
	}

	private static BankFilter.Info strength(int slot, boolean twoHanded, double str)
	{
		BankFilter.Info i = gear(slot, 0);
		i.twoHanded = twoHanded;
		i.strength = str;
		return i;
	}

	private static List<Double> bestStrength(BankFilter.Info... items)
	{
		BankFilter f = new BankFilter();
		f.weights.put(BankFilter.Stat.STRENGTH, 1);
		f.bestPerSlot = true;
		List<BankFilter.Info> list = new ArrayList<>(Arrays.asList(items));
		list.sort(f.order());
		return f.keepBest(list, i -> i).stream().map(i -> i.strength).collect(Collectors.toList());
	}

	@Test
	public void twoHandedNeverComesWithAShield()
	{
		int w = BankFilter.WEAPON_SLOT;
		int s = BankFilter.SHIELD_SLOT;
		// Halberd 72 vs rapier 89 + shield 7: the 1-handed setup wins.
		assertEquals(Arrays.asList(89.0, 7.0), bestStrength(strength(w, true, 72), strength(w, false, 89), strength(s, false, 7)));
		// 2-handed 110 vs 89 + 7: the 2-handed weapon wins and the shield goes.
		assertEquals(Arrays.asList(110.0), bestStrength(strength(w, true, 110), strength(w, false, 89), strength(s, false, 7)));
		// No 1-handed weapon: shield 7 alone loses to the halberd.
		assertEquals(Arrays.asList(72.0), bestStrength(strength(w, true, 72), strength(s, false, 7)));
	}

	@Test
	public void weightedTotalLetsAllRoundGearWin()
	{
		// Amulet of strength: +10 str. Fury: +8 str, +10 every attack, +15 every defence.
		BankFilter.Info strengthAmulet = strength(2, false, 10);
		BankFilter.Info fury = strength(2, false, 8);
		fury.slashAttack = 10;
		fury.slashDefence = 15;
		BankFilter f = new BankFilter();
		f.cycle(BankFilter.Stat.STRENGTH);
		assertTrue(f.score(strengthAmulet) > f.score(fury));
		f.cycle(BankFilter.Stat.SLASH_DEFENCE);
		assertTrue(f.score(fury) > f.score(strengthAmulet));
		f.cycle(BankFilter.Stat.STRENGTH);
		f.cycle(BankFilter.Stat.STRENGTH);
		assertEquals(3, f.weight(BankFilter.Stat.STRENGTH));
		f.cycle(BankFilter.Stat.STRENGTH);
		assertEquals("a fourth click turns it off", 0, f.weight(BankFilter.Stat.STRENGTH));
	}

	@Test
	public void bestPerSlotFillsSlotsWithoutThePickedStats()
	{
		BankFilter f = new BankFilter();
		f.cycle(BankFilter.Stat.STRENGTH);
		BankFilter.Info dragonLegs = gear(7, 0);
		dragonLegs.slashDefence = 60;
		BankFilter.Info runeLegs = gear(7, 0);
		runeLegs.slashDefence = 50;
		assertFalse("without best per slot, no strength means not shown", f.matches(dragonLegs));
		f.bestPerSlot = true;
		assertTrue(f.matches(dragonLegs));
		List<BankFilter.Info> list = new ArrayList<>(Arrays.asList(runeLegs, dragonLegs));
		list.sort(f.order());
		assertEquals(Arrays.asList(dragonLegs), f.keepBest(list, i -> i));

		BankFilter.Info robe = gear(7, 0);
		robe.strength = -5;
		assertFalse("worse than wearing nothing", f.matches(robe));
	}

	@Test
	public void lighterFirstForWeight()
	{
		BankFilter f = new BankFilter();
		f.weights.put(BankFilter.Stat.WEIGHT, 1);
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
		BankFilter.Info shield = gear(BankFilter.SHIELD_SLOT, 0);
		f.hands = BankFilter.Hands.ONE;
		assertFalse(f.matches(bow));
		assertTrue(f.matches(shield));
		assertTrue("other slots are unaffected", f.matches(gear(0, 0)));
		f.hands = BankFilter.Hands.TWO;
		assertTrue(f.matches(bow));
		assertFalse(f.matches(shield));
		f.trade = BankFilter.Trade.UNTRADEABLE;
		assertFalse(f.matches(bow));
		f.trade = BankFilter.Trade.ANY;
		f.priceStep = 3;
		assertFalse(f.matches(bow));
		f.priceStep = 2;
		assertTrue(f.matches(bow));
		f.freeToPlayOnly = true;
		bow.members = true;
		assertFalse(f.matches(bow));
	}
}
