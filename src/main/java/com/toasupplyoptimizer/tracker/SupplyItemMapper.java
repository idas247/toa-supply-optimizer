package com.toasupplyoptimizer.tracker;

import com.toasupplyoptimizer.model.SupplyType;
import com.toasupplyoptimizer.model.SupplyVector;
import java.util.HashMap;
import java.util.Map;
import lombok.Value;
import net.runelite.api.Item;
import net.runelite.api.gameval.ItemID;

/**
 * Maps OSRS item IDs (ToA supplies + brought-in potions) to their {@link SupplyType} and exact dose count.
 */
public final class SupplyItemMapper
{
	@Value
	public static class SupplyItemInfo
	{
		SupplyType type;
		int doses;
	}

	private static final Map<Integer, SupplyItemInfo> ITEM_MAP = new HashMap<>();

	static
	{
		// Smelling salts
		put(ItemID.TOA_SUPPLY_STATS_2, SupplyType.SALT, 2);
		put(ItemID.TOA_SUPPLY_STATS_1, SupplyType.SALT, 1);

		// Ambrosia
		put(ItemID.TOA_SUPPLY_PANICHEAL_2, SupplyType.AMBROSIA, 2);
		put(ItemID.TOA_SUPPLY_PANICHEAL_1, SupplyType.AMBROSIA, 1);

		// Liquid adrenaline
		put(ItemID.TOA_SUPPLY_ENERGY_2, SupplyType.ADRENALINE, 2);
		put(ItemID.TOA_SUPPLY_ENERGY_1, SupplyType.ADRENALINE, 1);

		// Nectar
		put(ItemID.TOA_SUPPLY_HEAL_4, SupplyType.NECTAR, 4);
		put(ItemID.TOA_SUPPLY_HEAL_3, SupplyType.NECTAR, 3);
		put(ItemID.TOA_SUPPLY_HEAL_2, SupplyType.NECTAR, 2);
		put(ItemID.TOA_SUPPLY_HEAL_1, SupplyType.NECTAR, 1);

		// Tears of Elidinis
		put(ItemID.TOA_SUPPLY_PRAYER_4, SupplyType.TEARS, 4);
		put(ItemID.TOA_SUPPLY_PRAYER_3, SupplyType.TEARS, 3);
		put(ItemID.TOA_SUPPLY_PRAYER_2, SupplyType.TEARS, 2);
		put(ItemID.TOA_SUPPLY_PRAYER_1, SupplyType.TEARS, 1);

		// Blessed crystal scarab
		put(ItemID.TOA_SUPPLY_PRAYER_OVERTIME_2, SupplyType.SCARAB, 2);
		put(ItemID.TOA_SUPPLY_PRAYER_OVERTIME_1, SupplyType.SCARAB, 1);

		// Silk dressing
		put(ItemID.TOA_SUPPLY_HEAL_OVERTIME_2, SupplyType.SILK, 2);
		put(ItemID.TOA_SUPPLY_HEAL_OVERTIME_1, SupplyType.SILK, 1);

		// Brought-in Saradomin brews
		put(ItemID._4DOSEPOTIONOFSARADOMIN, SupplyType.BREW, 4);
		put(ItemID._3DOSEPOTIONOFSARADOMIN, SupplyType.BREW, 3);
		put(ItemID._2DOSEPOTIONOFSARADOMIN, SupplyType.BREW, 2);
		put(ItemID._1DOSEPOTIONOFSARADOMIN, SupplyType.BREW, 1);

		// Brought-in Super restores
		put(ItemID._4DOSE2RESTORE, SupplyType.RESTORE, 4);
		put(ItemID._3DOSE2RESTORE, SupplyType.RESTORE, 3);
		put(ItemID._2DOSE2RESTORE, SupplyType.RESTORE, 2);
		put(ItemID._1DOSE2RESTORE, SupplyType.RESTORE, 1);

		// Brought-in Sanfew serums
		put(ItemID.SANFEW_SALVE_4_DOSE, SupplyType.RESTORE, 4);
		put(ItemID.SANFEW_SALVE_3_DOSE, SupplyType.RESTORE, 3);
		put(ItemID.SANFEW_SALVE_2_DOSE, SupplyType.RESTORE, 2);
		put(ItemID.SANFEW_SALVE_1_DOSE, SupplyType.RESTORE, 1);

		// Brought-in Prayer potions
		put(ItemID._4DOSEPRAYERRESTORE, SupplyType.RESTORE, 4);
		put(ItemID._3DOSEPRAYERRESTORE, SupplyType.RESTORE, 3);
		put(ItemID._2DOSEPRAYERRESTORE, SupplyType.RESTORE, 2);
		put(ItemID._1DOSEPRAYERRESTORE, SupplyType.RESTORE, 1);

		// Brought-in Prayer regeneration potions
		put(ItemID._4DOSE1PRAYER_REGENERATION, SupplyType.PRAYER_REGEN, 4);
		put(ItemID._3DOSE1PRAYER_REGENERATION, SupplyType.PRAYER_REGEN, 3);
		put(ItemID._2DOSE1PRAYER_REGENERATION, SupplyType.PRAYER_REGEN, 2);
		put(ItemID._1DOSE1PRAYER_REGENERATION, SupplyType.PRAYER_REGEN, 1);
	}

	private SupplyItemMapper()
	{
	}

	private static void put(int itemId, SupplyType type, int doses)
	{
		ITEM_MAP.put(itemId, new SupplyItemInfo(type, doses));
	}

	public static SupplyItemInfo lookup(int itemId)
	{
		return ITEM_MAP.get(itemId);
	}

	public static boolean isToaSupplyItem(int itemId)
	{
		SupplyItemInfo info = ITEM_MAP.get(itemId);
		return info != null && info.getType().isToaSupply();
	}

	public static boolean isSupplyBag(int itemId)
	{
		return itemId == ItemID.TOA_MIDRAIDLOOT_BAG;
	}

	public static boolean isSunKeris(int itemId)
	{
		return itemId == ItemID.KERIS_PARTISAN_SUN;
	}

	public static SupplyVector fromItems(Item[] items, boolean toaOnly)
	{
		if (items == null || items.length == 0)
		{
			return SupplyVector.EMPTY;
		}
		SupplyVector.Builder builder = SupplyVector.builder();
		for (Item item : items)
		{
			if (item == null || item.getQuantity() <= 0)
			{
				continue;
			}
			SupplyItemInfo info = lookup(item.getId());
			if (info != null && (!toaOnly || info.getType().isToaSupply()))
			{
				builder.add(info.getType(), info.getDoses() * item.getQuantity());
			}
		}
		return builder.build();
	}
}
