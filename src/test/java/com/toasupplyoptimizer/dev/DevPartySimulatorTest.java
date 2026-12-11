package com.toasupplyoptimizer.dev;

import com.toasupplyoptimizer.model.AccountSharingType;
import com.toasupplyoptimizer.model.BundleType;
import com.toasupplyoptimizer.model.OptimizerPreferences;
import com.toasupplyoptimizer.model.PlayerSupplyState;
import com.toasupplyoptimizer.model.RaidInvocations;
import com.toasupplyoptimizer.model.SupplyType;
import com.toasupplyoptimizer.model.SupplyVector;
import com.toasupplyoptimizer.party.PartySupplyCoordinator;
import com.toasupplyoptimizer.solver.GroupSupplySolver;
import com.toasupplyoptimizer.solver.OptimizationResult;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DevPartySimulatorTest
{
	private final DevPartySimulator simulator = new DevPartySimulator();
	private final GroupSupplySolver solver = new GroupSupplySolver();

	@Test
	void allDevScenariosProduceValidOptimizationResults()
	{
		for (DevPartySimulator.ScenarioPreset preset : DevPartySimulator.ScenarioPreset.values())
		{
			DevPartySimulator.SimulatedRaid sim = simulator.buildScenario(preset);
			OptimizationResult res = solver.solve(
				sim.getMembers(),
				sim.getSpiritPass(),
				sim.getInvocations(),
				OptimizerPreferences.forPreset(OptimizerPreferences.Preset.BALANCED)
			);
			assertNotNull(res.getBestPlan(), "Preset should produce a recommendation: " + preset);
			assertFalse(res.isEmpty());
		}

		DevPartySimulator.SimulatedRaid partial = simulator.buildScenario(DevPartySimulator.ScenarioPreset.TWO_MAN_WAITING);
		OptimizationResult partialRes = solver.solve(
			partial.getMembers(),
			partial.getSpiritPass(),
			partial.getInvocations(),
			OptimizerPreferences.forPreset(OptimizerPreferences.Preset.BALANCED)
		);
		assertEquals(1, partialRes.getScannedCount());
		assertEquals(2, partialRes.getTotalPartyCount());
	}

	@Test
	void randomGroupAndSpirit1ToSpirit2ProgressionWorkEndToEnd()
	{
		OptimizerPreferences prefs = OptimizerPreferences.forPreset(OptimizerPreferences.Preset.BALANCED);
		DevPartySimulator.SimulatedRaid s1 = simulator.buildRandomGroup(5, 1, RaidInvocations.DEFAULT);
		assertEquals(5, s1.getMembers().size());
		assertEquals(1, s1.getSpiritPass());

		OptimizationResult res1 = solver.solve(s1.getMembers(), 1, s1.getInvocations(), prefs);
		assertFalse(res1.isEmpty());

		DevPartySimulator.SimulatedRaid s2 = simulator.advanceToSpirit2(
			s1.getMembers(),
			res1.getBestPlan().getPicksByMemberId(),
			s1.getInvocations(),
			prefs
		);
		assertEquals(2, s2.getSpiritPass());
		assertEquals(5, s2.getMembers().size());
		assertTrue(s2.getMembers().stream().allMatch(m -> m.hasScannedSpirit(2)));
		assertTrue(s2.getMembers().stream().allMatch(m -> m.getClaimedBundle() == null));
	}

	@Test
	void memberWhatIfLockAndWaitingActionsUpdateStateCorrectly()
	{
		DevPartySimulator.SimulatedRaid sim = simulator.buildScenario(DevPartySimulator.ScenarioPreset.FOUR_MAN_SPIRIT1);
		long targetId = sim.getMembers().get(1).getMemberId();

		List<PlayerSupplyState> locked = simulator.applyMemberAction(
			sim.getMembers(), targetId, DevPartySimulator.SimMemberAction.LOCK_POWER, 1, sim.getInvocations()
		);
		assertEquals(BundleType.POWER, locked.get(1).getClaimedBundle());

		List<PlayerSupplyState> waiting = simulator.applyMemberAction(
			locked, targetId, DevPartySimulator.SimMemberAction.WAITING, 1, sim.getInvocations()
		);
		assertFalse(waiting.get(1).hasScannedSpirit(1));
		assertNull(waiting.get(1).getClaimedBundle());

		List<PlayerSupplyState> restored = simulator.applyMemberAction(
			waiting, targetId, DevPartySimulator.SimMemberAction.AUTO, 1, sim.getInvocations()
		);
		assertTrue(restored.get(1).hasScannedSpirit(1));
		assertNull(restored.get(1).getClaimedBundle());
	}

	@Test
	void manualTeammatesMergeWithSoloLocalPlayerInPartyCoordinator()
	{
		PartySupplyCoordinator coordinator = new PartySupplyCoordinator(null);
		coordinator.updateLocalInventory("LocalRaider", AccountSharingType.MAIN, "", true,
			SupplyVector.builder().add(SupplyType.RESTORE, 12).build(), false);

		PlayerSupplyState friend = PlayerSupplyState.builder()
			.displayName("DiscordBuddy")
			.accountSharingType(AccountSharingType.MAIN)
			.currentSupplies(SupplyVector.builder().add(SupplyType.BREW, 8).build())
			.spiritPass(1)
			.offeredBundles(PlayerSupplyState.bundleMap(
				SupplyVector.builder().add(SupplyType.AMBROSIA, 2).add(SupplyType.NECTAR, 16).build(),
				SupplyVector.builder().add(SupplyType.SALT, 2).add(SupplyType.TEARS, 8).build(),
				SupplyVector.builder().add(SupplyType.SALT, 4).add(SupplyType.ADRENALINE, 2).build()
			))
			.build();

		coordinator.upsertManualMember(friend);
		List<PlayerSupplyState> ordered = coordinator.getOrderedMembers();
		assertEquals(2, ordered.size());
		assertEquals("LocalRaider", ordered.get(0).getDisplayName());
		assertEquals("DiscordBuddy", ordered.get(1).getDisplayName());
		assertTrue(coordinator.isManualMember(ordered.get(1).getMemberId()));

		coordinator.removeManualMember(ordered.get(1).getMemberId());
		assertEquals(1, coordinator.getOrderedMembers().size());
	}

	@Test
	void buildFromCurrentPartyPreservesLiveMembersAndRollsSpirit1Offers()
	{
		PlayerSupplyState you = PlayerSupplyState.builder()
			.memberId(10L).displayName("RaiderA").accountSharingType(AccountSharingType.GIM).gimGroupName("Group Alpha").hasSunKeris(true)
			.currentSupplies(SupplyVector.builder().add(SupplyType.BREW, 8).add(SupplyType.RESTORE, 24).build())
			.build();
		PlayerSupplyState friend = PlayerSupplyState.builder()
			.memberId(20L).displayName("IronFriend").accountSharingType(AccountSharingType.IRON).hasSunKeris(false)
			.currentSupplies(SupplyVector.EMPTY)
			.build();

		RaidInvocations boardInvos = RaidInvocations.builder()
			.raidLevel(450).supplyInvocation(com.toasupplyoptimizer.model.SupplyInvocation.NEED_LESS_HELP)
			.onADiet(true).overlyDraining(true).detectedFromBoard(true).build();

		DevPartySimulator.SimulatedRaid dryRun = simulator.buildFromCurrentParty(java.util.Arrays.asList(you, friend), boardInvos);
		assertEquals(1, dryRun.getSpiritPass());
		assertEquals(2, dryRun.getMembers().size());
		assertEquals("RaiderA", dryRun.getMembers().get(0).getDisplayName());
		assertEquals(AccountSharingType.GIM, dryRun.getMembers().get(0).getEffectiveAccountType());
		assertEquals("Group Alpha", dryRun.getMembers().get(0).getGimGroupName());
		assertTrue(dryRun.getMembers().get(0).isHasSunKeris());
		assertEquals(24, dryRun.getMembers().get(0).getCurrentSupplies().get(SupplyType.RESTORE));
		assertEquals("IronFriend", dryRun.getMembers().get(1).getDisplayName());
		assertTrue(dryRun.getMembers().get(1).isIronman());
		assertTrue(dryRun.getMembers().stream().allMatch(m -> m.hasScannedSpirit(1)));
	}
}
