package com.toasupplyoptimizer.tracker;

import com.toasupplyoptimizer.model.SupplyType;
import com.toasupplyoptimizer.model.SupplyVector;
import com.toasupplyoptimizer.solver.DropPlanGenerator;
import java.util.Arrays;
import java.util.List;
import net.runelite.api.gameval.ItemID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PendingDropTrackerTest
{
	@Test
	void highlightsPouchWithdrawThenInventoryDropAndClearsAfterDropping()
	{
		PendingDropTracker tracker = new PendingDropTracker();
		List<DropPlanGenerator.DropTransfer> plan = Arrays.asList(
			new DropPlanGenerator.DropTransfer("Alice", "Bob", SupplyType.SALT, 2),
			new DropPlanGenerator.DropTransfer("Alice", "Carol", SupplyType.TEARS, 4),
			new DropPlanGenerator.DropTransfer("Bob", "Alice", SupplyType.AMBROSIA, 2) // not Alice's drop
		);

		// Initially both Salt and Tears are still inside the Supply Pouch, not yet withdrawn into inventory
		SupplyVector inv0 = SupplyVector.EMPTY;
		SupplyVector pouch0 = SupplyVector.builder().add(SupplyType.SALT, 4).add(SupplyType.TEARS, 8).build();
		tracker.recompute("Alice", plan, inv0, pouch0, true);

		assertTrue(tracker.getInventoryDrops().isEmpty());
		assertTrue(tracker.hasPouchWithdraws());
		assertEquals("OUT>Bo", tracker.getPouchWithdraws().get(SupplyType.SALT).badgeText(true));
		assertEquals("OUT>Ca", tracker.getPouchWithdraws().get(SupplyType.TEARS).badgeText(true));

		// Alice withdraws 1 Salt (2 doses) into inventory -> Salt moves from pouch highlight to inventory DRP highlight
		SupplyVector inv1 = SupplyVector.builder().add(SupplyType.SALT, 2).build();
		SupplyVector pouch1 = SupplyVector.builder().add(SupplyType.SALT, 2).add(SupplyType.TEARS, 8).build();
		tracker.recompute("Alice", plan, inv1, pouch1, true);

		assertFalse(tracker.getPouchWithdraws().containsKey(SupplyType.SALT));
		assertEquals("DRP>Bo", tracker.getInventoryDrops().get(SupplyType.SALT).badgeText(false));
		assertTrue(tracker.getPouchWithdraws().containsKey(SupplyType.TEARS));

		// Alice drops the Smelling salts (2) -> Salt highlight clears immediately
		tracker.recordDroppedItem(ItemID.TOA_SUPPLY_STATS_2);
		tracker.recompute("Alice", plan, SupplyVector.EMPTY, pouch1, true);
		assertFalse(tracker.getInventoryDrops().containsKey(SupplyType.SALT));
		assertFalse(tracker.getPouchWithdraws().containsKey(SupplyType.SALT));
		assertTrue(tracker.getPouchWithdraws().containsKey(SupplyType.TEARS));

		// Leaving Nexus clears all highlights immediately
		tracker.recompute("Alice", plan, SupplyVector.EMPTY, pouch1, false);
		assertTrue(tracker.getInventoryDrops().isEmpty());
		assertFalse(tracker.hasPouchWithdraws());
	}

	@Test
	void seedingClaimedBundleMarksPouchForSync()
	{
		LocalSupplyTracker tracker = new LocalSupplyTracker(null);
		SupplyVector power = SupplyVector.builder().add(SupplyType.SALT, 4).add(SupplyType.ADRENALINE, 2).build();
		tracker.seedClaimedBundleIntoPouch(power);

		assertEquals(4, tracker.getPouchSupplies().get(SupplyType.SALT));
		assertEquals(2, tracker.getPouchSupplies().get(SupplyType.ADRENALINE));
		assertFalse(tracker.isPouchAuthoritativelySynced());
	}

	@Test
	void pickingDroppedSaltBackUpRestoresDropHighlight()
	{
		PendingDropTracker tracker = new PendingDropTracker();
		List<DropPlanGenerator.DropTransfer> plan = Arrays.asList(
			new DropPlanGenerator.DropTransfer("Alice", "Bob", SupplyType.SALT, 2)
		);

		// Alice starts with 2 Salts (4 doses) in inventory -> highlighted DRP>Bo
		SupplyVector twoSalts = SupplyVector.builder().add(SupplyType.SALT, 4).build();
		tracker.recompute("Alice", plan, twoSalts, SupplyVector.EMPTY, true);
		assertEquals("DRP>Bo", tracker.getInventoryDrops().get(SupplyType.SALT).badgeText(false));

		// Alice drops 1 Salt (2 doses) -> highlight clears immediately
		tracker.recordDroppedItem(ItemID.TOA_SUPPLY_STATS_2);
		tracker.recompute("Alice", plan, twoSalts, SupplyVector.EMPTY, true);
		assertFalse(tracker.getInventoryDrops().containsKey(SupplyType.SALT));

		// Next tick: inventory updates to 1 Salt (2 doses) and plan temporarily has no full drop
		SupplyVector oneSalt = SupplyVector.builder().add(SupplyType.SALT, 2).build();
		tracker.recompute("Alice", Arrays.asList(), oneSalt, SupplyVector.EMPTY, true);
		assertFalse(tracker.getInventoryDrops().containsKey(SupplyType.SALT));

		// Alice picks the dropped Salt back up -> inventory goes 2 -> 4 doses, highlight MUST return!
		tracker.recompute("Alice", plan, twoSalts, SupplyVector.EMPTY, true);
		assertTrue(tracker.getInventoryDrops().containsKey(SupplyType.SALT),
			"Picking up a dropped Salt should restore the DROP highlight");
		assertEquals("DRP>Bo", tracker.getInventoryDrops().get(SupplyType.SALT).badgeText(false));
	}

	@Test
	void pickingUpOneOfTwoDroppedSaltsImmediatelyHighlightsThatSalt()
	{
		PendingDropTracker tracker = new PendingDropTracker();
		List<DropPlanGenerator.DropTransfer> dropTwoPlan = Arrays.asList(
			new DropPlanGenerator.DropTransfer("Alice", "Teammate", SupplyType.SALT, 4)
		);
		List<DropPlanGenerator.DropTransfer> dropOnePlan = Arrays.asList(
			new DropPlanGenerator.DropTransfer("Alice", "Teammate", SupplyType.SALT, 2)
		);

		// Start: Alice has 2 Salts in pouch (4 doses) + 2 Salts in inventory (4 doses) = 8 doses; plan = drop 2 Salts (4 doses)
		SupplyVector pouchTwoSalts = SupplyVector.builder().add(SupplyType.SALT, 4).build();
		SupplyVector invTwoSalts = SupplyVector.builder().add(SupplyType.SALT, 4).build();
		SupplyVector invOneSalt = SupplyVector.builder().add(SupplyType.SALT, 2).build();
		tracker.recompute("Alice", dropTwoPlan, invTwoSalts, pouchTwoSalts, true);
		assertEquals(4, tracker.getInventoryDrops().get(SupplyType.SALT).getRemainingDoses());

		// Alice drops BOTH Salts -> highlights clear
		tracker.recordDroppedItem(ItemID.TOA_SUPPLY_STATS_2);
		tracker.recompute("Alice", dropOnePlan, invOneSalt, pouchTwoSalts, true);
		assertEquals(2, tracker.getInventoryDrops().get(SupplyType.SALT).getRemainingDoses(),
			"After dropping 1 of 2 Salts, the remaining 1 Salt should still be highlighted");

		tracker.recordDroppedItem(ItemID.TOA_SUPPLY_STATS_2);
		tracker.recompute("Alice", dropOnePlan, SupplyVector.EMPTY, pouchTwoSalts, true);
		assertFalse(tracker.getInventoryDrops().containsKey(SupplyType.SALT),
			"After dropping both Salts, inventory highlight should clear");

		// Alice picks up ONLY ONE of the two dropped Salts (inv goes 0 -> 2, live plan says drop 1 Salt = 2 doses)
		tracker.recompute("Alice", dropOnePlan, invOneSalt, pouchTwoSalts, true);
		assertTrue(tracker.getInventoryDrops().containsKey(SupplyType.SALT),
			"Picking up 1 of 2 dropped Salts must immediately re-highlight that 1 Salt to drop");
		assertEquals(2, tracker.getInventoryDrops().get(SupplyType.SALT).getRemainingDoses());

		// Alice picks up the SECOND dropped Salt -> both Salts (4 doses) highlight again
		tracker.recompute("Alice", dropTwoPlan, invTwoSalts, pouchTwoSalts, true);
		assertEquals(4, tracker.getInventoryDrops().get(SupplyType.SALT).getRemainingDoses());
	}

	@Test
	void clearsCompletedDropCreditOnceTeammatePicksUpAndFloorIsEmpty()
	{
		PendingDropTracker tracker = new PendingDropTracker();
		List<DropPlanGenerator.DropTransfer> dropTwoPlan = Arrays.asList(
			new DropPlanGenerator.DropTransfer("Alice", "Bob", SupplyType.SALT, 4)
		);
		java.util.Set<SupplyType> saltOnFloor = java.util.Collections.singleton(SupplyType.SALT);
		java.util.Set<SupplyType> emptyFloor = java.util.Collections.emptySet();

		SupplyVector pouchTwo = SupplyVector.builder().add(SupplyType.SALT, 4).build();
		SupplyVector invTwo = SupplyVector.builder().add(SupplyType.SALT, 4).build();

		tracker.recompute("Alice", dropTwoPlan, invTwo, pouchTwo, true, emptyFloor);
		assertEquals(4, tracker.getInventoryDrops().get(SupplyType.SALT).getRemainingDoses());

		// Alice drops both Salts onto the floor
		tracker.recordDroppedItem(ItemID.TOA_SUPPLY_STATS_2);
		tracker.recordDroppedItem(ItemID.TOA_SUPPLY_STATS_2);
		tracker.recompute("Alice", Arrays.asList(), SupplyVector.EMPTY, pouchTwo, true, saltOnFloor);
		assertFalse(tracker.getInventoryDrops().containsKey(SupplyType.SALT));

		// Bob picks up BOTH Salts -> floor is now empty and live drop plan is empty -> drop credit clears
		tracker.recompute("Alice", Arrays.asList(), SupplyVector.EMPTY, pouchTwo, true, emptyFloor);
		assertFalse(tracker.getInventoryDrops().containsKey(SupplyType.SALT));

		// Later in the same Nexus, someone drops an unrelated Salt for Alice and Alice picks it up
		// while live drop plan is STILL empty -> must NOT falsely re-trigger stale DROP highlight!
		SupplyVector invOne = SupplyVector.builder().add(SupplyType.SALT, 2).build();
		tracker.recompute("Alice", Arrays.asList(), invOne, pouchTwo, true, emptyFloor);
		assertFalse(tracker.getInventoryDrops().containsKey(SupplyType.SALT),
			"Unrelated later pickup after completed transfer must not resurrect stale drop highlights");
	}

	@Test
	void cancelledDropClickRevertsAndRestoresHighlightAfterTimeout()
	{
		PendingDropTracker tracker = new PendingDropTracker();
		List<DropPlanGenerator.DropTransfer> plan = Arrays.asList(
			new DropPlanGenerator.DropTransfer("Alice", "Bob", SupplyType.SALT, 2)
		);
		SupplyVector twoSalts = SupplyVector.builder().add(SupplyType.SALT, 4).build();

		tracker.recompute("Alice", plan, twoSalts, SupplyVector.EMPTY, true);
		assertTrue(tracker.getInventoryDrops().containsKey(SupplyType.SALT));

		// User clicks Drop, highlight clears optimistically — but item never leaves inventory (lag/cancel)
		tracker.recordDroppedItem(ItemID.TOA_SUPPLY_STATS_2);
		tracker.recompute("Alice", plan, twoSalts, SupplyVector.EMPTY, true);
		assertFalse(tracker.getInventoryDrops().containsKey(SupplyType.SALT));

		// After 3 game ticks without an inventory decrease, unconfirmed drop expires and highlight returns
		assertFalse(tracker.onGameTick());
		assertFalse(tracker.onGameTick());
		assertFalse(tracker.onGameTick());
		assertTrue(tracker.onGameTick());

		tracker.recompute("Alice", plan, twoSalts, SupplyVector.EMPTY, true);
		assertTrue(tracker.getInventoryDrops().containsKey(SupplyType.SALT),
			"Cancelled drop click must restore DROP highlight after timeout");
	}

	@Test
	void backgroundPlanUpdateWithOlderSnapshotDoesNotFalselyResetConfirmedDropCredit()
	{
		PendingDropTracker tracker = new PendingDropTracker();
		List<DropPlanGenerator.DropTransfer> plan = Arrays.asList(
			new DropPlanGenerator.DropTransfer(10L, 20L, "Alice", "Bob", SupplyType.SALT, 2)
		);
		SupplyVector twoSalts = SupplyVector.builder().add(SupplyType.SALT, 4).build();
		SupplyVector oneSalt = SupplyVector.builder().add(SupplyType.SALT, 2).build();

		// Initial state: Alice has 2 Salts -> highlighted
		tracker.recompute(10L, "Alice", plan, twoSalts, SupplyVector.EMPTY, true, java.util.Collections.emptySet(), true);
		assertTrue(tracker.getInventoryDrops().containsKey(SupplyType.SALT));

		// Client thread: Alice clicks Drop and inventory drops 4 -> 2 (confirmed!)
		tracker.recordDroppedItem(ItemID.TOA_SUPPLY_STATS_2);
		tracker.reconcileLocalSupplies(oneSalt);
		tracker.recompute(10L, "Alice", plan, oneSalt, SupplyVector.EMPTY, true, java.util.Collections.singleton(SupplyType.SALT), false);
		assertFalse(tracker.getInventoryDrops().containsKey(SupplyType.SALT));

		// Background solver finishes with an older pre-drop snapshot (twoSalts) and reconcileSupplies=false
		// -> MUST NOT treat older snapshot as a pickup!
		tracker.recompute(10L, "Alice", plan, twoSalts, SupplyVector.EMPTY, true, java.util.Collections.singleton(SupplyType.SALT), false);
		assertFalse(tracker.getInventoryDrops().containsKey(SupplyType.SALT),
			"Background solver publishing with an older snapshot must not cancel confirmed drop credit");
	}
}
