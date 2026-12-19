package nz.tate.bankimprovements;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.google.gson.Gson;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.Test;

public class SetupsTest
{
	private static Setups.Setup setup(String name)
	{
		return Setups.load(new Gson()).setups.stream().filter(s -> s.name.equals(name)).findFirst().orElseThrow();
	}

	/** Test items: "name" or "name|slot|twoHanded|strength|rangedStrength". */
	private static BankFilter.Info info(String item)
	{
		String[] p = item.split("\\|");
		BankFilter.Info i = new BankFilter.Info();
		if (p.length > 1)
		{
			i.equipable = true;
			i.slot = Integer.parseInt(p[1]);
			i.twoHanded = Boolean.parseBoolean(p[2]);
			i.strength = Double.parseDouble(p[3]);
			i.rangedStrength = Double.parseDouble(p[4]);
		}
		return i;
	}

	private static String name(String item)
	{
		return item.split("\\|")[0];
	}

	private static Setups.Result<String> pick(String setup, String... bank)
	{
		return Setups.pick(setup(setup), Arrays.asList(bank), SetupsTest::name, SetupsTest::info);
	}

	private static List<String> picks(Setups.Result<String> r)
	{
		return r.picks.stream().map(e -> e.getKey() + "=" + name(e.getValue())).collect(Collectors.toList());
	}

	@Test
	public void bundledFileLoadsWithEverySlotKnown()
	{
		Setups.File file = Setups.load(new Gson());
		assertFalse(file.setups.isEmpty());
		for (Setups.Setup s : file.setups)
		{
			for (String slot : s.slots.keySet())
			{
				assertTrue(s.title() + " has unknown slot " + slot, Setups.SLOT_ORDER.contains(slot));
			}
		}
	}

	@Test
	public void namesMatchIgnoringCaseAndBracketedVariants()
	{
		assertTrue(Setups.nameMatches("Blade of Saeldor", "Blade of saeldor (c)"));
		assertTrue(Setups.nameMatches("Dragon defender", "Dragon defender (t)"));
		assertFalse(Setups.nameMatches("Dragon defender", "Dragon defender ornament kit"));
		assertFalse(Setups.nameMatches("Fire cape", "Infernal cape"));
	}

	@Test
	public void picksTheBestOwnedItemPerSlot()
	{
		Setups.Result<String> r = pick("Melee", "Fire cape", "Dragon defender (t)", "Abyssal whip", "Infernal cape", "Barrows gloves", "Dragon claws");
		assertEquals(Arrays.asList("cape=Infernal cape", "weapon=Abyssal whip", "shield=Dragon defender (t)", "hands=Barrows gloves", "spec=Dragon claws"), picks(r));
		assertTrue(r.missing.contains("head"));
	}

	@Test
	public void voidIsUsedUnlessBetterBodyArmourIsOwned()
	{
		String[] voidSet = {"Void ranger helm", "Elite void top", "Elite void robe", "Void knight gloves", "Armadyl chestplate"};
		Setups.Result<String> r = pick("Ranged", voidSet);
		assertEquals("Void", r.setUsed);
		assertTrue(picks(r).contains("body=Elite void top"));

		List<String> withMasori = new java.util.ArrayList<>(Arrays.asList(voidSet));
		withMasori.add("Masori body (f)");
		r = pick("Ranged", withMasori.toArray(new String[0]));
		assertEquals(null, r.setUsed);
		assertTrue(picks(r).contains("body=Masori body (f)"));

		r = pick("Ranged", "Elite void top", "Elite void robe", "Void knight gloves");
		assertEquals("no helm, no set", null, r.setUsed);
	}

	@Test
	public void emptySlotsGetTheBestItemForTheGoal()
	{
		// Melee aims at strength: nothing listed for the head, so the strongest helm is suggested.
		Setups.Result<String> r = pick("Melee", "Berserker helm|0|false|3|0", "Rune full helm|0|false|0|0");
		assertTrue(picks(r).contains("head=Berserker helm"));
		assertTrue(r.suggested.contains("head"));
		assertTrue(r.missing.contains("ring"));
	}

	@Test
	public void switchesSwapInTheUsualOrder()
	{
		String[] bank = {
			"Abyssal whip|3|false|82|0", "Dragon defender|5|false|6|0", "Bandos chestplate|4|false|4|0",
			"Barrows gloves|9|false|12|0", "Rune crossbow|3|false|0|0", "Ruby bolts (e)|13|false|0|103",
			"Twisted buckler|5|false|0|0", "Armadyl chestplate|4|false|0|0", "Necklace of anguish|2|false|0|5",
			"Amulet of fury|2|false|8|0"};
		List<String> items = Arrays.asList(bank);
		Setups.Result<String> melee = Setups.pick(setup("Melee"), items, SetupsTest::name, SetupsTest::info);
		Setups.Result<String> ranged = Setups.pick(setup("Ranged"), items, SetupsTest::name, SetupsTest::info);
		java.util.function.IntFunction<List<String>> ways = n -> Setups.switchItems(melee, ranged, setup("Ranged"), n).swaps.stream()
			.map(e -> name(e.getValue())).collect(Collectors.toList());
		assertEquals(Arrays.asList("Rune crossbow"), ways.apply(1));
		// The bolts aren't a switch: melee leaves the ammo slot empty, so they stay worn.
		assertEquals(Arrays.asList("Rune crossbow", "Twisted buckler", "Armadyl chestplate"), ways.apply(3));
		assertEquals(Arrays.asList("Ruby bolts (e)"), Setups.switchItems(melee, ranged, setup("Ranged"), 3).keepWorn.stream()
			.map(e -> name(e.getValue())).collect(Collectors.toList()));
		// Barrows gloves are in both setups, so a full swap is 4 items.
		assertEquals(Arrays.asList("Rune crossbow", "Twisted buckler", "Armadyl chestplate", "Necklace of anguish"), ways.apply(8));
	}

	@Test
	public void voidHelmComesRightAfterTheWeapon()
	{
		String[] voidSet = {"Void melee helm|0|false|0|0", "Void ranger helm|0|false|0|0", "Elite void top|4|false|0|0",
			"Elite void robe|7|false|0|0", "Void knight gloves|9|false|0|0", "Abyssal whip|3|false|82|0",
			"Dragon defender|5|false|6|0", "Dragon hunter crossbow|3|false|0|0", "Twisted buckler|5|false|0|0",
			"Ruby dragon bolts (e)|13|false|0|122"};
		List<String> items = Arrays.asList(voidSet);
		Setups.Result<String> melee = Setups.pick(setup("Melee"), items, SetupsTest::name, SetupsTest::info);
		Setups.Result<String> ranged = Setups.pick(setup("Ranged"), items, SetupsTest::name, SetupsTest::info);
		assertEquals(Arrays.asList("Dragon hunter crossbow", "Void ranger helm", "Twisted buckler"),
			Setups.switchItems(melee, ranged, setup("Ranged"), 3).swaps.stream().map(e -> name(e.getValue())).collect(Collectors.toList()));
	}

	@Test
	public void everySwitchSwapsTheSameSlots()
	{
		String[] bank = {
			"Abyssal whip|3|false|82|0", "Dragon defender|5|false|6|0", "Bandos chestplate|4|false|4|0",
			"Amulet of fury|2|false|8|0", "Dragon boots|10|false|4|0",
			"Rune crossbow|3|false|0|0", "Twisted buckler|5|false|0|0", "Armadyl chestplate|4|false|0|0",
			"Pegasian boots|10|false|0|0",
			"Trident of the swamp|3|false|0|0", "Tome of fire|5|false|0|0", "Occult necklace|2|false|0|0"};
		List<String> items = Arrays.asList(bank);
		Setups.Result<String> melee = Setups.pick(setup("Melee"), items, SetupsTest::name, SetupsTest::info);
		Setups.Result<String> ranged = Setups.pick(setup("Ranged"), items, SetupsTest::name, SetupsTest::info);
		Setups.Result<String> magic = Setups.pick(setup("Magic"), items, SetupsTest::name, SetupsTest::info);
		List<Setups.Switch<String>> plans = Setups.switchItems(melee, Arrays.asList(ranged, magic), Arrays.asList(setup("Ranged"), setup("Magic")), 3);
		java.util.function.Function<Setups.Switch<String>, List<String>> slots = p -> p.swaps.stream().map(e -> e.getKey()).collect(Collectors.toList());
		// Weapon, shield, body: ranged swaps all three; magic has no body, so only two.
		assertEquals(Arrays.asList("weapon", "shield", "body"), slots.apply(plans.get(0)));
		assertEquals(Arrays.asList("weapon", "shield"), slots.apply(plans.get(1)));
	}

	@Test
	public void equallyRankedItemsAreDecidedByTheStatGoal()
	{
		Setups.Setup toa = Setups.load(new Gson()).setups.stream()
			.filter(x -> x.group.equals("Tombs of Amascut") && x.name.equals("Melee")).findFirst().orElseThrow();
		List<String> bank = Arrays.asList("Dragon boots|10|false|4|0", "Aranea boots|10|false|5|0");
		Setups.Result<String> r = Setups.pick(toa, bank, SetupsTest::name, SetupsTest::info);
		assertTrue(picks(r).contains("feet=Aranea boots"));
		assertTrue(Setups.matchesEntry("Dragon boots / Aranea boots", "Aranea boots"));
	}

	@Test
	public void twoHandedWeaponMeansNoShield()
	{
		Setups.Result<String> r = pick("Ranged", "Twisted bow|3|true|0|0", "Twisted buckler");
		assertEquals(Arrays.asList("weapon=Twisted bow"), picks(r));
		assertFalse("shield isn't missing, it's not wanted", r.missing.contains("shield"));
	}

	@Test
	public void everyBossHasItsSetups()
	{
		Map<String, List<String>> styles = Setups.load(new Gson()).setups.stream()
			.filter(s -> "Bosses".equals(s.category))
			.collect(Collectors.groupingBy(s -> s.group, Collectors.mapping(s -> s.name, Collectors.toList())));
		assertEquals(List.of("Ranged", "Melee"), styles.get("Vorkath"));
		assertEquals(3, styles.get("Zulrah").size());
		assertEquals(3, styles.get("General Graardor").size());
		assertEquals(3, styles.get("Kree'arra").size());
		assertEquals(2, styles.get("Commander Zilyana").size());
		assertEquals(3, styles.get("K'ril Tsutsaroth").size());
		for (Setups.Setup s : Setups.load(new Gson()).setups)
		{
			assertTrue(s.title() + " has a weapon", s.slots.containsKey("weapon"));
		}
	}

	@Test
	public void cheapestUpgradeBeatsWhatYouOwn()
	{
		List<String> wanted = List.of("Twisted bow", "Bow of faerdhinen", "Toxic blowpipe", "Magic shortbow");
		Map<String, Long> prices = Map.of("Twisted bow", 1_000_000_000L, "Toxic blowpipe", 3_000_000L, "Magic shortbow", 1_000L);
		java.util.function.ToLongFunction<String> price = n -> prices.getOrDefault(n, 0L);
		Setups.Upgrade u = Setups.cheapestUpgrade(wanted, "Magic shortbow", price);
		assertEquals("Toxic blowpipe", u.name);
		assertEquals(3_000_000L, u.price);
		// Untradeable (no price) entries are skipped, and nothing beats the best.
		assertEquals("Twisted bow", Setups.cheapestUpgrade(wanted, "Toxic blowpipe", price).name);
		assertEquals(null, Setups.cheapestUpgrade(wanted, "Twisted bow", price));
		// Owning nothing listed: the cheapest of all.
		assertEquals("Magic shortbow", Setups.cheapestUpgrade(wanted, null, price).name);
	}
}
