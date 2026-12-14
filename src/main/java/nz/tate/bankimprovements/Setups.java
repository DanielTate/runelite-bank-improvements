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
		/** Stat weights (BankFilter.Stat names) for slots where nothing listed is owned. */
		Map<String, Integer> aim = new LinkedHashMap<>();
		/** Sets worn instead of the listed items, such as void. */
		List<GearSet> sets = new ArrayList<>();

		String title()
		{
			return group + " - " + name;
		}
	}

	/**
	 * A set of items that only works as a whole (void). It's used when every slot of it is
	 * owned, unless the regular pick for an "unless" slot is one of the items listed there.
	 */
	static final class GearSet
	{
		String name;
		Map<String, List<String>> slots = new LinkedHashMap<>();
		Map<String, List<String>> unless = new LinkedHashMap<>();
	}

	/** The game's equipment slot index for each slot key. */
	static final Map<String, Integer> SLOT_INDEX = Map.ofEntries(
		Map.entry("head", 0), Map.entry("cape", 1), Map.entry("neck", 2), Map.entry("weapon", 3),
		Map.entry("body", 4), Map.entry("shield", 5), Map.entry("legs", 7), Map.entry("hands", 9),
		Map.entry("feet", 10), Map.entry("ring", 12), Map.entry("ammo", 13));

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
		/** Slots filled by the setup's stat goal rather than its list. */
		final java.util.Set<String> suggested = new java.util.HashSet<>();
		/** The set used instead of the listed items, or null. */
		String setUsed;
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

	static <T> Result<T> pick(Setup setup, List<T> owned, Function<T, String> name, Function<T, BankFilter.Info> info)
	{
		Result<T> result = new Result<>();
		Map<String, T> picked = new LinkedHashMap<>();
		for (String slot : SLOT_ORDER)
		{
			List<String> wanted = setup.slots.getOrDefault(slot, Collections.emptyList());
			T best = best(wanted, owned, name);
			if (best != null)
			{
				picked.put(slot, best);
			}
		}

		for (GearSet set : setup.sets)
		{
			Map<String, T> setPicks = new LinkedHashMap<>();
			for (Map.Entry<String, List<String>> slot : set.slots.entrySet())
			{
				T item = best(slot.getValue(), owned, name);
				if (item != null)
				{
					setPicks.put(slot.getKey(), item);
				}
			}
			boolean complete = setPicks.size() == set.slots.size();
			boolean beaten = false;
			for (Map.Entry<String, List<String>> slot : set.unless.entrySet())
			{
				T current = picked.get(slot.getKey());
				beaten |= current != null && slot.getValue().stream().anyMatch(l -> nameMatches(l, name.apply(current)));
			}
			if (complete && !beaten)
			{
				picked.putAll(setPicks);
				result.setUsed = set.name;
				break;
			}
		}

		T weapon = picked.get("weapon");
		BankFilter goal = goal(setup);
		if (weapon == null && goal != null)
		{
			weapon = suggest(goal, "weapon", owned, info, picked);
			if (weapon != null)
			{
				picked.put("weapon", weapon);
				result.suggested.add("weapon");
			}
		}
		result.twoHanded = weapon != null && info.apply(weapon).twoHanded;

		for (String slot : SLOT_ORDER)
		{
			boolean listed = !setup.slots.getOrDefault(slot, Collections.emptyList()).isEmpty()
				|| setup.sets.stream().anyMatch(set -> set.slots.containsKey(slot));
			if (!listed || slot.equals("shield") && result.twoHanded)
			{
				continue;
			}
			T item = picked.get(slot);
			if (item == null && goal != null)
			{
				item = suggest(goal, slot, owned, info, picked);
				if (item != null)
				{
					picked.put(slot, item);
					result.suggested.add(slot);
				}
			}
			if (item == null)
			{
				result.missing.add(slot);
				continue;
			}
			result.picks.add(Map.entry(slot, item));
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

	/** The setup's gear by slot, without spec weapons. */
	static <T> Map<String, T> bySlot(Result<T> result)
	{
		Map<String, T> slots = new LinkedHashMap<>();
		for (Map.Entry<String, T> pick : result.picks)
		{
			if (!pick.getKey().equals("spec"))
			{
				slots.put(pick.getKey(), pick.getValue());
			}
		}
		return slots;
	}

	/**
	 * The items to swap in, at most {@code ways} of them, to go from the base setup to the
	 * switch setup. The weapon comes first (it's what changes the style), then pieces of a set
	 * both use that differ (a void helm: the set's bonus needs it, whatever its stats), then
	 * the slots that gain most for the switch's stat goal.
	 */
	static <T> List<Map.Entry<String, T>> switchItems(Result<T> base, Result<T> target, Setup targetSetup, int ways, Function<T, BankFilter.Info> info)
	{
		Map<String, T> from = bySlot(base);
		Map<String, T> to = bySlot(target);
		BankFilter goal = goal(targetSetup);
		java.util.Set<String> setSlots = new java.util.HashSet<>();
		if (target.setUsed != null && target.setUsed.equals(base.setUsed))
		{
			for (GearSet set : targetSetup.sets)
			{
				if (set.name.equals(target.setUsed))
				{
					setSlots.addAll(set.slots.keySet());
				}
			}
		}
		List<Map.Entry<String, T>> candidates = new ArrayList<>();
		for (Map.Entry<String, T> slot : to.entrySet())
		{
			if (slot.getValue() != from.get(slot.getKey()))
			{
				candidates.add(slot);
			}
		}
		java.util.function.ToDoubleFunction<Map.Entry<String, T>> gain = e ->
		{
			if (goal == null)
			{
				return 0;
			}
			T old = from.get(e.getKey());
			return goal.score(info.apply(e.getValue())) - (old == null ? 0 : goal.score(info.apply(old)));
		};
		java.util.function.ToIntFunction<Map.Entry<String, T>> must = e ->
			e.getKey().equals("weapon") ? 0 : setSlots.contains(e.getKey()) ? 1 : 2;
		candidates.sort(java.util.Comparator.comparingInt(must).thenComparing(java.util.Comparator.comparingDouble(gain).reversed()));
		return candidates.subList(0, Math.min(ways, candidates.size()));
	}

	private static BankFilter goal(Setup setup)
	{
		if (setup.aim.isEmpty())
		{
			return null;
		}
		BankFilter filter = new BankFilter();
		setup.aim.forEach((stat, weight) -> filter.weights.put(BankFilter.Stat.valueOf(stat), weight));
		return filter;
	}

	/** The owned item for the slot with the best stat-goal total, if any scores above 0. */
	private static <T> T suggest(BankFilter goal, String slot, List<T> owned, Function<T, BankFilter.Info> info, Map<String, T> picked)
	{
		int index = SLOT_INDEX.get(slot);
		T best = null;
		double bestScore = 0;
		for (T item : owned)
		{
			BankFilter.Info i = info.apply(item);
			if (!i.equipable || i.slot != index || picked.containsValue(item))
			{
				continue;
			}
			double score = goal.score(i);
			if (score > bestScore)
			{
				best = item;
				bestScore = score;
			}
		}
		return best;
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
