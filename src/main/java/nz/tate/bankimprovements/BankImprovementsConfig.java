package nz.tate.bankimprovements;

import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;
import net.runelite.client.config.Range;

@ConfigGroup(BankImprovementsConfig.GROUP)
public interface BankImprovementsConfig extends Config
{
	String GROUP = "bankimprovements";

	@ConfigItem(
		keyName = "extraColumns",
		name = "Extra columns",
		description = "How many item columns to add to the bank window. The vanilla bank has 8."
			+ " The bank never grows wider than the game view allows.",
		position = 1
	)
	@Range(min = 0, max = 20)
	default int extraColumns()
	{
		return 4;
	}

	@ConfigItem(
		keyName = "fuzzySearch",
		name = "Fuzzy search",
		description = "Bank search allows typos, e.g. \"gom\" finds Ghommal's hilt."
			+ " Best matches are shown first. Searches under 3 letters stay exact.",
		position = 2
	)
	default boolean fuzzySearch()
	{
		return true;
	}
}
