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

		/** "Raids" or "Bosses": the Setups tab's category for this setup. */
		String category;

		String category()
		{
			return category == null ? "Raids" : category;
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
		BankFilter goal = goal(setup);
		java.util.function.ToDoubleFunction<T> score = item -> goal == null ? 0 : goal.score(info.apply(item));
		for (String slot : SLOT_ORDER)
		{
			List<String> wanted = setup.slots.getOrDefault(slot, Collections.emptyList());
			T best = best(wanted, owned, name, score);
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
				T item = best(slot.getValue(), owned, name, score);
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
				beaten |= current != null && slot.getValue().stream().anyMatch(l -> matchesEntry(l, name.apply(current)));
			}
			if (complete && !beaten)
			{
				picked.putAll(setPicks);
				result.setUsed = set.name;
				break;
			}
		}

		T weapon = picked.get("weapon");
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
			T item = best(Collections.singletonList(spec), owned, name, score);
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
	 * The order players swap gear in: a 1-way switch is the weapon, 2-way adds the shield, and
	 * so on towards a full swap. Ranged ammo goes with the weapon, which can't fire without it.
	 */
	static final List<String> SWITCH_ORDER = List.of("weapon", "ammo", "shield", "body", "legs", "head", "cape", "neck", "hands", "feet", "ring");

	/**
	 * The items to swap in, at most {@code ways} of them, to go from the base setup to the
	 * switch setup, in {@link #SWITCH_ORDER}. Slots holding the same item in both (shared void
	 * pieces, say) are skipped, so they don't use up the switch, and so are slots the base
	 * leaves empty (see {@link Switch#keepWorn}). A set worn in both whose
	 * pieces differ (the void helm) comes right after the weapon: the set's bonus needs it.
	 */
	static final class Switch<T>
	{
		/** The items to swap in, in order. */
		final List<Map.Entry<String, T>> swaps = new ArrayList<>();
		/**
		 * Switch items for slots the base setup leaves empty (ranged ammo under melee gear):
		 * they can be worn the whole time, so they're part of the base, not the switch.
		 */
		final List<Map.Entry<String, T>> keepWorn = new ArrayList<>();
		/** The slots every switch swaps (the same for all switches planned together). */
		final List<String> slots = new ArrayList<>();
	}

	static <T> Switch<T> switchItems(Result<T> base, Result<T> target, Setup targetSetup, int ways)
	{
		return switchItems(base, List.of(target), List.of(targetSetup), ways).get(0);
	}

	/**
	 * Plans several switches from one base setup so they all swap the same slots: each switch
	 * item then has a fixed inventory spot (the item taken off lands where the one put on
	 * was), and swapping between styles keeps the inventory tidy. The slots are the first
	 * {@code ways} in swap order that any switch needs; a switch whose item there is the
	 * same as the base's just doesn't swap it.
	 */
	static <T> List<Switch<T>> switchItems(Result<T> base, List<Result<T>> targets, List<Setup> setups, int ways)
	{
		Map<String, T> from = bySlot(base);
		List<Switch<T>> plans = new ArrayList<>();
		java.util.Set<String> setSlots = new java.util.HashSet<>();
		java.util.Set<String> needed = new java.util.HashSet<>();
		for (int i = 0; i < targets.size(); i++)
		{
			Result<T> target = targets.get(i);
			if (target.setUsed != null && target.setUsed.equals(base.setUsed))
			{
				for (GearSet set : setups.get(i).sets)
				{
					if (set.name.equals(target.setUsed))
					{
						setSlots.addAll(set.slots.keySet());
					}
				}
			}
			Switch<T> plan = new Switch<>();
			for (Map.Entry<String, T> slot : bySlot(target).entrySet())
			{
				String key = slot.getKey();
				T item = slot.getValue();
				if (item == from.get(key))
				{
					continue;
				}
				// An empty base slot can hold the switch's item all along, except a shield
				// under a 2-handed weapon.
				boolean blocked = key.equals("shield") && base.twoHanded;
				if (!from.containsKey(key) && !blocked)
				{
					plan.keepWorn.add(slot);
				}
				else
				{
					needed.add(key);
				}
			}
			plans.add(plan);
		}

		// Weapon first, then pieces of a set worn in both that differ (the void helm), then
		// the usual order.
		List<String> order = new ArrayList<>();
		order.add("weapon");
		for (String slot : SWITCH_ORDER)
		{
			if (setSlots.contains(slot) && !order.contains(slot))
			{
				order.add(slot);
			}
		}
		for (String slot : SWITCH_ORDER)
		{
			if (!order.contains(slot))
			{
				order.add(slot);
			}
		}
		List<String> chosen = new ArrayList<>();
		for (String slot : order)
		{
			if (needed.contains(slot) && chosen.size() < ways)
			{
				chosen.add(slot);
			}
		}

		for (int i = 0; i < targets.size(); i++)
		{
			Map<String, T> to = bySlot(targets.get(i));
			plans.get(i).slots.addAll(chosen);
			for (String slot : chosen)
			{
				T item = to.get(slot);
				boolean keptWorn = plans.get(i).keepWorn.stream().anyMatch(e -> e.getKey().equals(slot));
				if (item != null && item != from.get(slot) && !keptWorn)
				{
					plans.get(i).swaps.add(Map.entry(slot, item));
				}
			}
		}
		return plans;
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

	/**
	 * A list entry's names. "Dragon boots / Aranea boots" is one entry of items the wiki ranks
	 * equal; which of them to use is left to the stat goal.
	 */
	static List<String> names(String entry)
	{
		List<String> names = new ArrayList<>();
		for (String name : entry.split(" / "))
		{
			names.add(name.trim());
		}
		return names;
	}

	/** An item from a slot's list to buy: its name and GE price. */
	static final class Upgrade
	{
		final String name;
		final long price;

		Upgrade(String name, long price)
		{
			this.name = name;
			this.price = price;
		}
	}

	/**
	 * The cheapest item listed above what's owned for a slot, by GE price. With nothing owned
	 * from the list ({@code owned} null, or not listed) every entry counts. Items without a GE
	 * price (untradeable, or not known yet) can't be bought, so they're skipped. Null when
	 * the owned item is already the best, or nothing better can be bought.
	 */
	static Upgrade cheapestUpgrade(List<String> wanted, String owned, java.util.function.ToLongFunction<String> price)
	{
		int rank = wanted.size();
		if (owned != null)
		{
			for (int i = 0; i < wanted.size(); i++)
			{
				if (matchesEntry(wanted.get(i), owned))
				{
					rank = i;
					break;
				}
			}
		}
		Upgrade cheapest = null;
		for (int i = 0; i < rank; i++)
		{
			for (String name : names(wanted.get(i)))
			{
				long p = price.applyAsLong(name);
				if (p > 0 && (cheapest == null || p < cheapest.price))
				{
					cheapest = new Upgrade(name, p);
				}
			}
		}
		return cheapest;
	}

	static boolean matchesEntry(String entry, String actual)
	{
		return names(entry).stream().anyMatch(n -> nameMatches(n, actual));
	}

	/** The owned item from the first entry that has one; ties within an entry go to the higher score. */
	private static <T> T best(List<String> wanted, List<T> owned, Function<T, String> name, java.util.function.ToDoubleFunction<T> score)
	{
		for (String entry : wanted)
		{
			T best = null;
			for (T item : owned)
			{
				if (matchesEntry(entry, name.apply(item)) && (best == null || score.applyAsDouble(item) > score.applyAsDouble(best)))
				{
					best = item;
				}
			}
			if (best != null)
			{
				return best;
			}
		}
		return null;
	}
}
