package nz.tate.bankimprovements;

import com.google.gson.Gson;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Gear setups for raids and bosses, bundled with the plugin (setups.json, researched from the
 * wiki; the plugin never looks anything up). Each slot lists items best first, and the best one
 * the player owns is picked.
 */
final class Setups
{
	/** Slot keys in setups.json, in the order picks are shown: like the equipment tab. */
	static final List<String> SLOT_ORDER = List.of("head", "cape", "neck", "ammo", "weapon", "body", "shield", "legs", "hands", "feet", "ring");

	static final class Setup
	{
		String group;
		String name;
		Map<String, List<String>> slots = new LinkedHashMap<>();
		List<String> specs = new ArrayList<>();

		String title()
		{
			return group + " - " + name;
		}
	}

	static final class File
	{
		String source;
		List<Setup> setups = new ArrayList<>();
	}

	/** What a setup comes to from the items given. */
	static final class Result<T>
	{
		/** Slot (or "spec") and the owned item picked, in display order. */
		final List<Map.Entry<String, T>> picks = new ArrayList<>();
		/** Slots the setup lists items for but none of them were found. */
		final List<String> missing = new ArrayList<>();
		/** True when the weapon picked is 2-handed, so no shield is wanted. */
		boolean twoHanded;
	}

	private Setups()
	{
	}

	static File load(Gson gson)
	{
		try (InputStream in = Setups.class.getResourceAsStream("setups.json");
			Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8))
		{
			return gson.fromJson(reader, File.class);
		}
		catch (Exception e)
		{
			throw new IllegalStateException("Couldn't read setups.json", e);
		}
	}

	/**
	 * Whether an item's game name is the listed name, ignoring case. Variants written in
	 * brackets after the name also count ("Dragon defender (t)", "Amulet of fury (or)"); a
	 * listed variant that should rank higher is simply listed first.
	 */
	static boolean nameMatches(String listed, String actual)
	{
		if (actual == null)
		{
			return false;
		}
		String l = listed.toLowerCase(Locale.ROOT);
		String a = actual.toLowerCase(Locale.ROOT);
		return a.equals(l) || a.startsWith(l + " (");
	}

	static <T> Result<T> pick(Setup setup, List<T> owned, Function<T, String> name, Predicate<T> twoHanded)
	{
		Result<T> result = new Result<>();
		Map<String, T> picked = new LinkedHashMap<>();
		for (String slot : SLOT_ORDER)
		{
			List<String> wanted = setup.slots.getOrDefault(slot, Collections.emptyList());
			if (wanted.isEmpty())
			{
				continue;
			}
			if (slot.equals("shield") && result.twoHanded)
			{
				continue;
			}
			T best = best(wanted, owned, name);
			if (best == null)
			{
				result.missing.add(slot);
				continue;
			}
			picked.put(slot, best);
			result.picks.add(Map.entry(slot, best));
			if (slot.equals("weapon"))
			{
				result.twoHanded = twoHanded.test(best);
			}
		}
		for (String spec : setup.specs)
		{
			T item = best(Collections.singletonList(spec), owned, name);
			if (item != null && !picked.containsValue(item))
			{
				picked.put("spec:" + spec, item);
				result.picks.add(Map.entry("spec", item));
			}
		}
		return result;
	}

	private static <T> T best(List<String> wanted, List<T> owned, Function<T, String> name)
	{
		for (String listed : wanted)
		{
			for (T item : owned)
			{
				if (nameMatches(listed, name.apply(item)))
				{
					return item;
				}
			}
		}
		return null;
	}
}
