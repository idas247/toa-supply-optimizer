package com.toasupplyoptimizer.ui;

import com.toasupplyoptimizer.ToaSupplyOptimizerConfig;
import com.toasupplyoptimizer.ToaSupplyOptimizerPlugin;
import com.toasupplyoptimizer.model.BundleType;
import com.toasupplyoptimizer.tracker.GroundDropTracker;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Polygon;
import java.awt.Stroke;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.api.Perspective;
import net.runelite.api.Point;
import net.runelite.api.WorldView;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.coords.WorldPoint;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.ui.overlay.OverlayUtil;

/**
 * Scene overlay for dropped ToA supplies in the Nexus:
 * <ul>
 *   <li>Items meant for the local player get a bright green tile highlight + bold green {@code PICK UP} text.</li>
 *   <li>Items meant for a teammate get clean background-free shadowed {@code For Name} text in soft orange/amber
 *       positioned above RuneLite's ground-item text so it never covers the item name or sprite.</li>
 * </ul>
 */
public class GroundDropOverlay extends Overlay
{
	private static final Color PICKUP_GREEN = BundleType.LIFE.getColor();
	private static final Color PICKUP_FILL = new Color(0x2E, 0xCC, 0x71, 40);
	private static final Color TEAMMATE_TEXT_COLOR = new Color(0xF5, 0xA6, 0x5B);
	private static final int BASE_Y_OFFSET_PX = 22;
	private static final int STACK_OFFSET_PX = 14;

	private final Client client;
	private final ToaSupplyOptimizerPlugin plugin;
	private final ToaSupplyOptimizerConfig config;

	@Inject
	public GroundDropOverlay(
		Client client,
		ToaSupplyOptimizerPlugin plugin,
		ToaSupplyOptimizerConfig config
	)
	{
		this.client = client;
		this.plugin = plugin;
		this.config = config;
		setPosition(OverlayPosition.DYNAMIC);
		setLayer(OverlayLayer.ABOVE_SCENE);
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		if (!config.highlightGroundDrops())
		{
			return null;
		}

		List<GroundDropTracker.GroundDropMarker> markers = plugin.getActiveGroundDropMarkers();
		if (markers == null || markers.isEmpty())
		{
			return null;
		}

		WorldView wv = client.getTopLevelWorldView();
		if (wv == null)
		{
			return null;
		}

		Set<WorldPoint> highlightedTiles = new HashSet<>();
		Stroke prevStroke = graphics.getStroke();

		for (GroundDropTracker.GroundDropMarker marker : markers)
		{
			LocalPoint lp = LocalPoint.fromWorld(wv, marker.getLocation());
			if (lp == null)
			{
				continue;
			}

			// Draw bright green tile outline + subtle fill ONLY for the local player's pickups
			if (marker.isForLocalPlayer() && highlightedTiles.add(marker.getLocation()))
			{
				Polygon poly = Perspective.getCanvasTilePoly(client, lp);
				if (poly != null)
				{
					graphics.setColor(PICKUP_FILL);
					graphics.fillPolygon(poly);
					graphics.setColor(PICKUP_GREEN);
					graphics.setStroke(new BasicStroke(2.0f));
					graphics.drawPolygon(poly);
				}
			}

			String text = marker.formatLabel();
			Font font = marker.isForLocalPlayer()
				? FontManager.getRunescapeBoldFont()
				: FontManager.getRunescapeSmallFont();
			graphics.setFont(font);
			Point textLoc = Perspective.getCanvasTextLocation(client, graphics, lp, text, 0);
			if (textLoc == null)
			{
				continue;
			}

			Point lifted = new Point(
				textLoc.getX(),
				textLoc.getY() - BASE_Y_OFFSET_PX - (marker.getStackIndex() * STACK_OFFSET_PX)
			);
			Color textColor = marker.isForLocalPlayer() ? PICKUP_GREEN : TEAMMATE_TEXT_COLOR;
			OverlayUtil.renderTextLocation(graphics, lifted, text, textColor);
		}

		graphics.setStroke(prevStroke);
		return null;
	}
}
