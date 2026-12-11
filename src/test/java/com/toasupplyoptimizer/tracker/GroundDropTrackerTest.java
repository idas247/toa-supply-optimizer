package com.toasupplyoptimizer.tracker;

import com.toasupplyoptimizer.model.SupplyType;
import com.toasupplyoptimizer.model.SupplyVector;
import com.toasupplyoptimizer.solver.DropPlanGenerator;
import java.util.Arrays;
import java.util.List;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.gameval.ItemID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GroundDropTrackerTest
{
	@Test
	void differentiatesLocalPickupFromTeammateDropAndStacksOnSameTile()
	{
		GroundDropTracker tracker = new GroundDropTracker();
		WorldPoint tile = new WorldPoint(3550, 5150, 0);

		List<DropPlanGenerator.DropTransfer> plan = Arrays.asList(
			new DropPlanGenerator.DropTransfer("Alice", "Bob", SupplyType.SALT, 2),
			new DropPlanGenerator.DropTransfer("Alice", "Carol", SupplyType.TEARS, 4)
		);

		// Alice drops Salt, Tears, and an unplanned Nectar on the same Nexus tile
		assertTrue(tracker.addGroundItem(tile, ItemID.TOA_SUPPLY_STATS_2));
		assertTrue(tracker.addGroundItem(tile, ItemID.TOA_SUPPLY_PRAYER_4));
		assertTrue(tracker.addGroundItem(tile, ItemID.TOA_SUPPLY_HEAL_4));

		// From Bob's perspective: Salt = PICK UP (local), Tears = -> Carol (teammate), Nectar = ignored
		tracker.recompute("Bob", plan, true);
		List<GroundDropTracker.GroundDropMarker> markers = tracker.getActiveMarkers();
		assertEquals(2, markers.size());

		GroundDropTracker.GroundDropMarker saltMarker = markers.get(0);
		assertTrue(saltMarker.isForLocalPlayer());
		assertEquals("PICK UP: Salt", saltMarker.formatLabel());
		assertEquals(0, saltMarker.getStackIndex());

		GroundDropTracker.GroundDropMarker tearsMarker = markers.get(1);
		assertFalse(tearsMarker.isForLocalPlayer());
		assertEquals("For Carol (Tears)", tearsMarker.formatLabel());
		assertEquals(1, tearsMarker.getStackIndex());

		// Once Bob picks up the Salt (despawn), only Carol's Tears label remains
		assertTrue(tracker.untrackDespawnedItem(tile, ItemID.TOA_SUPPLY_STATS_2));
		tracker.recompute("Bob", plan, true);
		assertEquals(1, tracker.getActiveMarkers().size());
		assertEquals("For Carol (Tears)", tracker.getActiveMarkers().get(0).formatLabel());

		// Leaving Nexus clears all markers
		tracker.recompute("Bob", plan, false);
		assertTrue(tracker.getActiveMarkers().isEmpty());
	}

	@Test
	void groundPickupMarkerPersistsAfterDonorInventoryUpdatesUntilPickedUp()
	{
		GroundDropTracker tracker = new GroundDropTracker();
		WorldPoint tile = new WorldPoint(3550, 5150, 0);

		List<DropPlanGenerator.DropTransfer> initialPlan = Arrays.asList(
			new DropPlanGenerator.DropTransfer("Alice", "Bob", SupplyType.AMBROSIA, 2)
		);

		// Alice drops Ambrosia -> Bob sees PICK UP: Amb
		assertTrue(tracker.addGroundItem(tile, ItemID.TOA_SUPPLY_PANICHEAL_2));
		tracker.recompute("Bob", initialPlan, true);
		assertEquals(1, tracker.getActiveMarkers().size());
		assertEquals("PICK UP: Amb", tracker.getActiveMarkers().get(0).formatLabel());

		// One tick later: Alice's inventory updates so the solver temporarily sees 0 pending drops
		// while the Ambrosia is still on the floor -> Bob MUST still see PICK UP: Amb!
		tracker.recompute("Bob", Arrays.asList(), true);
		assertEquals(1, tracker.getActiveMarkers().size());
		assertEquals("PICK UP: Amb", tracker.getActiveMarkers().get(0).formatLabel());

		// Once someone picks it up (ItemDespawned), the marker clears immediately
		assertTrue(tracker.untrackDespawnedItem(tile, ItemID.TOA_SUPPLY_PANICHEAL_2));
		tracker.recompute("Bob", Arrays.asList(), true);
		assertTrue(tracker.getActiveMarkers().isEmpty());
	}

	@Test
	void handlesWsBeforeItemSpawnedAndStackedMultiRecipientPickup()
	{
		GroundDropTracker tracker = new GroundDropTracker();
		WorldPoint tile = new WorldPoint(3550, 5150, 0);

		List<DropPlanGenerator.DropTransfer> plan = Arrays.asList(
			new DropPlanGenerator.DropTransfer("Alice", "Bob", SupplyType.SALT, 2),
			new DropPlanGenerator.DropTransfer("Alice", "Carol", SupplyType.SALT, 2)
		);

		// 1. Before items spawn, Bob receives the group drop plan (caches Nexus demand)
		tracker.recompute("Bob", plan, true);
		// 2. Alice drops 2 Salts and her WS inventory message arrives BEFORE ItemSpawned, clearing live plan
		tracker.recompute("Bob", Arrays.asList(), true);
		// 3. Now ItemSpawned fires for both Salts on the same tile -> Bob still sees PICK UP: Salt!
		assertTrue(tracker.addGroundItem(tile, ItemID.TOA_SUPPLY_STATS_2));
		assertTrue(tracker.addGroundItem(tile, ItemID.TOA_SUPPLY_STATS_2));
		tracker.recompute("Bob", Arrays.asList(), true);
		assertEquals(2, tracker.getActiveMarkers().size());
		assertTrue(tracker.getActiveMarkers().stream().anyMatch(m -> m.isForLocalPlayer() && "PICK UP: Salt".equals(m.formatLabel())));
		assertTrue(tracker.getActiveMarkers().stream().anyMatch(m -> !m.isForLocalPlayer() && "For Carol (Salt)".equals(m.formatLabel())));

		// 4. Carol picks up 1 Salt first (1 item despawns, and live plan updates to only Bob needing Salt)
		assertTrue(tracker.untrackDespawnedItem(tile, ItemID.TOA_SUPPLY_STATS_2));
		tracker.recompute("Bob", Arrays.asList(new DropPlanGenerator.DropTransfer("Alice", "Bob", SupplyType.SALT, 2)), true);
		assertEquals(1, tracker.getActiveMarkers().size());
		assertTrue(tracker.getActiveMarkers().get(0).isForLocalPlayer(),
			"After Carol picks up 1 of 2 stacked Salts, the remaining Salt must still highlight PICK UP for Bob");
	}

	@Test
	void labelsAllThreeDroppedSaltsEvenAsLiveDropPlanShrinksAfterEachDrop()
	{
		GroundDropTracker tracker = new GroundDropTracker();
		WorldPoint tile1 = new WorldPoint(3550, 5150, 0);
		WorldPoint tile2 = new WorldPoint(3551, 5150, 0);
		WorldPoint tile3 = new WorldPoint(3552, 5150, 0);

		// Before dropping: plan calls for Alice to drop 3 Salts (6 doses) -> Teammate
		tracker.recompute("Alice", Arrays.asList(
			new DropPlanGenerator.DropTransfer("Alice", "Teammate", SupplyType.SALT, 6)
		), true);

		// Drop 1st Salt -> live plan shrinks to 2 Salts (4 doses)
		assertTrue(tracker.addGroundItem(tile1, ItemID.TOA_SUPPLY_STATS_2));
		tracker.recompute("Alice", Arrays.asList(
			new DropPlanGenerator.DropTransfer("Alice", "Teammate", SupplyType.SALT, 4)
		), true);
		assertEquals(1, tracker.getActiveMarkers().size());
		assertEquals("For Teammate (Salt)", tracker.getActiveMarkers().get(0).formatLabel());

		// Drop 2nd Salt -> live plan shrinks to 1 Salt (2 doses) -> BOTH floor Salts must stay labeled!
		assertTrue(tracker.addGroundItem(tile2, ItemID.TOA_SUPPLY_STATS_2));
		tracker.recompute("Alice", Arrays.asList(
			new DropPlanGenerator.DropTransfer("Alice", "Teammate", SupplyType.SALT, 2)
		), true);
		assertEquals(2, tracker.getActiveMarkers().size());
		assertTrue(tracker.getActiveMarkers().stream().allMatch(m -> "For Teammate (Salt)".equals(m.formatLabel())));

		// Drop 3rd Salt -> live plan shrinks to 0 -> ALL THREE floor Salts must be labeled!
		assertTrue(tracker.addGroundItem(tile3, ItemID.TOA_SUPPLY_STATS_2));
		tracker.recompute("Alice", Arrays.asList(), true);
		assertEquals(3, tracker.getActiveMarkers().size(),
			"All 3 dropped Salts on the Nexus floor must display their recipient label");
		assertTrue(tracker.getActiveMarkers().stream().allMatch(m -> "For Teammate (Salt)".equals(m.formatLabel())));
	}

	@Test
	void exposesInFlightSuppliesByRecipientMemberIdForSecondDonorSuppression()
	{
		GroundDropTracker tracker = new GroundDropTracker();
		WorldPoint tile = new WorldPoint(3550, 5150, 0);

		DropPlanGenerator.DropTransfer transfer = new DropPlanGenerator.DropTransfer(
			100L, 200L, "Alice", "Bob", SupplyType.SALT, 2
		);
		assertTrue(tracker.addGroundItem(tile, ItemID.TOA_SUPPLY_STATS_2));
		tracker.recompute(300L, "Delta", Arrays.asList(transfer), true);

		java.util.Map<Long, SupplyVector> inFlight = tracker.getInFlightSuppliesByRecipientId();
		assertEquals(2, inFlight.get(200L).get(SupplyType.SALT),
			"Bob (memberId 200) should be credited 2 Salt doses currently sitting on the Nexus floor");
	}
}
