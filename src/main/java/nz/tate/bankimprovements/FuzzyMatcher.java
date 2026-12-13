package nz.tate.bankimprovements;

import java.util.Locale;

/**
 * Typo-tolerant matching of a bank search against an item name.
 *
 * Every word of the search has to match the start of some word in the name, allowing a few
 * typos (missing, extra, wrong or swapped letters). "gom" matches "Ghommal's hilt" because
 * "gom" is one missing letter away from "ghom". Short searches stay exact: below
 * {@link #MIN_LENGTH} letters every item would match something.
 */
final class FuzzyMatcher
{
	static final int MIN_LENGTH = 3;

	private FuzzyMatcher()
	{
	}

	/** No match. */
	static final int NO_MATCH = -1;

	static boolean matches(String search, String name)
	{
		return score(search, name) != NO_MATCH;
	}

	/**
	 * How well {@code name} matches {@code search}: lower is better, {@link #NO_MATCH} if it
	 * doesn't match at all.
	 * <ul>
	 * <li>0: the name starts with the search</li>
	 * <li>1: the search is in the name as typed</li>
	 * <li>2 and up: every search word starts a name word, plus one for each typo</li>
	 * </ul>
	 */
	static int score(String search, String name)
	{
		String[] searchWords = words(search);
		String[] nameWords = words(name);
		if (searchWords.length == 0 || nameWords.length == 0)
		{
			return NO_MATCH;
		}

		String cleanSearch = String.join(" ", searchWords);
		String cleanName = String.join(" ", nameWords);
		if (cleanName.startsWith(cleanSearch))
		{
			return 0;
		}
		if (cleanName.contains(cleanSearch))
		{
			return 1;
		}

		int letters = 0;
		for (String word : searchWords)
		{
			letters += word.length();
		}
		if (letters < MIN_LENGTH)
		{
			return NO_MATCH;
		}

		String joinedName = String.join("", nameWords);
		int typos = 0;
		for (String word : searchWords)
		{
			int best = bestTypos(word, nameWords, joinedName);
			if (best > allowedTypos(word.length()))
			{
				return NO_MATCH;
			}
			typos += best;
		}
		return 2 + typos;
	}

	/** Typos allowed for a search word: none for 1-2 letters, 1 up to 7, then 2. */
	static int allowedTypos(int length)
	{
		if (length < MIN_LENGTH)
		{
			return 0;
		}
		return length < 8 ? 1 : 2;
	}

	/**
	 * Fewest typos for {@code word} against the start of any name word, or of the whole name
	 * run together (so "ghommalshilt" or "dragonbones" match across the name's word breaks).
	 */
	private static int bestTypos(String word, String[] nameWords, String joinedName)
	{
		int best = prefixDistance(word, joinedName);
		for (String nameWord : nameWords)
		{
			best = Math.min(best, prefixDistance(word, nameWord));
		}
		return best;
	}

	/**
	 * Fewest edits (insert, delete, substitute, swap neighbours) turning {@code query} into some
	 * prefix of {@code target}.
	 */
	static int prefixDistance(String query, String target)
	{
		int n = query.length();
		int m = Math.min(target.length(), n + allowedTypos(n) + 1);
		int[][] d = new int[n + 1][m + 1];
		for (int i = 0; i <= n; i++)
		{
			d[i][0] = i;
		}
		for (int j = 0; j <= m; j++)
		{
			d[0][j] = j;
		}
		for (int i = 1; i <= n; i++)
		{
			for (int j = 1; j <= m; j++)
			{
				int cost = query.charAt(i - 1) == target.charAt(j - 1) ? 0 : 1;
				int best = Math.min(Math.min(d[i - 1][j] + 1, d[i][j - 1] + 1), d[i - 1][j - 1] + cost);
				if (i > 1 && j > 1 && query.charAt(i - 1) == target.charAt(j - 2)
					&& query.charAt(i - 2) == target.charAt(j - 1))
				{
					best = Math.min(best, d[i - 2][j - 2] + 1);
				}
				d[i][j] = best;
			}
		}
		int best = Integer.MAX_VALUE;
		for (int j = 0; j <= m; j++)
		{
			best = Math.min(best, d[n][j]);
		}
		return best;
	}

	static String[] words(String text)
	{
		if (text == null)
		{
			return new String[0];
		}
		String cleaned = text.toLowerCase(Locale.ROOT)
			.replace("'", "")
			.replaceAll("[^a-z0-9]+", " ")
			.trim();
		return cleaned.isEmpty() ? new String[0] : cleaned.split(" ");
	}
}
