package com.toasupplyoptimizer.ui;

import com.toasupplyoptimizer.ToaSupplyOptimizerConfig;
import com.toasupplyoptimizer.ToaSupplyOptimizerPlugin;
import com.toasupplyoptimizer.model.BundleType;
import com.toasupplyoptimizer.model.SupplyType;
import com.toasupplyoptimizer.tracker.PendingDropTracker;
import com.toasupplyoptimizer.tracker.SupplyItemMapper;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.Stroke;
import java.util.EnumMap;
import java.util.Map;
import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;

/**
 * Highlights specific items inside the open ToA Supplies Pouch interface
 * ({@link InterfaceID.ToaMidraidlootBag#ITEMS}) that should be withdrawn to share with teammates.
 */
public class SupplyPouchOverlay extends Overlay
{
	private static final Color WITHDRAW_CYAN = BundleType.POWER.getColor();
	private static final Color TAG_BG = new Color(16, 16, 20, 215);

	private final Client client;
	private final ToaSupplyOptimizerPlugin plugin;
	private final ToaSupplyOptimizerConfig config;

	@Inject
	public SupplyPouchOverlay(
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
		if (!config.highlightInventoryDrops())
		{
			return null;
		}

		Map<SupplyType, PendingDropTracker.HighlightTask> withdraws = plugin.getPendingPouchWithdraws();
		if (withdraws == null || withdraws.isEmpty())
		{
			return null;
		}

		Widget bagItems = client.getWidget(InterfaceID.ToaMidraidlootBag.ITEMS);
		if (bagItems == null || bagItems.isHidden())
		{
			return null;
		}

		Widget[] children = bagItems.getDynamicChildren();
		if (children == null || children.length == 0)
		{
			return null;
		}

		Map<SupplyType, Integer> remaining = new EnumMap<>(SupplyType.class);
		for (Map.Entry<SupplyType, PendingDropTracker.HighlightTask> e : withdraws.entrySet())
		{
			remaining.put(e.getKey(), e.getValue().getRemainingDoses());
		}

		graphics.setFont(FontManager.getRunescapeSmallFont());
		FontMetrics fm = graphics.getFontMetrics();
		Stroke prevStroke = graphics.getStroke();

		for (Widget child : children)
		{
			if (child == null || child.isHidden() || child.getItemId() <= 0)
			{
				continue;
			}
			SupplyItemMapper.SupplyItemInfo info = SupplyItemMapper.lookup(child.getItemId());
			if (info == null || !info.getType().isToaSupply())
			{
				continue;
			}
			Integer dosesLeft = remaining.get(info.getType());
			if (dosesLeft == null || dosesLeft <= 0)
			{
				continue;
			}

			Rectangle bounds = child.getBounds();
			if (bounds == null || bounds.width <= 0 || bounds.height <= 0)
			{
				continue;
			}

			PendingDropTracker.HighlightTask task = withdraws.get(info.getType());
			String tag = task.badgeText(true);

			graphics.setColor(WITHDRAW_CYAN);
			graphics.setStroke(new BasicStroke(2.0f));
			graphics.drawRoundRect(bounds.x + 1, bounds.y + 1, bounds.width - 2, bounds.height - 2, 4, 4);

			int textW = fm.stringWidth(tag);
			int textH = fm.getAscent();
			int x = bounds.x + Math.max(1, (bounds.width - textW) / 2);
			int y = bounds.y + bounds.height - 2;

			graphics.setColor(TAG_BG);
			graphics.fillRect(x - 2, y - textH, textW + 4, textH + 2);
			graphics.setColor(WITHDRAW_CYAN);
			graphics.drawString(tag, x, y);

			remaining.put(info.getType(), Math.max(0, dosesLeft - info.getDoses()));
		}

		graphics.setStroke(prevStroke);
		return null;
	}
}
