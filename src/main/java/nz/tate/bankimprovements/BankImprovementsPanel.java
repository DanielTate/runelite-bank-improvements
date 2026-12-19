package nz.tate.bankimprovements;

import java.awt.BorderLayout;
import java.awt.Color;
import javax.inject.Inject;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.border.EmptyBorder;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.PluginPanel;

/** The Bank Improvements sidebar. For now it holds the wide bank switch. */
class BankImprovementsPanel extends PluginPanel
{
	private final PanelStyle.Switch wideBank;

	@Inject
	BankImprovementsPanel(BankImprovementsConfig config, ConfigManager configManager)
	{
		wideBank = new PanelStyle.Switch(config.wideBank());
		wideBank.onChange(on -> configManager.setConfiguration(BankImprovementsConfig.GROUP, "wideBank", on));

		setLayout(new BorderLayout(0, PanelStyle.GAP));
		setBorder(new EmptyBorder(10, 10, 10, 10));

		JPanel sections = PanelStyle.column(PanelStyle.GAP);
		sections.add(header());
		sections.add(PanelStyle.card("Bank window", null,
			PanelStyle.toggle(wideBank, "Wide bank", "More item columns, less scrolling")));
		add(sections, BorderLayout.NORTH);
	}

	private static JComponent header()
	{
		JLabel title = new JLabel("Bank Improvements");
		title.setFont(FontManager.getRunescapeBoldFont().deriveFont(16f));
		title.setForeground(Color.WHITE);
		return title;
	}

	/** Keeps the switch in step when the setting is changed from the config panel. */
	void refresh(BankImprovementsConfig config)
	{
		wideBank.setOn(config.wideBank());
	}
}
