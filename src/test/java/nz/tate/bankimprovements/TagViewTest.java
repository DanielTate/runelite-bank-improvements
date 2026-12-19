package nz.tate.bankimprovements;

import static nz.tate.bankimprovements.TagView.FLOW;
import static nz.tate.bankimprovements.TagView.HANDS_OFF;
import static nz.tate.bankimprovements.TagView.NONE;
import static org.junit.Assert.assertEquals;
import org.junit.Test;

/** Every combination of open tag, layout and hub plugin. */
public class TagViewTest
{
	@Test
	public void noTagIsTheBankItself()
	{
		for (boolean layout : new boolean[]{false, true})
		{
			for (boolean hub : new boolean[]{false, true})
			{
				assertEquals(NONE, TagView.of(null, layout, hub));
			}
		}
	}

	@Test
	public void coreLayoutIsLeftAlone()
	{
		assertEquals(HANDS_OFF, TagView.of("pvm", true, false));
		assertEquals(HANDS_OFF, TagView.of("pvm", true, true));
	}

	@Test
	public void tagTabListIsLeftAlone()
	{
		assertEquals(HANDS_OFF, TagView.of("tagtabs", false, false));
		assertEquals(HANDS_OFF, TagView.of("tagtabs", false, true));
		assertEquals(HANDS_OFF, TagView.of("tagtabs", true, false));
	}

	@Test
	public void plainTagFlowsWithoutTheHubPlugin()
	{
		assertEquals(FLOW, TagView.of("pvm", false, false));
		assertEquals(FLOW, TagView.of("Slayer gear", false, false));
		assertEquals(FLOW, TagView.of("", false, false));
	}

	@Test
	public void hubPluginOwnsEveryTagTab()
	{
		assertEquals(HANDS_OFF, TagView.of("pvm", false, true));
		assertEquals(HANDS_OFF, TagView.of("", false, true));
	}

	@Test
	public void inventorySetupsTags()
	{
		// The hub plugin skips these, so with no core layout they flow.
		assertEquals(FLOW, TagView.of("_invsetup_Vorkath", false, true));
		assertEquals(FLOW, TagView.of("_invsetup_Vorkath", false, false));
		// Inventory Setups' own layouts are core layouts.
		assertEquals(HANDS_OFF, TagView.of("_invsetup_Vorkath", true, true));
		assertEquals(HANDS_OFF, TagView.of("_invsetup_Vorkath", true, false));
	}

	@Test
	public void tagNamesThatLookLikeSpecialOnesAreNotSpecial()
	{
		assertEquals(FLOW, TagView.of("TagTabs", false, false));
		assertEquals(FLOW, TagView.of("tagtabs ", false, false));
		assertEquals(HANDS_OFF, TagView.of("x_invsetup_", false, true));
	}
}
