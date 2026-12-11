package com.toasupplyoptimizer;

import com.toasupplyoptimizer.model.OptimizerPreferences;
import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;
import net.runelite.client.config.ConfigSection;

@ConfigGroup(ToaSupplyOptimizerConfig.GROUP)
public interface ToaSupplyOptimizerConfig extends Config
{
	String GROUP = "toasupplyoptimizer";

	@ConfigSection(
		name = "Overlay & Safety",
		description = "Helpful Spirit interface overlay and click-safety options",
		position = 0
	)
	String overlaySection = "overlay";

	@ConfigSection(
		name = "Strategy",
		description = "High-level raid strategy and Spirit #1 lookahead style",
		position = 1
	)
	String strategySection = "strategy";

	@ConfigItem(
		keyName = "highlightRecommendedBundle",
		name = "Highlight recommended bundle",
		description = "Highlights the recommended Life (green), Chaos (orange), or Power (cyan) button on the Helpful Spirit interface",
		section = overlaySection,
		position = 0
	)
	default boolean highlightRecommendedBundle()
	{
		return true;
	}

	@ConfigItem(
		keyName = "showWaitingBanner",
		name = "Show waiting-for-party status",
		description = "Shows an amber status badge while waiting for teammates to open the Helpful Spirit",
		section = overlaySection,
		position = 1
	)
	default boolean showWaitingBanner()
	{
		return true;
	}

	@ConfigItem(
		keyName = "markDehydrationWarning",
		name = "Show Dehydration reminder",
		description = "Displays a Dehydration reminder on the Helpful Spirit interface when Nectar/Ambrosia are disabled",
		section = overlaySection,
		position = 2
	)
	default boolean markDehydrationWarning()
	{
		return true;
	}

	@ConfigItem(
		keyName = "deprioritizeOtherBundles",
		name = "Deprioritize non-recommended bundles",
		description = "Moves Choose on non-recommended bundles to right-click when all teammates have scanned (Hub-compliant safety guard)",
		section = overlaySection,
		position = 3
	)
	default boolean deprioritizeOtherBundles()
	{
		return false;
	}

	@ConfigItem(
		keyName = "highlightInventoryDrops",
		name = "Highlight supplies to withdraw/drop",
		description = "Highlights items in your inventory and open Supplies pouch to withdraw or drop for teammates in the Nexus",
		section = overlaySection,
		position = 4
	)
	default boolean highlightInventoryDrops()
	{
		return true;
	}

	@ConfigItem(
		keyName = "highlightPouchSync",
		name = "Highlight Supplies pouch to sync",
		description = "Highlights your Supplies pouch in amber (SYNC) when opening it is needed to confirm exact pouch contents",
		section = overlaySection,
		position = 5
	)
	default boolean highlightPouchSync()
	{
		return true;
	}

	@ConfigItem(
		keyName = "highlightGroundDrops",
		name = "Highlight dropped supplies on ground",
		description = "Highlights dropped supplies meant for you in green (PICK UP) and labels teammates' dropped supplies with their name in the Nexus",
		section = overlaySection,
		position = 6
	)
	default boolean highlightGroundDrops()
	{
		return true;
	}

	@ConfigItem(
		keyName = "preset",
		name = "Strategy Preset",
		description = "Choose the raid supply strategy for your team",
		section = strategySection,
		position = 0
	)
	default OptimizerPreferences.Preset preset()
	{
		return OptimizerPreferences.Preset.BALANCED;
	}

	@ConfigItem(
		keyName = "spirit1RiskStyle",
		name = "Spirit #1 Lookahead Style",
		description = "Safe protects against bad Spirit #2 RNG; Greedy favors higher average upside",
		section = strategySection,
		position = 1
	)
	default OptimizerPreferences.Spirit1RiskStyle spirit1RiskStyle()
	{
		return OptimizerPreferences.Spirit1RiskStyle.BALANCED;
	}

	@ConfigItem(
		keyName = "midRaidBurn",
		name = "Paths 3-4 Supply Burn",
		description = "How heavily your group burns supplies between Spirit #1 and Spirit #2",
		section = strategySection,
		position = 2
	)
	default OptimizerPreferences.MidRaidBurnLevel midRaidBurn()
	{
		return OptimizerPreferences.MidRaidBurnLevel.MEDIUM;
	}
}
