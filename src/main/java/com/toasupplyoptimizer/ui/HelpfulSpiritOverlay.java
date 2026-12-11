package com.toasupplyoptimizer.ui;

import com.toasupplyoptimizer.ToaSupplyOptimizerConfig;
import com.toasupplyoptimizer.ToaSupplyOptimizerPlugin;
import com.toasupplyoptimizer.model.BundleType;
import com.toasupplyoptimizer.model.RaidInvocations;
import com.toasupplyoptimizer.solver.OptimizationResult;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.Stroke;
import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;

/**
 * Renders live recommendations directly over the Helpful Spirit selection interface
 * (Life = Green, Chaos = Orange, Power = Cyan), plus party scan status and Dehydration warnings.
 */
public class HelpfulSpiritOverlay extends Overlay
{
	private static final Color AMBER = new Color(0xF1, 0xC4, 0x0F);
	private static final Color DEHY_RED = new Color(0xE7, 0x4C, 0x3C);
	private static final Color BADGE_BG = new Color(18, 18, 22, 220);

	private final Client client;
	private final ToaSupplyOptimizerPlugin plugin;
	private final ToaSupplyOptimizerConfig config;

	@Inject
	public HelpfulSpiritOverlay(
		Client client,
		ToaSupplyOptimizerPlugin plugin,
		ToaSupplyOptimizerConfig config
	)
	{
		this.client = client;
		this.plugin = plugin;
		this.config = config;
		setPosition(OverlayPosition.DYNAMIC);
		setLayer(OverlayLayer.ABOVE_WIDGETS);
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		if (!config.highlightRecommendedBundle())
		{
			return null;
		}

		Widget frame = client.getWidget(InterfaceID.ToaMidraidLoot.FRAME);
		if (frame == null || frame.isHidden())
		{
			return null;
		}

		OptimizationResult result = plugin.getLatestResult();
		RaidInvocations invocations = plugin.getActiveInvocations();
		long localId = plugin.getLocalMemberId();

		// Top banner inside Helpful Spirit frame (only shown in amber while waiting on teammates)
		Rectangle frameBounds = frame.getBounds();
		if (result != null && !result.isEmpty() && result.getSpiritPass() == plugin.getActiveSpiritPass())
		{
			boolean waiting = result.getScannedCount() < result.getTotalPartyCount();
			if (waiting && config.showWaitingBanner())
			{
				String bannerText = String.format("WAITING ON PARTY (%d/%d SCANNED) | Provisional Plan",
					result.getScannedCount(), result.getTotalPartyCount());
				drawPill(graphics, frameBounds.x + frameBounds.width / 2, frameBounds.y + 8, bannerText, AMBER);
			}

			BundleType recommended = result.getRecommendedBundle(localId);
			if (recommended != null)
			{
				Widget button = client.getWidget(recommended.getSelectWidgetId());
				if (button != null && !button.isHidden())
				{
					Rectangle rect = button.getBounds();
					Color borderColor = (waiting && config.showWaitingBanner()) ? AMBER : recommended.getColor();
					Stroke prevStroke = graphics.getStroke();
					graphics.setColor(borderColor);
					graphics.setStroke(new BasicStroke(3.0f));
					graphics.drawRect(rect.x - 2, rect.y - 2, rect.width + 4, rect.height + 4);
					graphics.setStroke(prevStroke);

					String tag = (waiting && config.showWaitingBanner())
						? "PROVISIONAL: " + recommended.getDisplayName().toUpperCase()
						: "TAKE " + recommended.getDisplayName().toUpperCase();
					drawPill(graphics, rect.x + rect.width / 2, rect.y - 18, tag, borderColor);
				}
			}
		}

		// Dehydration reminder on Life bundle
		if (config.markDehydrationWarning() && invocations != null && invocations.isDehydration())
		{
			Widget lifeBox = client.getWidget(BundleType.LIFE.getContainerWidgetId());
			if (lifeBox != null && !lifeBox.isHidden())
			{
				Rectangle lb = lifeBox.getBounds();
				drawPill(graphics, lb.x + lb.width / 2, lb.y + 6, "DEHY: NO NECTAR/AMBROSIA", DEHY_RED);
			}
		}

		return null;
	}

	private void drawPill(Graphics2D g, int centerX, int topY, String text, Color accent)
	{
		Font font = FontManager.getRunescapeBoldFont();
		g.setFont(font);
		FontMetrics fm = g.getFontMetrics();
		int padX = 6;
		int padY = 2;
		int w = fm.stringWidth(text) + padX * 2;
		int h = fm.getHeight() + padY * 2;
		int x = centerX - w / 2;

		g.setColor(BADGE_BG);
		g.fillRoundRect(x, topY, w, h, 6, 6);
		g.setColor(accent);
		g.drawRoundRect(x, topY, w, h, 6, 6);
		g.drawString(text, x + padX, topY + padY + fm.getAscent());
	}
}
