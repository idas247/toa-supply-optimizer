package com.toasupplyoptimizer.tracker;

import com.toasupplyoptimizer.model.RaidInvocations;
import com.toasupplyoptimizer.model.SupplyInvocation;
import com.toasupplyoptimizer.model.SupplyType;
import com.toasupplyoptimizer.model.SupplyVector;
import net.runelite.api.Item;
import net.runelite.api.gameval.ItemID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SupplyItemMapperTest
{
	@Test
	void mapsExactDosesForToaAndRegularSupplies()
	{
		Item[] items = new Item[]{
			new Item(ItemID.TOA_SUPPLY_STATS_2, 1),       // 2 salt doses
			new Item(ItemID.TOA_SUPPLY_STATS_1, 1),       // 1 salt dose
			new Item(ItemID.TOA_SUPPLY_PANICHEAL_1, 1),   // 1 ambrosia dose (No Help Needed)
			new Item(ItemID.TOA_SUPPLY_HEAL_4, 2),        // 8 nectar doses
			new Item(ItemID.TOA_SUPPLY_PRAYER_3, 1),      // 3 tears doses
			new Item(ItemID.TOA_SUPPLY_ENERGY_2, 1),      // 2 adrenaline doses
			new Item(ItemID._4DOSEPOTIONOFSARADOMIN, 2),  // 8 brew doses
			new Item(ItemID._4DOSE2RESTORE, 3),           // 12 restore doses
			new Item(ItemID.SANFEW_SALVE_4_DOSE, 1),      // 4 restore doses
			new Item(ItemID.KERIS_PARTISAN_SUN, 1)
		};

		SupplyVector all = SupplyItemMapper.fromItems(items, false);
		assertEquals(3, all.get(SupplyType.SALT));
		assertEquals(1, all.get(SupplyType.AMBROSIA));
		assertEquals(8, all.get(SupplyType.NECTAR));
		assertEquals(3, all.get(SupplyType.TEARS));
		assertEquals(2, all.get(SupplyType.ADRENALINE));
		assertEquals(8, all.get(SupplyType.BREW));
		assertEquals(16, all.get(SupplyType.RESTORE));

		SupplyVector toaOnly = SupplyItemMapper.fromItems(items, true);
		assertEquals(0, toaOnly.get(SupplyType.BREW));
		assertEquals(0, toaOnly.get(SupplyType.RESTORE));
		assertEquals(3, toaOnly.get(SupplyType.SALT));

		assertTrue(SupplyItemMapper.isSunKeris(ItemID.KERIS_PARTISAN_SUN));
		assertTrue(SupplyItemMapper.isSupplyBag(ItemID.TOA_MIDRAIDLOOT_BAG));
		assertFalse(SupplyItemMapper.isSunKeris(ItemID.TOA_SUPPLY_STATS_2));

		// Human-friendly whole & fraction formatting
		assertEquals("1 1/2", SupplyType.SALT.formatQuantity(3));
		assertEquals("1/2", SupplyType.AMBROSIA.formatQuantity(1));
		assertEquals("2", SupplyType.NECTAR.formatQuantity(8));
		assertEquals("3/4", SupplyType.TEARS.formatQuantity(3));
		assertEquals("1 1/2", SupplyType.BREW.formatQuantity(6));
		assertEquals("1 1/2 Salt, 1/2 Amb, 1 Adren, 2 Nect, 3/4 Tears", toaOnly.formatShort(false));
	}

	@Test
	void infersNoHelpNeededAndOnADietFromBundles()
	{
		SupplyVector life = SupplyVector.builder()
			.add(SupplyType.AMBROSIA, 1) // 1-dose Ambrosia -> No Help Needed
			.add(SupplyType.NECTAR, 4)
			.add(SupplyType.TEARS, 4)
			.add(SupplyType.SCARAB, 2)
			// 0 Silk -> On a Diet
			.build();
		SupplyVector power = SupplyVector.builder()
			.add(SupplyType.SALT, 2)
			.add(SupplyType.ADRENALINE, 2)
			.build();

		RaidInvocations inferred = InvocationTracker.inferFromBundleVectors(life, power, RaidInvocations.DEFAULT);
		assertEquals(SupplyInvocation.NO_HELP_NEEDED, inferred.getSupplyInvocation());
		assertTrue(inferred.isOnADiet());
	}

	@Test
	void pouchWithdrawalDeltaReducesCachedPouchAccurately()
	{
		LocalSupplyTracker tracker = new LocalSupplyTracker(null);
		// Simulate initial pouch via withdrawal delta in reverse (deposit via negative delta test)
		SupplyVector beforeInv = SupplyVector.builder().add(SupplyType.SALT, 0).build();
		SupplyVector afterInv = SupplyVector.builder().add(SupplyType.SALT, 2).build();
		// Empty pouch stays clamped at 0
		assertFalse(tracker.applyInventoryWithdrawalDelta(beforeInv, afterInv));
		assertEquals(0, tracker.getPouchSupplies().get(SupplyType.SALT));
	}

	@Test
	void parsesPartyBoardRaidLevelTextWithAndWithoutColorTags()
	{
		assertEquals(500, InvocationTracker.parseRaidLevelText("500"));
		assertEquals(500, InvocationTracker.parseRaidLevelText("Raid Level: <col=ff9040>500</col> (29)"));
		assertEquals(425, InvocationTracker.parseRaidLevelText("<col=ffffff>425</col>"));
		assertEquals(0, InvocationTracker.parseRaidLevelText("0"));
		assertEquals(-1, InvocationTracker.parseRaidLevelText(""));
	}
}
