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

	private static BankFilter.Info priced(boolean tradeable, long ge, int alch)
	{
		BankFilter.Info i = new BankFilter.Info();
		i.tradeable = tradeable;
		i.price = ge;
		i.highAlch = alch;
		return i;
	}

	@Test
	public void alchOverGeKeepsOnlyItemsWorthAlching()
	{
		BankFilter f = new BankFilter();
		f.alchOverGe = true;
		assertTrue(f.active());
		assertTrue(f.matches(priced(true, 1000, 1500)));
		assertFalse("equal is not higher", f.matches(priced(true, 1500, 1500)));
		assertFalse(f.matches(priced(true, 2000, 1500)));
		assertFalse("no GE price (untradeable)", f.matches(priced(false, 0, 1500)));
		assertFalse("tradeable but no price known", f.matches(priced(true, 0, 1500)));
		assertFalse("untradeable with a price", f.matches(priced(false, 100, 1500)));
		f.alchOverGe = false;
		assertTrue(f.matches(priced(true, 2000, 1500)));
	}

	@Test
	public void alchOverGeSortsByMarginAndLabelsIt()
	{
		BankFilter f = new BankFilter();
		f.alchOverGe = true;
		assertTrue(f.sorts());
		assertTrue(f.hasLabels());
		List<BankFilter.Info> items = new ArrayList<>(Arrays.asList(
			priced(true, 1000, 1100), priced(true, 50_000, 72_500), priced(true, 10, 2000)));
		items.sort(f.order());
		assertEquals(Arrays.asList(22_500L, 1990L, 100L),
			items.stream().map(BankFilter.Info::alchMargin).collect(Collectors.toList()));
		assertEquals("+22.5k", f.label(items.get(0)));
		assertEquals("+1.9k", f.label(items.get(1)));
		assertEquals("+100", f.label(items.get(2)));
		// keepBest only applies to stats: nothing dropped.
		assertEquals(3, f.keepBest(items, i -> i).size());
	}

	@Test
	public void statsStillWinOverAlchOrdering()
	{
		BankFilter f = new BankFilter();
		f.alchOverGe = true;
		f.cycle(BankFilter.Stat.RANGED_STRENGTH);
		BankFilter.Info a = gear(3, 10);
		a.price = 100;
		a.highAlch = 5000;
		BankFilter.Info b = gear(3, 50);
		b.price = 100;
		b.highAlch = 200;
		List<BankFilter.Info> items = new ArrayList<>(Arrays.asList(a, b));
		items.sort(f.order());
		assertEquals(b, items.get(0));
		assertEquals("+50", f.label(b));
	}

	@Test
	public void geHighlightIsNotAFilter()
	{
		BankFilter f = new BankFilter();
		f.geHighlight = true;
		assertFalse("highlight alone hides nothing", f.active());
		assertFalse(f.sorts());
		assertTrue(f.matches(priced(false, 0, 0)));
		f.clear();
		assertFalse(f.geHighlight);
	}

	@Test
	public void tradeFilter()
	{
		BankFilter f = new BankFilter();
		f.trade = BankFilter.Trade.TRADEABLE;
		assertTrue(f.matches(priced(true, 0, 0)));
		assertFalse(f.matches(priced(false, 0, 0)));
		f.trade = BankFilter.Trade.UNTRADEABLE;
		assertFalse(f.matches(priced(true, 0, 0)));
		assertTrue(f.matches(priced(false, 0, 0)));
	}

	@Test
	public void shortNumbers()
	{
		assertEquals("0", BankFilter.shortNumber(0));
		assertEquals("999", BankFilter.shortNumber(999));
		assertEquals("1.0k", BankFilter.shortNumber(1000));
		assertEquals("99.9k", BankFilter.shortNumber(99_949));
		assertEquals("100k", BankFilter.shortNumber(100_000));
		assertEquals("999k", BankFilter.shortNumber(999_999));
		assertEquals("1.0m", BankFilter.shortNumber(1_000_000));
		assertEquals("1.9m", BankFilter.shortNumber(1_999_999));
		assertEquals("1.9k", BankFilter.shortNumber(1999));
		assertEquals("12m", BankFilter.shortNumber(12_345_678));
		assertEquals("2147m", BankFilter.shortNumber(Integer.MAX_VALUE));
	}

	private static BankFilter.Info priced(long price, int quantity, int highAlch)
	{
		BankFilter.Info i = new BankFilter.Info();
		i.tradeable = true;
		i.price = price;
		i.quantity = quantity;
		i.highAlch = highAlch;
		return i;
	}

	@Test
	public void byValueSortsWholeStacksAndLabelsThem()
	{
		BankFilter f = new BankFilter();
		f.byValue = true;
		assertTrue(f.active());
		assertTrue(f.sorts());
		BankFilter.Info coins = priced(1, 2_500_000, 0);
		BankFilter.Info whip = priced(1_500_000, 1, 0);
		BankFilter.Info junk = priced(0, 5, 0);
		List<BankFilter.Info> items = new ArrayList<>(Arrays.asList(whip, junk, coins));
		items.sort(f.order());
		assertEquals(Arrays.asList(coins, whip, junk), items);
		assertEquals("2.5m", f.label(coins));
		assertEquals(null, f.label(junk));
	}

	@Test
	public void natureRuneComesOffTheAlchMargin()
	{
		BankFilter f = new BankFilter();
		f.alchOverGe = true;
		f.natureRunePrice = 100;
		BankFilter.Info small = priced(500, 1, 560);
		BankFilter.Info big = priced(500, 1, 900);
		assertTrue(f.matches(small));
		assertEquals("+60", f.label(small));
		f.countNatureRune = true;
		assertFalse("60 margin is a loss after the rune", f.matches(small));
		assertTrue(f.matches(big));
		assertEquals("+300", f.label(big));
	}

	@Test
	public void duplicatesKeepVersionsTogether()
	{
		BankFilter f = new BankFilter();
		f.duplicates = true;
		BankFilter.Info a1 = priced(10, 1, 0);
		a1.variantGroup = 7;
		a1.variants = 2;
		BankFilter.Info b = priced(10, 1, 0);
		b.variantGroup = 3;
		b.variants = 2;
		BankFilter.Info a2 = priced(10, 1, 0);
		a2.variantGroup = 7;
		a2.variants = 2;
		BankFilter.Info single = priced(10, 1, 0);
		single.variants = 1;
		BankFilter.Info placeholder = priced(10, 0, 0);
		placeholder.variants = 2;
		placeholder.placeholder = true;
		assertFalse(f.matches(single));
		assertFalse(f.matches(placeholder));
		List<BankFilter.Info> items = new ArrayList<>(Arrays.asList(a1, b, a2));
		items.sort(f.order());
		assertEquals(Arrays.asList(b, a1, a2), items);
		assertFalse("no label of its own", f.hasLabels());
	}

	@Test
	public void storeElsewhereGroupsByPlace()
	{
		Storage.Place vault = new Storage.Place();
		vault.name = "Seed vault";
		vault.shortName = "Vault";
		Storage.Place lep = new Storage.Place();
		lep.name = "Leprechaun";
		lep.shortName = "Tools";
		BankFilter f = new BankFilter();
		f.storeElsewhere = true;
		BankFilter.Info seed = priced(10, 1, 0);
		seed.storedAt = vault;
		BankFilter.Info rake = priced(10, 1, 0);
		rake.storedAt = lep;
		BankFilter.Info other = priced(10, 1, 0);
		assertFalse(f.matches(other));
		assertTrue(f.matches(seed));
		List<BankFilter.Info> items = new ArrayList<>(Arrays.asList(seed, rake));
		items.sort(f.order());
		assertEquals(Arrays.asList(rake, seed), items);
		assertEquals("Vault", f.label(seed));
		f.clear();
		assertFalse(f.active());
	}
}
