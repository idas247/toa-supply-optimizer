package com.toasupplyoptimizer.solver;

import com.toasupplyoptimizer.model.AccountSharingType;
import com.toasupplyoptimizer.model.BundleType;
import com.toasupplyoptimizer.model.PlayerSupplyState;
import com.toasupplyoptimizer.model.RaidInvocations;
import com.toasupplyoptimizer.model.SupplyType;
import com.toasupplyoptimizer.model.SupplyVector;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DropPlanGeneratorTest
{
	private final DropPlanGenerator generator = new DropPlanGenerator();

	@Test
	void skipsAmbrosiaAndNectarDropsWhenDehydrationIsActive()
	{
		SupplyVector life = SupplyVector.builder()
			.add(SupplyType.AMBROSIA, 4)
			.add(SupplyType.NECTAR, 20)
			.add(SupplyType.TEARS, 16)
			.build();
		SupplyVector power = SupplyVector.builder()
			.add(SupplyType.SALT, 4)
			.add(SupplyType.ADRENALINE, 2)
			.build();

		PlayerSupplyState alice = PlayerSupplyState.builder()
			.memberId(1L).displayName("Alice").accountSharingType(AccountSharingType.MAIN)
			.offeredBundles(PlayerSupplyState.bundleMap(life, SupplyVector.EMPTY, power))
			.build();
		PlayerSupplyState bob = PlayerSupplyState.builder()
			.memberId(2L).displayName("Bob").accountSharingType(AccountSharingType.MAIN)
			.offeredBundles(PlayerSupplyState.bundleMap(life, SupplyVector.EMPTY, power))
			.build();

		Map<Long, BundleType> picks = new HashMap<>();
		picks.put(1L, BundleType.LIFE);
		picks.put(2L, BundleType.POWER);

		RaidInvocations dehy = RaidInvocations.DEFAULT.toBuilder().dehydration(true).build();
		List<DropPlanGenerator.DropTransfer> drops = generator.generatePlan(Arrays.asList(alice, bob), picks, dehy);

		assertTrue(drops.stream().noneMatch(d -> d.getSupplyType() == SupplyType.AMBROSIA || d.getSupplyType() == SupplyType.NECTAR),
			"Dehydration should skip recommending Ambrosia/Nectar drops");
		assertTrue(drops.stream().anyMatch(d -> d.getSupplyType() == SupplyType.SALT),
			"Bob should drop excess Smelling salts to Alice");
		assertTrue(drops.stream().anyMatch(d -> d.getSupplyType() == SupplyType.TEARS),
			"Alice should drop excess Tears of Elidinis to Bob");
	}

	@Test
	void sharesHalfSaltAcrossThreePlayersWhenOnlyTwoVialsExist()
	{
		SupplyVector oneSalt = SupplyVector.builder().add(SupplyType.SALT, 2).build();
		SupplyVector noSalt = SupplyVector.builder().add(SupplyType.AMBROSIA, 2).build();

		PlayerSupplyState alice = PlayerSupplyState.builder()
			.memberId(1L).displayName("Alice").accountSharingType(AccountSharingType.MAIN)
			.offeredBundles(PlayerSupplyState.bundleMap(noSalt, SupplyVector.EMPTY, oneSalt)).build();
		PlayerSupplyState bob = PlayerSupplyState.builder()
			.memberId(2L).displayName("Bob").accountSharingType(AccountSharingType.MAIN)
			.offeredBundles(PlayerSupplyState.bundleMap(noSalt, oneSalt, oneSalt)).build();
		PlayerSupplyState carol = PlayerSupplyState.builder()
			.memberId(3L).displayName("Carol").accountSharingType(AccountSharingType.MAIN)
			.offeredBundles(PlayerSupplyState.bundleMap(noSalt, SupplyVector.EMPTY, oneSalt)).build();

		Map<Long, BundleType> picks = new HashMap<>();
		picks.put(1L, BundleType.LIFE);
		picks.put(2L, BundleType.CHAOS);
		picks.put(3L, BundleType.POWER);

		List<DropPlanGenerator.DropTransfer> drops = generator.generatePlan(
			Arrays.asList(alice, bob, carol), picks, RaidInvocations.DEFAULT
		);

		assertTrue(drops.stream().anyMatch(d ->
			d.getSupplyType() == SupplyType.SALT
				&& d.getDoses() == 1
				&& d.isShareBeforeRoom()
				&& "Alice".equals(d.getToPlayer())
				&& d.formatInstruction().contains("shares 1/2 Smelling salts with Alice (before room)")),
			"Should suggest sharing 1/2 Smelling salts with Alice before entering the room");
	}

	@Test
	void enforcesAsymmetricMainGimIronmanDropRules()
	{
		// Main has 2 Ambrosia (4 doses) and 0 Salts;
		// GIM has 0 Ambrosia and 0 Salts;
		// Ironman has 2 Salts (4 doses) and 0 Ambrosia.
		PlayerSupplyState main = PlayerSupplyState.builder()
			.memberId(1L).displayName("MainAcct").accountSharingType(AccountSharingType.MAIN)
			.currentSupplies(SupplyVector.builder().add(SupplyType.AMBROSIA, 4).build())
			.build();
		PlayerSupplyState gim = PlayerSupplyState.builder()
			.memberId(2L).displayName("GimAcct").accountSharingType(AccountSharingType.GIM).gimGroupName("Group Alpha")
			.currentSupplies(SupplyVector.EMPTY)
			.build();
		PlayerSupplyState iron = PlayerSupplyState.builder()
			.memberId(3L).displayName("IronAcct").accountSharingType(AccountSharingType.IRON)
			.currentSupplies(SupplyVector.builder().add(SupplyType.SALT, 4).build())
			.build();

		// Verify directed canDropTo matrix directly
		assertTrue(iron.canDropTo(main));
		assertFalse(iron.canDropTo(gim));
		assertTrue(gim.canDropTo(main));
		assertFalse(main.canDropTo(gim));
		assertFalse(main.canDropTo(iron));
		assertFalse(gim.canDropTo(iron));

		List<DropPlanGenerator.DropTransfer> drops = generator.generatePlan(
			Arrays.asList(main, gim, iron), new HashMap<>(), RaidInvocations.DEFAULT
		);

		// Ironman SHOULD drop 1 surplus Salt -> Main
		assertTrue(drops.stream().anyMatch(d ->
			"IronAcct".equals(d.getFromPlayer())
				&& "MainAcct".equals(d.getToPlayer())
				&& d.getSupplyType() == SupplyType.SALT
				&& d.getDoses() == 2),
			"Ironman should be allowed to drop surplus Salt to Main");

		// NOBODY should ever drop to GIM or Ironman here (Main cannot drop to GIM/IM; IM cannot drop to GIM)
		assertTrue(drops.stream().noneMatch(d -> "GimAcct".equals(d.getToPlayer())),
			"Neither Main nor Ironman can drop supplies to a GIM");
		assertTrue(drops.stream().noneMatch(d -> "IronAcct".equals(d.getToPlayer())),
			"Nobody can drop supplies to an Ironman");
	}

	@Test
	void sameGroupGimsShareWithEachOtherAndDropSurplusToMainButDifferentGimGroupsDoNot()
	{
		PlayerSupplyState gimA1 = PlayerSupplyState.builder()
			.memberId(1L).displayName("GimA1").accountSharingType(AccountSharingType.GIM).gimGroupName("Group Alpha")
			.currentSupplies(SupplyVector.builder().add(SupplyType.SALT, 6).build())
			.build();
		PlayerSupplyState gimA2 = PlayerSupplyState.builder()
			.memberId(2L).displayName("GimA2").accountSharingType(AccountSharingType.GIM).gimGroupName("Group Alpha")
			.currentSupplies(SupplyVector.EMPTY)
			.build();
		PlayerSupplyState gimB = PlayerSupplyState.builder()
			.memberId(3L).displayName("OtherGim").accountSharingType(AccountSharingType.GIM).gimGroupName("Other Group")
			.currentSupplies(SupplyVector.EMPTY)
			.build();
		PlayerSupplyState main = PlayerSupplyState.builder()
			.memberId(4L).displayName("MainFriend").accountSharingType(AccountSharingType.MAIN)
			.currentSupplies(SupplyVector.EMPTY)
			.build();

		assertTrue(gimA1.canDropTo(gimA2));
		assertFalse(gimA1.canDropTo(gimB));

		List<DropPlanGenerator.DropTransfer> drops = generator.generatePlan(
			Arrays.asList(gimA1, gimA2, gimB, main), new HashMap<>(), RaidInvocations.DEFAULT
		);

		assertTrue(drops.stream().anyMatch(d ->
			"GimA1".equals(d.getFromPlayer()) && "GimA2".equals(d.getToPlayer()) && d.getSupplyType() == SupplyType.SALT),
			"Same-group GIMs should share Salts with each other");
		assertTrue(drops.stream().anyMatch(d ->
			"MainFriend".equals(d.getToPlayer()) && d.getSupplyType() == SupplyType.SALT),
			"GIM group with surplus Salts should drop extra Salt to Main");
		assertTrue(drops.stream().noneMatch(d -> "OtherGim".equals(d.getToPlayer())),
			"GIM from a different group must never receive drops");
	}

	@Test
	void unevenSplitsDoNotHoardAndIronmanCoversMainBeforeHalfSaltSplit()
	{
		// Case 1: 3 Mains with [4, 0, 0] Ambrosia -> must drop 1 full Ambrosia (not hoard [4,0,0])
		PlayerSupplyState p1 = PlayerSupplyState.builder()
			.memberId(1L).displayName("P1").accountSharingType(AccountSharingType.MAIN)
			.currentSupplies(SupplyVector.builder().add(SupplyType.AMBROSIA, 4).add(SupplyType.NECTAR, 8).build())
			.build();
		PlayerSupplyState p2 = PlayerSupplyState.builder()
			.memberId(2L).displayName("P2").accountSharingType(AccountSharingType.MAIN)
			.currentSupplies(SupplyVector.EMPTY).build();
		PlayerSupplyState p3 = PlayerSupplyState.builder()
			.memberId(3L).displayName("P3").accountSharingType(AccountSharingType.MAIN)
			.currentSupplies(SupplyVector.EMPTY).build();

		List<DropPlanGenerator.DropTransfer> unevenDrops = generator.generatePlan(
			Arrays.asList(p1, p2, p3), new HashMap<>(), RaidInvocations.DEFAULT);
		assertTrue(unevenDrops.stream().anyMatch(d ->
			"P1".equals(d.getFromPlayer()) && d.getSupplyType() == SupplyType.AMBROSIA && d.getDoses() == 2),
			"[4,0,0] Ambrosia must drop 1 full vial to a teammate");
		assertTrue(unevenDrops.stream().anyMatch(d ->
			"P1".equals(d.getFromPlayer()) && d.getSupplyType() == SupplyType.NECTAR && d.getDoses() == 4),
			"[8,0,0] Nectar must drop 1 full vial to a teammate");

		// Case 2: 2 Mains (Main1=2 Salt, Main2=0) + 1 Ironman (IM1=4 Salt)
		// Phase ordering MUST export IM1's surplus full Salt -> Main2 directly (zero bogus Main1 1/2 Salt split!)
		PlayerSupplyState m1 = PlayerSupplyState.builder()
			.memberId(10L).displayName("Main1").accountSharingType(AccountSharingType.MAIN)
			.currentSupplies(SupplyVector.builder().add(SupplyType.SALT, 2).build()).build();
		PlayerSupplyState m2 = PlayerSupplyState.builder()
			.memberId(11L).displayName("Main2").accountSharingType(AccountSharingType.MAIN)
			.currentSupplies(SupplyVector.EMPTY).build();
		PlayerSupplyState im = PlayerSupplyState.builder()
			.memberId(12L).displayName("Iron1").accountSharingType(AccountSharingType.IRON)
			.currentSupplies(SupplyVector.builder().add(SupplyType.SALT, 4).build()).build();

		List<DropPlanGenerator.DropTransfer> mixedDrops = generator.generatePlan(
			Arrays.asList(m1, m2, im), new HashMap<>(), RaidInvocations.DEFAULT);
		assertTrue(mixedDrops.stream().anyMatch(d ->
			"Iron1".equals(d.getFromPlayer()) && "Main2".equals(d.getToPlayer())
				&& d.getSupplyType() == SupplyType.SALT && d.getDoses() == 2),
			"Iron1 should drop 1 full Salt directly to Main2");
		assertTrue(mixedDrops.stream().noneMatch(DropPlanGenerator.DropTransfer::isShareBeforeRoom),
			"Main1 must not emit a bogus 1/2 Salt share when Iron1 already covers Main2 with a full Salt");
	}

	@Test
	void liveGimWithUnknownGroupNameDoesNotShareWithNamedGimGroup()
	{
		// Live GIM (positive memberId) whose GIM clan channel hasn't loaded yet (gimGroupName = "")
		PlayerSupplyState namedGim = PlayerSupplyState.builder()
			.memberId(10L).displayName("GimA1").accountSharingType(AccountSharingType.GIM).gimGroupName("Group Alpha")
			.currentSupplies(SupplyVector.builder().add(SupplyType.SALT, 6).build())
			.build();
		PlayerSupplyState unknownGim = PlayerSupplyState.builder()
			.memberId(20L).displayName("LoadingGim").accountSharingType(AccountSharingType.GIM).gimGroupName("")
			.currentSupplies(SupplyVector.EMPTY)
			.build();
		PlayerSupplyState main = PlayerSupplyState.builder()
			.memberId(30L).displayName("MainMate").accountSharingType(AccountSharingType.MAIN)
			.currentSupplies(SupplyVector.EMPTY)
			.build();

		assertFalse(namedGim.canDropTo(unknownGim));
		assertFalse(unknownGim.canDropTo(namedGim));
		assertTrue(unknownGim.canDropTo(main));

		List<DropPlanGenerator.DropTransfer> drops = generator.generatePlan(
			Arrays.asList(namedGim, unknownGim, main), new HashMap<>(), RaidInvocations.DEFAULT
		);
		assertTrue(drops.stream().noneMatch(d -> "LoadingGim".equals(d.getToPlayer())),
			"Live GIM with unloaded group name must not receive drops from another GIM group");
		assertTrue(drops.stream().anyMatch(d -> "MainMate".equals(d.getToPlayer()) && d.getSupplyType() == SupplyType.SALT),
			"Named GIM can still export surplus Salt to Main");
	}
}
