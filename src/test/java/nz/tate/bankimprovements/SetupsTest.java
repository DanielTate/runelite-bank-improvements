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

	private static List<String> picks(Setups.Result<String> r)
	{
		return r.picks.stream().map(e -> e.getKey() + "=" + e.getValue()).collect(Collectors.toList());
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
		List<String> bank = Arrays.asList("Fire cape", "Dragon defender (t)", "Abyssal whip", "Infernal cape", "Barrows gloves", "Dragon claws");
		Setups.Result<String> r = Setups.pick(setup("Melee"), bank, s -> s, s -> false);
		assertEquals(Arrays.asList("cape=Infernal cape", "weapon=Abyssal whip", "shield=Dragon defender (t)", "hands=Barrows gloves", "spec=Dragon claws"), picks(r));
		assertTrue(r.missing.contains("head"));
	}

	@Test
	public void twoHandedWeaponMeansNoShield()
	{
		List<String> bank = Arrays.asList("Twisted bow", "Twisted buckler");
		Setups.Result<String> r = Setups.pick(setup("Ranged"), bank, s -> s, "Twisted bow"::equals);
		assertEquals(Arrays.asList("weapon=Twisted bow"), picks(r));
		assertFalse("shield isn't missing, it's not wanted", r.missing.contains("shield"));
	}
}
