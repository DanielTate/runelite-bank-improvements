package nz.tate.bankimprovements;

import java.awt.image.BufferedImage;
import java.io.File;
import java.lang.reflect.Proxy;
import javax.imageio.ImageIO;
import javax.swing.SwingUtilities;
import net.runelite.client.ui.laf.RuneLiteLAF;

/** Scratch: renders the sidebar to a PNG for a look before launching the client. */
public class PanelRender
{
	public static void main(String[] args) throws Exception
	{
		SwingUtilities.invokeAndWait(() ->
		{
			RuneLiteLAF.setup();
			for (boolean on : new boolean[]{false, true})
			{
				BankImprovementsConfig config = (BankImprovementsConfig) Proxy.newProxyInstance(
					BankImprovementsConfig.class.getClassLoader(),
					new Class[]{BankImprovementsConfig.class}, (p, m, a) -> m.getName().equals("wideBank") ? on : null);
				BankImprovementsPanel panel = new BankImprovementsPanel(config, null);
				panel.setSize(242, 200);
				layout(panel);
				BufferedImage img = new BufferedImage(242, 200, BufferedImage.TYPE_INT_ARGB);
				panel.printAll(img.getGraphics());
				try
				{
					ImageIO.write(img, "png", new File(args[0] + "/panel-" + (on ? "on" : "off") + ".png"));
				}
				catch (Exception e)
				{
					throw new RuntimeException(e);
				}
			}
		});
		System.exit(0);
	}

	private static void layout(java.awt.Container c)
	{
		c.doLayout();
		for (java.awt.Component child : c.getComponents())
		{
			if (child instanceof java.awt.Container)
			{
				layout((java.awt.Container) child);
			}
		}
	}
}
