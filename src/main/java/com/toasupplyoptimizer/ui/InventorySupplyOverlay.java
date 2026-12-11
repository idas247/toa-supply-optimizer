package com.toasupplyoptimizer.ui;

import com.toasupplyoptimizer.ToaSupplyOptimizerConfig;
import com.toasupplyoptimizer.ToaSupplyOptimizerPlugin;
import com.toasupplyoptimizer.model.BundleType;
import com.toasupplyoptimizer.model.SupplyType;
import com.toasupplyoptimizer.tracker.PendingDropTracker;
import com.toasupplyoptimizer.tracker.SupplyItemMapper;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.Stroke;
import java.util.EnumMap;
import java.util.Map;
import javax.inject.Inject;
import net.runelite.api.widgets.WidgetItem;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.overlay.WidgetItemOverlay;

/**
 * Inventory overlay that highlights:
 * <ul>
 *   <li>The ToA Supplies pouch in amber ({@code SYNC}) when opening it is needed to sync exact contents.</li>
 *   <li>The ToA Supplies pouch in cyan ({@code OPEN}) when supplies inside need to be withdrawn for teammates.</li>
 *   <li>Specific inventory supplies in cyan ({@code DROP}) matching the active group drop plan in the Nexus.</li>
 * </ul>
 */
public class InventorySupplyOverlay extends WidgetItemOverlay
{
	private static final Color AMBER = new Color(0xF1, 0xC4, 0x0F);
	private static final Color DROP_CYAN = BundleType.POWER.getColor();
	private static final Color TAG_BG = new Color(16, 16, 20, 215);

	private final ToaSupplyOptimizerPlugin plugin;
	private final ToaSupplyOptimizerConfig config;

	// Per-frame slot counter to highlight only the exact number of items needed per SupplyType
	private final Map<SupplyType, Integer> remainingDosesThisFrame = new EnumMap<>(SupplyType.class);
	private long lastFrameCounter = -1L;
	private int lastSlotIndex = Integer.MAX_VALUE;

	@Inject
	public InventorySupplyOverlay(
		ToaSupplyOptimizerPlugin plugin,
		ToaSupplyOptimizerConfig config
	)
	{
		this.plugin = plugin;
		this.config = config;
		showOnInventory();
	}

	@Override
	public void renderItemOverlay(Graphics2D graphics, int itemId, WidgetItem widgetItem)
	{
		Rectangle bounds = widgetItem.getCanvasBounds();
		if (bounds == null)
		{
			return;
		}

		// 1. Supplies pouch highlight (Open to Sync OR Open to Withdraw drops)
		if (SupplyItemMapper.isSupplyBag(itemId))
		{
			boolean needsSync = config.highlightPouchSync() && plugin.needsPouchOpenToSync();
			boolean needsWithdraw = config.highlightInventoryDrops() && plugin.hasPendingPouchWithdraws();
			if (needsSync && needsWithdraw)
			{
				drawSlotHighlight(graphics, bounds, AMBER, "SYNC");
			}
			else if (needsSync)
			{
				drawSlotHighlight(graphics, bounds, AMBER, "SYNC");
			}
			else if (needsWithdraw)
			{
				drawSlotHighlight(graphics, bounds, DROP_CYAN, "OUT");
			}
			return;
		}

		if (!config.highlightInventoryDrops())
		{
			return;
		}

		Map<SupplyType, PendingDropTracker.HighlightTask> drops = plugin.getPendingInventoryDrops();
		if (drops == null || drops.isEmpty())
		{
			return;
		}

		// Reset per-frame dose budget whenever a new client frame or inventory pass starts
		long frameId = plugin.getOverlayFrameTick();
		int slotIdx = widgetItem.getWidget() != null ? widgetItem.getWidget().getIndex() : 0;
		if (frameId != lastFrameCounter || slotIdx <= lastSlotIndex)
		{
			lastFrameCounter = frameId;
			remainingDosesThisFrame.clear();
			for (Map.Entry<SupplyType, PendingDropTracker.HighlightTask> e : drops.entrySet())
			{
				remainingDosesThisFrame.put(e.getKey(), e.getValue().getRemainingDoses());
			}
		}
		lastSlotIndex = slotIdx;

		SupplyItemMapper.SupplyItemInfo info = SupplyItemMapper.lookup(itemId);
		if (info == null || !info.getType().isToaSupply())
		{
			return;
		}

		Integer dosesLeft = remainingDosesThisFrame.get(info.getType());
		if (dosesLeft == null || dosesLeft <= 0)
		{
			return;
		}

		PendingDropTracker.HighlightTask task = drops.get(info.getType());
		drawSlotHighlight(graphics, bounds, DROP_CYAN, task.badgeText(false));
		remainingDosesThisFrame.put(info.getType(), Math.max(0, dosesLeft - info.getDoses()));
	}

	private void drawSlotHighlight(Graphics2D g, Rectangle bounds, Color accent, String tag)
	{
		Stroke prev = g.getStroke();
		g.setColor(accent);
		g.setStroke(new BasicStroke(2.0f));
		g.drawRoundRect(bounds.x + 1, bounds.y + 1, bounds.width - 2, bounds.height - 2, 4, 4);
		g.setStroke(prev);

		g.setFont(FontManager.getRunescapeSmallFont());
		FontMetrics fm = g.getFontMetrics();
		int textW = fm.stringWidth(tag);
		int textH = fm.getAscent();
		int x = bounds.x + Math.max(1, (bounds.width - textW) / 2);
		int y = bounds.y + bounds.height - 2;

		g.setColor(TAG_BG);
		g.fillRect(x - 2, y - textH, textW + 4, textH + 2);
		g.setColor(accent);
		g.drawString(tag, x, y);
	}
}
