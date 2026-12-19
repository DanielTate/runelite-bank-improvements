package nz.tate.bankimprovements;

/**
 * How much of the bank this plugin leaves to the Bank Tags plugins.
 *
 * RuneLite's Bank Tags shows a tag's items in place of the bank, and can place them in fixed
 * cells (a layout). The plugin hub's Bank Tag Layouts does the same with layouts of its own,
 * placed after every other plugin has run. Both work in the bank's own 8 columns and reuse the
 * bank's item widgets in their own order, so re-flowing those would undo the player's layout.
 */
enum TagView
{
	/** The bank itself: everything this plugin does applies. */
	NONE,
	/** A tag's items with no layout: they flow into the wide bank, but blanks stay out. */
	FLOW,
	/** Items placed by a layout, or the list of tag tabs: nothing is moved, hidden or added. */
	HANDS_OFF;

	/** Bank Tags opens its list of tag tabs as a tag of this name. */
	static final String TAG_TABS = "tagtabs";
	/** Inventory Setups opens a setup as a tag with this prefix, laid out by Bank Tags itself. */
	static final String INVENTORY_SETUP_PREFIX = "_invsetup_";

	/**
	 * @param activeTag the open tag, or null when the bank shows its own tabs
	 * @param layout whether Bank Tags is laying that tag out itself
	 * @param hubLayouts whether the hub's Bank Tag Layouts plugin is turned on
	 */
	static TagView of(String activeTag, boolean layout, boolean hubLayouts)
	{
		if (activeTag == null)
		{
			return NONE;
		}
		if (layout || TAG_TABS.equals(activeTag))
		{
			return HANDS_OFF;
		}
		// The hub plugin lays out any tag tab it has a layout for, and can preview one for a tab
		// that has none. Which it will do can't be seen from here, so every tag tab is left to
		// it. It skips Inventory Setups' tags.
		if (hubLayouts && !activeTag.startsWith(INVENTORY_SETUP_PREFIX))
		{
			return HANDS_OFF;
		}
		return FLOW;
	}
}
