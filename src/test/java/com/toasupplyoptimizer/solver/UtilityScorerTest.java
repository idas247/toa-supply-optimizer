package com.toasupplyoptimizer.solver;

import com.toasupplyoptimizer.model.OptimizerPreferences;
import com.toasupplyoptimizer.model.PlayerSupplyState;
import com.toasupplyoptimizer.model.RaidInvocations;
import com.toasupplyoptimizer.model.SupplyType;
import com.toasupplyoptimizer.model.SupplyVector;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UtilityScorerTest
{
	private final UtilityScorer scorer = new UtilityScorer();

	@Test
	void dehydrationZeroesOutAmbrosiaAndNectarValue()
	{
		List<PlayerSupplyState> group = Collections.singletonList(
			PlayerSupplyState.builder().memberId(1L).displayName("Alice").build()
		);
		RaidInvocations dehy = RaidInvocations.DEFAULT.toBuilder().dehydration(true).build();
		OptimizerPreferences prefs = OptimizerPreferences.forPreset(OptimizerPreferences.Preset.BALANCED);

		SupplyVector base = SupplyVector.builder()
			.add(SupplyType.SALT, 2)
			.add(SupplyType.TEARS, 12)
			.add(SupplyType.ADRENALINE, 2)
			.build();
		SupplyVector withUnusableHeals = base
			.add(SupplyVector.builder().add(SupplyType.AMBROSIA, 4).add(SupplyType.NECTAR, 20).build());

		double baseScore = scorer.scoreWardensPool(base, group, dehy, prefs);
		double healScore = scorer.scoreWardensPool(withUnusableHeals, group, dehy, prefs);
		assertEquals(baseScore, healScore, 1e-6, "Ambrosia and Nectar must add zero score under Dehydration");
	}

	@Test
	void onADietZeroesOutSilkValue()
	{
		List<PlayerSupplyState> group = Collections.singletonList(
			PlayerSupplyState.builder().memberId(1L).displayName("Alice").build()
		);
		RaidInvocations diet = RaidInvocations.DEFAULT.toBuilder().onADiet(true).build();
		OptimizerPreferences prefs = OptimizerPreferences.forPreset(OptimizerPreferences.Preset.BALANCED);

		SupplyVector base = SupplyVector.builder().add(SupplyType.SALT, 2).build();
		SupplyVector withSilk = base.add(SupplyVector.builder().add(SupplyType.SILK, 6).build());

		assertEquals(
			scorer.scoreWardensPool(base, group, diet, prefs),
			scorer.scoreWardensPool(withSilk, group, diet, prefs),
			1e-6
		);
	}

	@Test
	void overlyDrainingBoostsLiquidAdrenalineMarginalValue()
	{
		List<PlayerSupplyState> group = Collections.singletonList(
			PlayerSupplyState.builder().memberId(1L).displayName("Alice").build()
		);
		OptimizerPreferences prefs = OptimizerPreferences.forPreset(OptimizerPreferences.Preset.BALANCED);
		RaidInvocations normal = RaidInvocations.DEFAULT;
		RaidInvocations draining = RaidInvocations.DEFAULT.toBuilder().overlyDraining(true).build();

		SupplyVector noAdren = SupplyVector.builder().add(SupplyType.SALT, 2).add(SupplyType.TEARS, 12).build();
		SupplyVector withAdren = noAdren.add(SupplyVector.builder().add(SupplyType.ADRENALINE, 2).build());

		double normalGain = scorer.scoreWardensPool(withAdren, group, normal, prefs)
			- scorer.scoreWardensPool(noAdren, group, normal, prefs);
		double drainingGain = scorer.scoreWardensPool(withAdren, group, draining, prefs)
			- scorer.scoreWardensPool(noAdren, group, draining, prefs);

		assertTrue(drainingGain > normalGain, "Overly Draining should increase marginal value of Liquid Adrenaline");
	}

	@Test
	void raidLevelSustainScaleRampsSmoothlyThrough600()
	{
		double s150 = scorer.raidLevelSustainScale(RaidInvocations.DEFAULT.toBuilder().raidLevel(150).build());
		double s300 = scorer.raidLevelSustainScale(RaidInvocations.DEFAULT.toBuilder().raidLevel(300).build());
		double s450 = scorer.raidLevelSustainScale(RaidInvocations.DEFAULT.toBuilder().raidLevel(450).build());
		double s500 = scorer.raidLevelSustainScale(RaidInvocations.DEFAULT.toBuilder().raidLevel(500).build());
		double s600 = scorer.raidLevelSustainScale(RaidInvocations.DEFAULT.toBuilder().raidLevel(600).build());

		assertEquals(1.0, s300, 1e-6);
		assertTrue(s150 < s300 && s300 < s450 && s450 < s500 && s500 < s600,
			"Sustain scaling should increase smoothly from 150 through 600 RL");
	}
}
