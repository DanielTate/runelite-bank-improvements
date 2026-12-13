package nz.tate.bankimprovements;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

public class FuzzyMatcherTest
{
	@Test
	public void missingLetterMatches()
	{
		assertTrue(FuzzyMatcher.matches("gom", "Ghommal's hilt 3"));
	}

	@Test
	public void typosMatch()
	{
		assertTrue(FuzzyMatcher.matches("scimiter", "Dragon scimitar"));
		assertTrue(FuzzyMatcher.matches("abysal", "Abyssal whip"));
		assertTrue(FuzzyMatcher.matches("whpi", "Abyssal whip"));
		assertTrue(FuzzyMatcher.matches("sharks", "Shark"));
	}

	@Test
	public void everyWordMustMatch()
	{
		assertTrue(FuzzyMatcher.matches("drag scim", "Dragon scimitar"));
		assertFalse(FuzzyMatcher.matches("drag whip", "Dragon scimitar"));
	}

	@Test
	public void apostrophesAndSpacesAreIgnored()
	{
		assertTrue(FuzzyMatcher.matches("ghommals", "Ghommal's hilt 1"));
		assertTrue(FuzzyMatcher.matches("dragonbones", "Dragon bones"));
	}

	@Test
	public void shortSearchesDoNotFuzz()
	{
		assertFalse(FuzzyMatcher.matches("gm", "Ghommal's hilt 1"));
	}

	@Test
	public void betterMatchesScoreLower()
	{
		int startsWith = FuzzyMatcher.score("ghom", "Ghommal's hilt 1");
		int contains = FuzzyMatcher.score("hilt", "Ghommal's hilt 1");
		int exactWord = FuzzyMatcher.score("drag scim", "Dragon scimitar");
		int oneTypo = FuzzyMatcher.score("gom", "Ghommal's hilt 1");
		int twoTypos = FuzzyMatcher.score("drgon scimiter", "Dragon scimitar");
		assertTrue(startsWith < contains);
		assertTrue(contains < exactWord);
		assertTrue(exactWord < oneTypo);
		assertTrue(oneTypo < twoTypos);
	}

	@Test
	public void unrelatedItemsDoNotMatch()
	{
		assertFalse(FuzzyMatcher.matches("gom", "Dragon scimitar"));
		assertFalse(FuzzyMatcher.matches("gom", "Shark"));
		assertFalse(FuzzyMatcher.matches("whip", "Rune platebody"));
	}
}
