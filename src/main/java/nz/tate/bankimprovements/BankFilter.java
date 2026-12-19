package nz.tate.bankimprovements;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.ToDoubleFunction;

/**
 * What the filter window has turned on, and whether an item passes it. Pure logic, so it can be
 * unit tested: the plugin turns each bank item into an {@link Info}.
 *
 * Slots combine with OR; every other group narrows further (AND). Picking stats keeps only items
 * that have one of them and ranks them by the weighted total, best first.
 */
final class BankFilter
{
	static final int WEAPON_SLOT = 3;
	static final int SHIELD_SLOT = 5;

	enum Stat
	{
		STAB_ATTACK("Stab", "stab attack", i -> i.stabAttack),
		SLASH_ATTACK("Slash", "slash attack", i -> i.slashAttack),
		CRUSH_ATTACK("Crush", "crush attack", i -> i.crushAttack),
		MAGIC_ATTACK("Magic", "magic attack", i -> i.magicAttack),
		RANGED_ATTACK("Range", "ranged attack", i -> i.rangedAttack),
		STAB_DEFENCE("Stab", "stab defence", i -> i.stabDefence),
		SLASH_DEFENCE("Slash", "slash defence", i -> i.slashDefence),
		CRUSH_DEFENCE("Crush", "crush defence", i -> i.crushDefence),
		MAGIC_DEFENCE("Magic", "magic defence", i -> i.magicDefence),
		RANGED_DEFENCE("Range", "ranged defence", i -> i.rangedDefence),
		STRENGTH("Str", "melee strength", i -> i.strength),
		RANGED_STRENGTH("Rng str", "ranged strength", i -> i.rangedStrength),
		MAGIC_DAMAGE("Mag dmg", "magic damage", i -> i.magicDamage),
		PRAYER("Prayer", "prayer bonus", i -> i.prayer),
		// Lower is better for these two: fastest weapons and lightest gear first.
		SPEED("Speed", "attack speed (fastest first)", i -> i.attackSpeed),
		WEIGHT("Weight", "weight (lightest first)", i -> i.weight);

		final String label;
		final String description;
		final ToDoubleFunction<Info> value;

		Stat(String label, String description, ToDoubleFunction<Info> value)
		{
			this.label = label;
			this.description = description;
			this.value = value;
		}

		boolean lowerIsBetter()
		{
			return this == SPEED || this == WEIGHT;
		}

		/** Whether the item has this stat at all: the items shown while it's picked. */
		boolean applies(Info info)
		{
			if (!info.equipable)
			{
				return false;
			}
			switch (this)
			{
				case SPEED:
					return info.slot == WEAPON_SLOT && info.attackSpeed > 0;
				case WEIGHT:
					return true;
				default:
					return value.applyAsDouble(info) > 0;
			}
		}

		String format(Info info)
		{
			double v = value.applyAsDouble(info);
			switch (this)
			{
				case WEIGHT:
					return String.format("%.1fkg", v);
				case MAGIC_DAMAGE:
					return String.format("+%.0f%%", v);
				case SPEED:
					return String.format("%.0ft", v);
				default:
					return String.format("+%.0f", v);
			}
		}
	}

	enum Trade
	{
		ANY("Any trade"), TRADEABLE("Tradeable"), UNTRADEABLE("Untradeable");

		final String label;

		Trade(String label)
		{
			this.label = label;
		}
	}

	enum Hands
	{
		// Only weapons and shields are affected: a 2-handed setup has no shield.
		ANY("Any weapon"), ONE("1h + shield"), TWO("2-handed");

		final String label;

		Hands(String label)
		{
			this.label = label;
		}
	}

	static final long[] PRICE_STEPS = {0, 100_000, 1_000_000, 10_000_000};
	static final String[] PRICE_LABELS = {"Any price", "100k+ each", "1m+ each", "10m+ each"};

	/** What the plugin knows about a bank item. */
	static final class Info
	{
		boolean equipable;
		int slot = -1;
		boolean twoHanded;
		double stabAttack, slashAttack, crushAttack, magicAttack, rangedAttack;
		double stabDefence, slashDefence, crushDefence, magicDefence, rangedDefence;
		double strength, rangedStrength, magicDamage, prayer, attackSpeed, weight;
		boolean tradeable;
		boolean stackable;
		boolean members;
		boolean placeholder;
		long price;
		int highAlch;
		int quantity;
		// Items that are versions of one another (charges, ornament kits) share a group, and
		// variants is how many of the group's items are in the bank (placeholders not counted).
		int variantGroup;
		int variants;
		// Another place that can hold the item (see Storage), or null.
		Storage.Place storedAt;

		/** GE price of the whole stack. */
		long stackValue()
		{
			return price * quantity;
		}

		/** High alch value minus the GE price; only meaningful for items with a GE price. */
		long alchMargin()
		{
			return highAlch - price;
		}
	}

	final Set<Integer> slots = new HashSet<>();
	// Picked stats and their weights (1-3). Items rank by the weighted total.
	final Map<Stat, Integer> weights = new EnumMap<>(Stat.class);
	static final int MAX_WEIGHT = 3;
	boolean bestPerSlot;
	Trade trade = Trade.ANY;
	Hands hands = Hands.ANY;
	boolean stackableOnly;
	boolean hidePlaceholders;
	boolean freeToPlayOnly;
	int priceStep;
	// Items whose high alch value is more than their GE price, best margin first.
	boolean alchOverGe;
	// With alchOverGe: take a nature rune's GE price off the margin, so it's the real profit.
	boolean countNatureRune;
	long natureRunePrice;
	// Not a filter: tints every item by whether it can be sold on the GE.
	boolean geHighlight;
	// Most valuable stacks first, value drawn on each item.
	boolean byValue;
	// Only items with another version in the bank, versions next to each other.
	boolean duplicates;
	// Only items that could be kept outside the bank, grouped by where.
	boolean storeElsewhere;

	boolean active()
	{
		return !slots.isEmpty() || hasStats() || trade != Trade.ANY || hands != Hands.ANY
			|| stackableOnly || hidePlaceholders || freeToPlayOnly || priceStep > 0 || alchOverGe || byValue || duplicates || storeElsewhere;
	}

	/** Whether items are re-ordered: by picked stats, or by alch margin. */
	boolean sorts()
	{
		return hasStats() || alchOverGe || byValue || duplicates || storeElsewhere;
	}

	/** Whether a value is drawn on each item. */
	boolean hasLabels()
	{
		return hasStats() || alchOverGe || byValue || storeElsewhere;
	}

	/** High alch value minus the GE price, and minus a nature rune when that's counted. */
	long alchProfit(Info info)
	{
		return info.alchMargin() - (countNatureRune ? natureRunePrice : 0);
	}

	void clear()
	{
		slots.clear();
		weights.clear();
		bestPerSlot = false;
		trade = Trade.ANY;
		hands = Hands.ANY;
		stackableOnly = false;
		hidePlaceholders = false;
		freeToPlayOnly = false;
		priceStep = 0;
		alchOverGe = false;
		countNatureRune = false;
		geHighlight = false;
		byValue = false;
		duplicates = false;
		storeElsewhere = false;
	}

	boolean matches(Info info)
	{
		if (!slots.isEmpty() && !(info.equipable && slots.contains(info.slot)))
		{
			return false;
		}
		// Best per slot fills every slot: gear without the picked stats still counts (it may be
		// the best there is for that slot), unless it would make the total worse than nothing.
		if (hasStats() && !(statsApply(info) || bestPerSlot && info.equipable && score(info) >= 0))
		{
			return false;
		}
		if (trade == Trade.TRADEABLE && !info.tradeable || trade == Trade.UNTRADEABLE && info.tradeable)
		{
			return false;
		}
		boolean weapon = info.equipable && info.slot == WEAPON_SLOT;
		boolean shield = info.equipable && info.slot == SHIELD_SLOT;
		if (hands == Hands.ONE && weapon && info.twoHanded || hands == Hands.TWO && (weapon && !info.twoHanded || shield))
		{
			return false;
		}
		if (stackableOnly && !info.stackable || hidePlaceholders && info.placeholder || freeToPlayOnly && info.members)
		{
			return false;
		}
		// Untradeable items have no GE price, so they never count as worth alching.
		if (alchOverGe && !(info.tradeable && info.price > 0 && alchProfit(info) > 0))
		{
			return false;
		}
		if (duplicates && (info.placeholder || info.variants < 2))
		{
			return false;
		}
		if (storeElsewhere && (info.placeholder || info.storedAt == null))
		{
			return false;
		}
		return info.price >= PRICE_STEPS[priceStep];
	}

	/** Best first for the picked stat; equal when no stat is picked, so other orders stand. */
	Comparator<Info> order()
	{
		if (!hasStats())
		{
			// One sort at a time: alch profit, then stack value; duplicates keep each item's
			// versions together under either, and store elsewhere groups items by place.
			Comparator<Info> order = (a, b) -> 0;
			if (alchOverGe)
			{
				order = Comparator.comparingLong(this::alchProfit).reversed();
			}
			else if (byValue)
			{
				order = Comparator.comparingLong(Info::stackValue).reversed();
			}
			if (duplicates)
			{
				order = Comparator.<Info>comparingInt(i -> i.variantGroup).thenComparing(order);
			}
			if (storeElsewhere)
			{
				order = Comparator.<Info, String>comparing(i -> i.storedAt == null ? "" : i.storedAt.name).thenComparing(order);
			}
			return order;
		}
		// Equal totals: the item with more bonuses overall, so a slot nothing scores in still
		// gets its most useful item (usually the best defence).
		return Comparator.comparingDouble(this::score).thenComparingDouble(BankFilter::allRound).reversed();
	}

	/** 950, 12.3k, 4.5m: short enough to fit under an item. Rounded down, so it never overstates. */
	static String shortNumber(long n)
	{
		if (Math.abs(n) >= 10_000_000)
		{
			return n / 1_000_000 + "m";
		}
		if (Math.abs(n) >= 1_000_000)
		{
			return n / 100_000 / 10.0 + "m";
		}
		if (Math.abs(n) >= 100_000)
		{
			return n / 1000 + "k";
		}
		if (Math.abs(n) >= 1000)
		{
			return n / 100 / 10.0 + "k";
		}
		return Long.toString(n);
	}

	/** Every bonus added together: the tiebreaker between items with the same weighted total. */
	static double allRound(Info i)
	{
		return i.stabAttack + i.slashAttack + i.crushAttack + i.magicAttack + i.rangedAttack
			+ i.stabDefence + i.slashDefence + i.crushDefence + i.magicDefence + i.rangedDefence
			+ i.strength + i.rangedStrength + i.magicDamage + i.prayer;
	}

	boolean hasStats()
	{
		return !weights.isEmpty();
	}

	int weight(Stat stat)
	{
		return weights.getOrDefault(stat, 0);
	}

	/** Click on a stat: off, x1, x2, x3, off again. */
	void cycle(Stat stat)
	{
		int next = (weight(stat) + 1) % (MAX_WEIGHT + 1);
		if (next == 0)
		{
			weights.remove(stat);
		}
		else
		{
			weights.put(stat, next);
		}
	}

	/** Whether any picked stat applies to the item: the items shown while stats are picked. */
	boolean statsApply(Info info)
	{
		for (Stat stat : weights.keySet())
		{
			if (stat.applies(info))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * The weighted total, higher is better. Speed and weight count against an item, since less
	 * of them is better.
	 */
	double score(Info info)
	{
		double total = 0;
		for (Map.Entry<Stat, Integer> e : weights.entrySet())
		{
			double v = e.getKey().value.applyAsDouble(info) * e.getValue();
			total += e.getKey().lowerIsBetter() ? -v : v;
		}
		return total;
	}

	/** What to draw on an item: the stat's own value when one is picked, else the total. */
	String label(Info info)
	{
		if (!hasStats())
		{
			if (alchOverGe)
			{
				return "+" + shortNumber(alchProfit(info));
			}
			if (storeElsewhere && !byValue)
			{
				return info.storedAt == null ? null : info.storedAt.shortName;
			}
			return byValue && info.price > 0 ? shortNumber(info.stackValue()) : null;
		}
		if (weights.size() == 1)
		{
			Stat stat = weights.keySet().iterator().next();
			return stat.applies(info) ? stat.format(info) : null;
		}
		return statsApply(info) ? String.format("%+.0f", score(info)) : null;
	}

	/**
	 * With "best per slot" on, keeps only the best item of each slot from an already sorted
	 * list, so the result is one pick per slot. A 2-handed weapon can't be worn with a shield,
	 * so it's kept only if it beats the best 1-handed weapon and shield added together.
	 * Off, or with no stat picked, keeps everything.
	 */
	<T> List<T> keepBest(List<T> sorted, Function<T, Info> info)
	{
		if (!bestPerSlot || !hasStats())
		{
			return sorted;
		}
		Map<Integer, T> best = new HashMap<>();
		T bestOneHanded = null;
		for (T t : sorted)
		{
			Info i = info.apply(t);
			best.putIfAbsent(i.slot, t);
			if (bestOneHanded == null && i.slot == WEAPON_SLOT && !i.twoHanded)
			{
				bestOneHanded = t;
			}
		}
		T weapon = best.get(WEAPON_SLOT);
		T shield = best.get(SHIELD_SLOT);
		if (weapon != null && shield != null && info.apply(weapon).twoHanded)
		{
			double twoHanded = score(info.apply(weapon));
			double oneHanded = (bestOneHanded == null ? 0 : score(info.apply(bestOneHanded))) + score(info.apply(shield));
			boolean twoHandedWins = twoHanded >= oneHanded;
			if (twoHandedWins)
			{
				best.remove(SHIELD_SLOT);
			}
			else if (bestOneHanded == null)
			{
				best.remove(WEAPON_SLOT);
			}
			else
			{
				best.put(WEAPON_SLOT, bestOneHanded);
			}
		}
		Set<T> kept = new HashSet<>(best.values());
		List<T> result = new ArrayList<>();
		for (T t : sorted)
		{
			if (kept.contains(t))
			{
				result.add(t);
			}
		}
		return result;
	}
}
