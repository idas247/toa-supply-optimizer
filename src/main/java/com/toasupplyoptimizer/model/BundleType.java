package com.toasupplyoptimizer.model;

import java.awt.Color;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.InventoryID;

@RequiredArgsConstructor
@Getter
public enum BundleType
{
	LIFE(
		"Life",
		InterfaceID.ToaMidraidLoot.SELECT_BUTTON_1,
		InterfaceID.ToaMidraidLoot.BUNDLE_1,
		InventoryID.TOA_MIDRAIDLOOT_BUNDLE1,
		new Color(0x2E, 0xCC, 0x71)
	),
	CHAOS(
		"Chaos",
		InterfaceID.ToaMidraidLoot.SELECT_BUTTON_2,
		InterfaceID.ToaMidraidLoot.BUNDLE_2,
		InventoryID.TOA_MIDRAIDLOOT_BUNDLE2,
		new Color(0xF3, 0x9C, 0x12)
	),
	POWER(
		"Power",
		InterfaceID.ToaMidraidLoot.SELECT_BUTTON_3,
		InterfaceID.ToaMidraidLoot.BUNDLE_3,
		InventoryID.TOA_MIDRAIDLOOT_BUNDLE3,
		new Color(0x00, 0xD2, 0xD3)
	);

	private final String displayName;
	private final int selectWidgetId;
	private final int containerWidgetId;
	private final int inventoryId;
	private final Color color;

	public static BundleType bySelectWidgetId(int widgetId)
	{
		for (BundleType type : values())
		{
			if (type.selectWidgetId == widgetId)
			{
				return type;
			}
		}
		return null;
	}

	public static BundleType byInventoryId(int inventoryId)
	{
		for (BundleType type : values())
		{
			if (type.inventoryId == inventoryId)
			{
				return type;
			}
		}
		return null;
	}
}
