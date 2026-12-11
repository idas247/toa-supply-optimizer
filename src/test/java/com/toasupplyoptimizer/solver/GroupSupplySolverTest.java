package com.toasupplyoptimizer.solver;

import com.toasupplyoptimizer.model.AccountSharingType;
import com.toasupplyoptimizer.model.BundleType;
import com.toasupplyoptimizer.model.OptimizerPreferences;
import com.toasupplyoptimizer.model.PlayerSupplyState;
import com.toasupplyoptimizer.model.RaidInvocations;
import com.toasupplyoptimizer.model.SupplyInvocation;
import com.toasupplyoptimizer.model.SupplyType;
import com.toasupplyoptimizer.model.SupplyVector;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GroupSupplySolverTest
{
	private final GroupSupplySolver solver = new GroupSupplySolver();

	@Test
	void spirit2OptimizesMixedGroupPicksAndEmitsDropPlan()
	{
		SupplyVector stdLife = SupplyVector.builder()
			.add(SupplyType.NECTAR, 20)
			.add(SupplyType.TEARS, 20)
			.add(SupplyType.AMBROSIA, 4)
			.add(SupplyType.SCARAB, 4)
			.add(SupplyType.SILK, 4)
			.build();
		SupplyVector weakChaos = SupplyVector.builder()
			.add(SupplyType.NECTAR, 8)
			.add(SupplyType.TEARS, 4)
			.build();
		SupplyVector stdPower = SupplyVector.builder()
			.add(SupplyType.SALT, 4)
			.add(SupplyType.ADRENALINE, 2)
			.build();

		// 2-player group entering Spirit #2 with low supplies: 1 Power + 1 Life covers BOTH players
		// (4 Salt doses = 2 each, 4 Ambrosia doses = 2 each, 20 Nectar/Tears = 10 each, 2 Adren = 1 each)
		PlayerSupplyState alice = PlayerSupplyState.builder()
			.memberId(1L)
			.displayName("Alice")
			.accountSharingType(AccountSharingType.MAIN)
			.currentSupplies(SupplyVector.EMPTY)
			.spiritPass(2)
			.offeredBundles(PlayerSupplyState.bundleMap(stdLife, weakChaos, stdPower))
			.build();

		PlayerSupplyState bob = PlayerSupplyState.builder()
			.memberId(2L)
			.displayName("Bob")
			.accountSharingType(AccountSharingType.MAIN)
			.currentSupplies(SupplyVector.EMPTY)
			.spiritPass(2)
			.offeredBundles(PlayerSupplyState.bundleMap(stdLife, weakChaos, stdPower))
			.build();

		OptimizationResult res = solver.solve(
			Arrays.asList(alice, bob),
			2,
			RaidInvocations.DEFAULT,
			OptimizerPreferences.forPreset(OptimizerPreferences.Preset.BALANCED)
		);

		assertFalse(res.isEmpty());
		OptimizationResult.CandidatePlan best = res.getBestPlan();
		BundleType p1 = best.getPicksByMemberId().get(1L);
		BundleType p2 = best.getPicksByMemberId().get(2L);

		// One should take POWER and the other LIFE so they share Salts + Ambrosia + Nectar + Tears
		assertTrue((p1 == BundleType.POWER && p2 == BundleType.LIFE)
			|| (p1 == BundleType.LIFE && p2 == BundleType.POWER),
			"Expected one Power and one Life for optimal duo split, got " + p1 + " & " + p2);
		assertEquals(1.0, best.getWardensTargetHitChance(), 1e-6);
		assertFalse(best.getDropPlan().isEmpty(), "Expected drop instructions to balance Salts/Ambrosia");
	}

	@Test
	void spirit2DehydrationAndOnADietPrioritizesSaltsAdrenTearsOverUselessHeals()
	{
		SupplyVector life = SupplyVector.builder()
			.add(SupplyType.AMBROSIA, 2)
			.add(SupplyType.NECTAR, 8)
			.add(SupplyType.TEARS, 4)
			.add(SupplyType.SCARAB, 2)
			.build();
		SupplyVector chaos = SupplyVector.builder()
			.add(SupplyType.NECTAR, 12)
			.build();
		SupplyVector power = SupplyVector.builder()
			.add(SupplyType.SALT, 2)
			.add(SupplyType.ADRENALINE, 2)
			.build();

		PlayerSupplyState solo = PlayerSupplyState.builder()
			.memberId(1L)
			.displayName("Raider")
			.hasSunKeris(true)
			.currentSupplies(SupplyVector.builder().add(SupplyType.RESTORE, 16).build())
			.spiritPass(2)
			.offeredBundles(PlayerSupplyState.bundleMap(life, chaos, power))
			.build();

		RaidInvocations dehyDiet = RaidInvocations.builder()
			.supplyInvocation(SupplyInvocation.NEED_LESS_HELP)
			.dehydration(true)
			.onADiet(true)
			.overlyDraining(true)
			.raidLevel(450)
			.build();

		OptimizationResult res = solver.solve(
			Arrays.asList(solo),
			2,
			dehyDiet,
			OptimizerPreferences.forPreset(OptimizerPreferences.Preset.HIGH_INVO_DEHYDRATION)
		);

		assertEquals(BundleType.POWER, res.getRecommendedBundle(1L),
			"Under Dehydration + On a Diet with plenty of restores, Power beats Life");
	}

	@Test
	void spirit1LookaheadPrefersGodRollChaosOverStandardLife()
	{
		SupplyVector life = SupplyVector.builder()
			.add(SupplyType.NECTAR, 8)
			.add(SupplyType.TEARS, 8)
			.add(SupplyType.AMBROSIA, 2)
			.add(SupplyType.SCARAB, 2)
			.build();
		// God-roll Chaos with 2 Salts (4 doses) + Ambrosia (2) + Adrenaline (2) + Tears (8)!
		SupplyVector godChaos = SupplyVector.builder()
			.add(SupplyType.SALT, 4)
			.add(SupplyType.AMBROSIA, 2)
			.add(SupplyType.ADRENALINE, 2)
			.add(SupplyType.TEARS, 8)
			.add(SupplyType.NECTAR, 8)
			.build();
		SupplyVector power = SupplyVector.builder()
			.add(SupplyType.SALT, 2)
			.add(SupplyType.ADRENALINE, 2)
			.build();

		PlayerSupplyState alice = PlayerSupplyState.builder()
			.memberId(1L)
			.displayName("Alice")
			.accountSharingType(AccountSharingType.MAIN)
			.currentSupplies(SupplyVector.builder().add(SupplyType.BREW, 8).add(SupplyType.RESTORE, 8).build())
			.spiritPass(1)
			.offeredBundles(PlayerSupplyState.bundleMap(life, godChaos, power))
			.build();

		RaidInvocations needLess = RaidInvocations.builder()
			.supplyInvocation(SupplyInvocation.NEED_LESS_HELP)
			.raidLevel(350)
			.build();

		OptimizationResult res = solver.solve(
			Arrays.asList(alice),
			1,
			needLess,
			OptimizerPreferences.forPreset(OptimizerPreferences.Preset.BALANCED)
		);

		assertEquals(BundleType.CHAOS, res.getRecommendedBundle(1L),
			"Spirit #1 lookahead should pick a god-roll Chaos that strictly dominates Power");
		assertTrue(res.getBestPlan().getWardensTargetHitChance() > 0.70);
	}

	@Test
	void mixedMainAndIronmanIsolatesIronmanFromSharedDropPool()
	{
		SupplyVector life = SupplyVector.builder()
			.add(SupplyType.AMBROSIA, 4)
			.add(SupplyType.NECTAR, 20)
			.add(SupplyType.TEARS, 20)
			.build();
		SupplyVector chaos = SupplyVector.builder().add(SupplyType.NECTAR, 4).build();
		SupplyVector power = SupplyVector.builder()
			.add(SupplyType.SALT, 4)
			.add(SupplyType.ADRENALINE, 2)
			.build();

		// Main already has Salts, needs Life; Ironman has plenty of restores/brews and Ambrosia but ZERO Salts!
		PlayerSupplyState main = PlayerSupplyState.builder()
			.memberId(1L)
			.displayName("MainPlayer")
			.accountSharingType(AccountSharingType.MAIN)
			.currentSupplies(SupplyVector.builder().add(SupplyType.SALT, 4).add(SupplyType.ADRENALINE, 2).build())
			.spiritPass(2)
			.offeredBundles(PlayerSupplyState.bundleMap(life, chaos, power))
			.build();

		PlayerSupplyState ironman = PlayerSupplyState.builder()
			.memberId(2L)
			.displayName("IronPlayer")
			.accountSharingType(AccountSharingType.IRON)
			.currentSupplies(SupplyVector.builder()
				.add(SupplyType.AMBROSIA, 2)
				.add(SupplyType.BREW, 12)
				.add(SupplyType.RESTORE, 12)
				.build())
			.spiritPass(2)
			.offeredBundles(PlayerSupplyState.bundleMap(life, chaos, power))
			.build();

		OptimizationResult res = solver.solve(
			Arrays.asList(main, ironman),
			2,
			RaidInvocations.DEFAULT,
			OptimizerPreferences.forPreset(OptimizerPreferences.Preset.BALANCED)
		);

		assertEquals(BundleType.LIFE, res.getRecommendedBundle(1L));
		assertEquals(BundleType.POWER, res.getRecommendedBundle(2L),
			"Ironman cannot receive MainPlayer's excess Salts and must take Power");
		assertTrue(res.getBestPlan().getDropPlan().isEmpty(),
			"No drop transfers should be suggested between a Main and an Ironman");
	}

	@Test
	void respectsAlreadyClaimedTeammate()
	{
		SupplyVector life = SupplyVector.builder()
			.add(SupplyType.AMBROSIA, 4).add(SupplyType.NECTAR, 20).add(SupplyType.TEARS, 20).build();
		SupplyVector chaos = SupplyVector.builder().add(SupplyType.NECTAR, 4).build();
		SupplyVector power = SupplyVector.builder()
			.add(SupplyType.SALT, 4).add(SupplyType.ADRENALINE, 2).build();

		PlayerSupplyState aliceLockedPower = PlayerSupplyState.builder()
			.memberId(1L)
			.displayName("Alice")
			.accountSharingType(AccountSharingType.MAIN)
			.spiritPass(2)
			.offeredBundles(PlayerSupplyState.bundleMap(life, chaos, power))
			.claimedBundle(BundleType.POWER)
			.build();

		PlayerSupplyState bob = PlayerSupplyState.builder()
			.memberId(2L)
			.displayName("Bob")
			.accountSharingType(AccountSharingType.MAIN)
			.spiritPass(2)
			.offeredBundles(PlayerSupplyState.bundleMap(life, chaos, power))
			.build();

		OptimizationResult res = solver.solve(
			Arrays.asList(aliceLockedPower, bob),
			2,
			RaidInvocations.DEFAULT,
			OptimizerPreferences.forPreset(OptimizerPreferences.Preset.BALANCED)
		);

		Map<Long, BundleType> picks = res.getBestPlan().getPicksByMemberId();
		assertEquals(BundleType.POWER, picks.get(1L));
		assertEquals(BundleType.LIFE, picks.get(2L));
	}

	@Test
	void liveMisclickAlreadyInPouchRecalibratesWithoutDoubleCounting()
	{
		SupplyVector life = SupplyVector.builder()
			.add(SupplyType.AMBROSIA, 4).add(SupplyType.NECTAR, 16).add(SupplyType.TEARS, 16).build();
		SupplyVector weakChaos = SupplyVector.builder().add(SupplyType.NECTAR, 8).build();
		SupplyVector power1Salt = SupplyVector.builder().add(SupplyType.SALT, 2).add(SupplyType.ADRENALINE, 2).build();

		// Alice accidentally claimed LIFE (already seeded into her pouch -> claimedAlreadyInSupplies = true).
		// Bob must recalibrate to POWER so the duo gets Salts, and total Ambrosia must be 4 doses (not 8 double-counted!).
		PlayerSupplyState aliceMisclickedLife = PlayerSupplyState.builder()
			.memberId(1L)
			.displayName("Alice")
			.accountSharingType(AccountSharingType.MAIN)
			.currentSupplies(life)
			.spiritPass(2)
			.offeredBundles(PlayerSupplyState.bundleMap(life, weakChaos, power1Salt))
			.claimedBundle(BundleType.LIFE)
			.claimedAlreadyInSupplies(true)
			.build();

		PlayerSupplyState bob = PlayerSupplyState.builder()
			.memberId(2L)
			.displayName("Bob")
			.accountSharingType(AccountSharingType.MAIN)
			.currentSupplies(SupplyVector.EMPTY)
			.spiritPass(2)
			.offeredBundles(PlayerSupplyState.bundleMap(life, weakChaos, power1Salt))
			.build();

		OptimizationResult res = solver.solve(
			Arrays.asList(aliceMisclickedLife, bob),
			2,
			RaidInvocations.DEFAULT,
			OptimizerPreferences.forPreset(OptimizerPreferences.Preset.BALANCED)
		);

		OptimizationResult.CandidatePlan best = res.getBestPlan();
		assertEquals(BundleType.LIFE, best.getPicksByMemberId().get(1L));
		assertEquals(BundleType.POWER, best.getPicksByMemberId().get(2L));
		assertEquals(4, best.getExpectedFinalSupplies().get(SupplyType.AMBROSIA),
			"Alice's claimed Life bundle must not be double-counted when already in currentSupplies");
		assertEquals(2, best.getExpectedFinalSupplies().get(SupplyType.SALT));
	}

	@Test
	void spirit1TakesTwoAmbrosiaLifeWhenSaltsAreSufficientButProtectsSaltsWhenShort()
	{
		RaidInvocations inv425 = RaidInvocations.builder()
			.raidLevel(425)
			.supplyInvocation(SupplyInvocation.NEED_SOME_HELP)
			.onADiet(true)
			.detectedFromBoard(true)
			.build();
		OptimizerPreferences prefs = OptimizerPreferences.forPreset(OptimizerPreferences.Preset.BALANCED);

		SupplyVector healthy = SupplyVector.builder().add(SupplyType.BREW, 12).add(SupplyType.RESTORE, 12).build();
		SupplyVector life2Amb = SupplyVector.builder()
			.add(SupplyType.AMBROSIA, 4).add(SupplyType.NECTAR, 16).add(SupplyType.TEARS, 16).add(SupplyType.SCARAB, 6).build();
		SupplyVector life1Amb = SupplyVector.builder()
			.add(SupplyType.AMBROSIA, 2).add(SupplyType.NECTAR, 12).add(SupplyType.TEARS, 12).add(SupplyType.SCARAB, 4).build();
		SupplyVector power2Salt = SupplyVector.builder().add(SupplyType.SALT, 4).add(SupplyType.ADRENALINE, 2).build();
		SupplyVector power1Salt = SupplyVector.builder().add(SupplyType.SALT, 2).add(SupplyType.ADRENALINE, 2).build();
		SupplyVector weakChaos = SupplyVector.builder().add(SupplyType.NECTAR, 8).add(SupplyType.TEARS, 4).build();

		// Case A: Bob has 2-Ambrosia Life, AND Alice (2 Salt) + Carol (1 Salt) cover 3 full Salts -> take Bob's 2-Amb Life!
		PlayerSupplyState aliceA = PlayerSupplyState.builder()
			.memberId(1L).displayName("Alice").accountSharingType(AccountSharingType.MAIN).currentSupplies(healthy).spiritPass(1)
			.offeredBundles(PlayerSupplyState.bundleMap(life1Amb, weakChaos, power2Salt)).build();
		PlayerSupplyState bobA = PlayerSupplyState.builder()
			.memberId(2L).displayName("Bob").accountSharingType(AccountSharingType.MAIN).currentSupplies(healthy).spiritPass(1)
			.offeredBundles(PlayerSupplyState.bundleMap(life2Amb, weakChaos, power1Salt)).build();
		PlayerSupplyState carolA = PlayerSupplyState.builder()
			.memberId(3L).displayName("Carol").accountSharingType(AccountSharingType.MAIN).currentSupplies(healthy).spiritPass(1)
			.offeredBundles(PlayerSupplyState.bundleMap(life1Amb, weakChaos, power1Salt)).build();

		OptimizationResult resA = solver.solve(Arrays.asList(aliceA, bobA, carolA), 1, inv425, prefs);
		assertEquals(BundleType.POWER, resA.getRecommendedBundle(1L));
		assertEquals(BundleType.LIFE, resA.getRecommendedBundle(2L),
			"Should grab Bob's 2-Ambrosia Life when Alice + Carol still provide sufficient Salts (3 vials)");
		assertEquals(BundleType.POWER, resA.getRecommendedBundle(3L));

		// Case B: Alice has BOTH the 2-Ambrosia Life AND the only 2-Salt Power (Bob & Carol only have 1-Salt Power = 2 vials total)
		// Taking Alice's Life would leave only 2 full Salts for 3 players -> Alice must take Power to secure Salts!
		PlayerSupplyState aliceB = PlayerSupplyState.builder()
			.memberId(1L).displayName("Alice").accountSharingType(AccountSharingType.MAIN).currentSupplies(healthy).spiritPass(1)
			.offeredBundles(PlayerSupplyState.bundleMap(life2Amb, weakChaos, power2Salt)).build();
		PlayerSupplyState bobB = PlayerSupplyState.builder()
			.memberId(2L).displayName("Bob").accountSharingType(AccountSharingType.MAIN).currentSupplies(healthy).spiritPass(1)
			.offeredBundles(PlayerSupplyState.bundleMap(life1Amb, weakChaos, power1Salt)).build();
		PlayerSupplyState carolB = PlayerSupplyState.builder()
			.memberId(3L).displayName("Carol").accountSharingType(AccountSharingType.MAIN).currentSupplies(healthy).spiritPass(1)
			.offeredBundles(PlayerSupplyState.bundleMap(life1Amb, weakChaos, power1Salt)).build();

		OptimizationResult resB = solver.solve(Arrays.asList(aliceB, bobB, carolB), 1, inv425, prefs);
		assertEquals(BundleType.POWER, resB.getRecommendedBundle(1L),
			"When Alice holds the only 2-Salt Power, Alice must take Power rather than starving the team on Salts");
	}

	@Test
	void eightPlayerRaidSolvesQuicklyForBothSpirit1AndSpirit2()
	{
		SupplyVector life = SupplyVector.builder()
			.add(SupplyType.NECTAR, 16).add(SupplyType.TEARS, 16).add(SupplyType.AMBROSIA, 2).add(SupplyType.SCARAB, 2).build();
		SupplyVector chaos = SupplyVector.builder()
			.add(SupplyType.NECTAR, 8).add(SupplyType.TEARS, 8).add(SupplyType.SALT, 2).build();
		SupplyVector power = SupplyVector.builder()
			.add(SupplyType.SALT, 4).add(SupplyType.ADRENALINE, 2).build();

		List<PlayerSupplyState> raid8 = new ArrayList<>();
		for (int i = 1; i <= 8; i++)
		{
			raid8.add(PlayerSupplyState.builder()
				.memberId(i)
				.displayName("Raider" + i)
				.accountSharingType(AccountSharingType.MAIN)
				.currentSupplies(SupplyVector.builder().add(SupplyType.BREW, 4).add(SupplyType.RESTORE, 8).build())
				.spiritPass(1)
				.offeredBundles(PlayerSupplyState.bundleMap(life, chaos, power))
				.build());
		}

		OptimizationResult s1 = solver.solve(
			raid8, 1, RaidInvocations.DEFAULT, OptimizerPreferences.forPreset(OptimizerPreferences.Preset.BALANCED)
		);
		assertNotNull(s1.getBestPlan());
		assertEquals(8, s1.getBestPlan().getPicksByMemberId().size());
		assertTrue(s1.getSolveTimeMs() < 1500, "8-man Spirit #1 lookahead took too long: " + s1.getSolveTimeMs() + "ms");

		List<PlayerSupplyState> raid8Pass2 = new ArrayList<>();
		for (PlayerSupplyState p : raid8)
		{
			raid8Pass2.add(p.toBuilder().spiritPass(2).build());
		}
		OptimizationResult s2 = solver.solve(
			raid8Pass2, 2, RaidInvocations.DEFAULT, OptimizerPreferences.forPreset(OptimizerPreferences.Preset.BALANCED)
		);
		assertNotNull(s2.getBestPlan());
		assertTrue(s2.getSolveTimeMs() < 500, "8-man Spirit #2 exact solve took too long: " + s2.getSolveTimeMs() + "ms");
	}

	@Test
	void ironmanSurplusSaltCoversMainWhileMainCannotCoverGim()
	{
		SupplyVector bigLife = SupplyVector.builder()
			.add(SupplyType.AMBROSIA, 4).add(SupplyType.NECTAR, 16).add(SupplyType.TEARS, 16).build();
		SupplyVector weakChaos = SupplyVector.builder()
			.add(SupplyType.NECTAR, 4).add(SupplyType.TEARS, 4).build();
		SupplyVector twoSaltPower = SupplyVector.builder()
			.add(SupplyType.SALT, 4).add(SupplyType.ADRENALINE, 2).build();
		SupplyVector oneSaltPower = SupplyVector.builder()
			.add(SupplyType.SALT, 2).add(SupplyType.ADRENALINE, 2).build();

		// Scenario A (Main + IM): Main has 0 Salts and a 2-Ambrosia Life (only 1-Salt Power);
		// Ironman has 2-Salt Power and already has Ambrosia/brews/restores.
		// Ironman taking Power drops 1 surplus Salt -> Main so Main can grab 2-Ambrosia Life!
		PlayerSupplyState mainA = PlayerSupplyState.builder()
			.memberId(1L).displayName("MainA").accountSharingType(AccountSharingType.MAIN)
			.currentSupplies(SupplyVector.builder().add(SupplyType.BREW, 4).add(SupplyType.RESTORE, 8).build())
			.spiritPass(2)
			.offeredBundles(PlayerSupplyState.bundleMap(bigLife, weakChaos, oneSaltPower))
			.build();
		PlayerSupplyState ironA = PlayerSupplyState.builder()
			.memberId(2L).displayName("IronA").accountSharingType(AccountSharingType.IRON)
			.currentSupplies(SupplyVector.builder()
				.add(SupplyType.AMBROSIA, 2).add(SupplyType.BREW, 12).add(SupplyType.RESTORE, 12).build())
			.spiritPass(2)
			.offeredBundles(PlayerSupplyState.bundleMap(bigLife, weakChaos, twoSaltPower))
			.build();

		OptimizationResult resA = solver.solve(
			Arrays.asList(mainA, ironA), 2, RaidInvocations.DEFAULT,
			OptimizerPreferences.forPreset(OptimizerPreferences.Preset.BALANCED)
		);
		assertEquals(BundleType.LIFE, resA.getRecommendedBundle(1L),
			"Main should grab 2-Ambrosia Life because Ironman's 2-Salt Power covers Main's Salt via directed drop");
		assertEquals(BundleType.POWER, resA.getRecommendedBundle(2L));
		assertTrue(resA.getBestPlan().getDropPlan().stream().anyMatch(d ->
			"IronA".equals(d.getFromPlayer()) && "MainA".equals(d.getToPlayer()) && d.getSupplyType() == SupplyType.SALT),
			"Ironman should drop 1 surplus Salt to Main");

		// Scenario B (Main + GIM): Main already has 2 Salts (4 doses); GIM has 0 Salts (with Ambrosia/brews/restores).
		// Main CANNOT drop Salt to GIM, so GIM MUST take Power for Salt and ZERO drops go to GIM!
		PlayerSupplyState mainB = PlayerSupplyState.builder()
			.memberId(1L).displayName("MainB").accountSharingType(AccountSharingType.MAIN)
			.currentSupplies(SupplyVector.builder().add(SupplyType.SALT, 4).add(SupplyType.ADRENALINE, 2).build())
			.spiritPass(2)
			.offeredBundles(PlayerSupplyState.bundleMap(bigLife, weakChaos, twoSaltPower))
			.build();
		PlayerSupplyState gimB = PlayerSupplyState.builder()
			.memberId(2L).displayName("GimB").accountSharingType(AccountSharingType.GIM).gimGroupName("Group Alpha")
			.currentSupplies(SupplyVector.builder()
				.add(SupplyType.AMBROSIA, 2).add(SupplyType.BREW, 12).add(SupplyType.RESTORE, 12).build())
			.spiritPass(2)
			.offeredBundles(PlayerSupplyState.bundleMap(bigLife, weakChaos, twoSaltPower))
			.build();

		OptimizationResult resB = solver.solve(
			Arrays.asList(mainB, gimB), 2, RaidInvocations.DEFAULT,
			OptimizerPreferences.forPreset(OptimizerPreferences.Preset.BALANCED)
		);
		assertEquals(BundleType.LIFE, resB.getRecommendedBundle(1L));
		assertEquals(BundleType.POWER, resB.getRecommendedBundle(2L),
			"GIM cannot receive Main's Salts and must take Power");
		assertTrue(resB.getBestPlan().getDropPlan().stream().noneMatch(d -> "GimB".equals(d.getToPlayer())),
			"Main must NEVER drop supplies to a GIM");
	}

	@Test
	void staleSpirit1ClaimDoesNotLeakIntoSpirit2Solve()
	{
		SupplyVector life = SupplyVector.builder()
			.add(SupplyType.AMBROSIA, 4).add(SupplyType.NECTAR, 16).add(SupplyType.TEARS, 16).build();
		SupplyVector power = SupplyVector.builder()
			.add(SupplyType.SALT, 4).add(SupplyType.ADRENALINE, 2).build();

		PlayerSupplyState aliceS2 = PlayerSupplyState.builder()
			.memberId(1L).displayName("Alice").accountSharingType(AccountSharingType.MAIN)
			.spiritPass(2)
			.offeredBundles(PlayerSupplyState.bundleMap(life, SupplyVector.EMPTY, power))
			.build();
		// Bob still has a stale Spirit #1 claimedBundle = POWER and has NOT scanned Spirit #2 yet
		PlayerSupplyState bobStaleS1 = PlayerSupplyState.builder()
			.memberId(2L).displayName("Bob").accountSharingType(AccountSharingType.MAIN)
			.spiritPass(1)
			.offeredBundles(PlayerSupplyState.bundleMap(life, SupplyVector.EMPTY, power))
			.claimedBundle(BundleType.POWER)
			.build();

		OptimizationResult res = solver.solve(
			Arrays.asList(aliceS2, bobStaleS1), 2, RaidInvocations.DEFAULT,
			OptimizerPreferences.forPreset(OptimizerPreferences.Preset.BALANCED)
		);
		assertEquals(1, res.getScannedCount(), "Stale Spirit #1 claim must not count as scanned for Spirit #2");
		assertEquals(2, res.getTotalPartyCount());
	}

	@Test
	void shuffledInputOrderProducesIdenticalPicksAndDropPlanAcrossClients()
	{
		// Tied supplies & identical offers across 3 players (A=4 Salt, D=4 Salt, B=0 Salt)
		SupplyVector life = SupplyVector.builder()
			.add(SupplyType.AMBROSIA, 4).add(SupplyType.NECTAR, 16).add(SupplyType.TEARS, 16).build();
		SupplyVector chaos = SupplyVector.builder().add(SupplyType.NECTAR, 8).build();
		SupplyVector power = SupplyVector.builder().add(SupplyType.SALT, 4).add(SupplyType.ADRENALINE, 2).build();

		PlayerSupplyState a = PlayerSupplyState.builder()
			.memberId(100L).displayName("Alpha").accountSharingType(AccountSharingType.MAIN)
			.currentSupplies(SupplyVector.builder().add(SupplyType.SALT, 4).build())
			.spiritPass(2).offeredBundles(PlayerSupplyState.bundleMap(life, chaos, power)).build();
		PlayerSupplyState b = PlayerSupplyState.builder()
			.memberId(200L).displayName("Bravo").accountSharingType(AccountSharingType.MAIN)
			.currentSupplies(SupplyVector.EMPTY)
			.spiritPass(2).offeredBundles(PlayerSupplyState.bundleMap(life, chaos, power)).build();
		PlayerSupplyState d = PlayerSupplyState.builder()
			.memberId(300L).displayName("Delta").accountSharingType(AccountSharingType.MAIN)
			.currentSupplies(SupplyVector.builder().add(SupplyType.SALT, 4).build())
			.spiritPass(2).offeredBundles(PlayerSupplyState.bundleMap(life, chaos, power)).build();

		OptimizerPreferences prefs = OptimizerPreferences.forPreset(OptimizerPreferences.Preset.BALANCED);
		OptimizationResult r1 = solver.solve(Arrays.asList(a, b, d), 2, RaidInvocations.DEFAULT, prefs);
		OptimizationResult r2 = solver.solve(Arrays.asList(d, a, b), 2, RaidInvocations.DEFAULT, prefs);
		OptimizationResult r3 = solver.solve(Arrays.asList(b, d, a), 2, RaidInvocations.DEFAULT, prefs);

		assertEquals(r1.getBestPlan().getPicksByMemberId(), r2.getBestPlan().getPicksByMemberId(),
			"Different client input orderings must compute identical bundle picks");
		assertEquals(r1.getBestPlan().getPicksByMemberId(), r3.getBestPlan().getPicksByMemberId());
		assertEquals(r1.getBestPlan().getDropPlan(), r2.getBestPlan().getDropPlan(),
			"Different client input orderings must compute identical drop plans");
		assertEquals(r1.getBestPlan().getDropPlan(), r3.getBestPlan().getDropPlan());

		// Also verify Spirit #1 lookahead is invariant to input ordering
		PlayerSupplyState a1 = a.toBuilder().spiritPass(1).build();
		PlayerSupplyState b1 = b.toBuilder().spiritPass(1).build();
		PlayerSupplyState d1 = d.toBuilder().spiritPass(1).build();
		OptimizationResult s1A = solver.solve(Arrays.asList(a1, b1, d1), 1, RaidInvocations.DEFAULT, prefs);
		OptimizationResult s1B = solver.solve(Arrays.asList(d1, b1, a1), 1, RaidInvocations.DEFAULT, prefs);
		assertEquals(s1A.getBestPlan().getPicksByMemberId(), s1B.getBestPlan().getPicksByMemberId(),
			"Spirit #1 lookahead must be invariant to input player order");
		assertEquals(s1A.getBestPlan().getDropPlan(), s1B.getBestPlan().getDropPlan());
	}

	@Test
	void excludesUnsyncedPlaceholderTeammatesUntilInventoryArrives()
	{
		SupplyVector power = SupplyVector.builder().add(SupplyType.SALT, 4).build();
		PlayerSupplyState synced = PlayerSupplyState.builder()
			.memberId(1L).displayName("Synced").accountSharingType(AccountSharingType.MAIN)
			.inventorySynced(true).spiritPass(2)
			.offeredBundles(PlayerSupplyState.bundleMap(SupplyVector.EMPTY, SupplyVector.EMPTY, power)).build();
		PlayerSupplyState unsynced = PlayerSupplyState.builder()
			.memberId(2L).displayName("UnsyncedIron").accountSharingType(AccountSharingType.IRON)
			.inventorySynced(false).spiritPass(2)
			.offeredBundles(PlayerSupplyState.bundleMap(SupplyVector.EMPTY, SupplyVector.EMPTY, power)).build();

		OptimizationResult res = solver.solve(
			Arrays.asList(synced, unsynced), 2, RaidInvocations.DEFAULT,
			OptimizerPreferences.forPreset(OptimizerPreferences.Preset.BALANCED)
		);
		assertEquals(1, res.getScannedCount(), "Unsynced teammate must not enter solve before inventory arrives");
	}
}
