package com.toasupplyoptimizer.model;

import lombok.Builder;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.Value;

@Value
@Builder(toBuilder = true)
public class OptimizerPreferences
{
	@RequiredArgsConstructor
	@Getter
	public enum Preset
	{
		BALANCED("Balanced (Meta)", "Standard Power S1 when healthy; maximizes Ambrosia, Tears & Wardens Salts."),
		SAFE_LEARNER("Safe / Learner", "Extra Ambrosia, Nectar & Tears cushion; takes early Life if needed."),
		HIGH_INVO_DEHYDRATION("High-Invo / Dehy", "Maximizes Salts, Adrenaline, Tears & Scarabs for Yellow Keris."),
		SPEED_DPS("Speed / Max DPS", "Prioritizes Salts & Liquid Adrenaline with minimal healing.");

		private final String displayName;
		private final String description;

		@Override
		public String toString()
		{
			return displayName;
		}
	}

	@RequiredArgsConstructor
	@Getter
	public enum Spirit1RiskStyle
	{
		GREEDY("Greedy", 0.15, "Maximizes average Spirit #2 upside (higher Chaos/DPS variance)"),
		BALANCED("Balanced", 0.45, "Balances Spirit #2 upside against bad-roll downside"),
		SAFE("Safe", 0.80, "Protects against worst-20% Spirit #2 RNG rolls");

		private final String displayName;
		private final double riskAversion;
		private final String tooltip;

		@Override
		public String toString()
		{
			return displayName;
		}
	}

	@RequiredArgsConstructor
	@Getter
	public enum MidRaidBurnLevel
	{
		LOW("Low", 0.5),
		MEDIUM("Medium", 1.0),
		HIGH("High", 1.6);

		private final String displayName;
		private final double multiplier;

		@Override
		public String toString()
		{
			return displayName;
		}
	}

	@Builder.Default
	Preset preset = Preset.BALANCED;

	@Builder.Default
	Spirit1RiskStyle riskStyle = Spirit1RiskStyle.BALANCED;

	// Internal per-player Wardens targets (in DOSES), derived from Preset
	// Balanced target: 4 full Nectar/Brews (16 doses) + 4 full Tears/Restores (16 doses) per player
	@Builder.Default
	int minSaltDosesPerPlayer = 2;
	@Builder.Default
	int minAmbrosiaDosesPerPlayer = 2;
	@Builder.Default
	int minAdrenalineDosesPerPlayer = 0; // Nice-to-have unless Speed/Overly Draining; shouldn't block 1-Salt/2-Salt Chaos!
	@Builder.Default
	int targetBrewDosesPerPlayer = 16;
	@Builder.Default
	int targetPrayerDosesPerPlayer = 16;
	@Builder.Default
	int targetScarabDosesPerPlayer = 2;
	@Builder.Default
	int targetSilkDosesPerPlayer = 2;

	// Internal priority weights, derived from Preset
	@Builder.Default
	int saltWeight = 95;
	@Builder.Default
	int ambrosiaWeight = 95;
	@Builder.Default
	int adrenalineWeight = 18;
	@Builder.Default
	int nectarWeight = 70;
	@Builder.Default
	int tearsWeight = 80;
	@Builder.Default
	int scarabWeight = 50;
	@Builder.Default
	int silkWeight = 30;

	/**
	 * Risk aversion for Spirit #1 lookahead (0.0 = average expected value, 1.0 = worst-20% CVaR).
	 */
	@Builder.Default
	double riskAversion = 0.45;

	/**
	 * Estimated supply consumption across Paths 3 & 4 between Spirit #1 and Spirit #2.
	 */
	@Builder.Default
	MidRaidBurnLevel midRaidBurn = MidRaidBurnLevel.MEDIUM;

	/**
	 * Tie-breaker penalty for requiring item drops between teammates (breaks ties toward clean PPP/LLL
	 * without overriding real supply gains like a 2-Ambrosia Life roll).
	 */
	@Builder.Default
	double dropFrictionPenalty = 3.0;

	public static OptimizerPreferences forPreset(Preset preset)
	{
		Preset safePreset = preset == null ? Preset.BALANCED : preset;
		switch (safePreset)
		{
			case SAFE_LEARNER:
				return forPreset(safePreset, Spirit1RiskStyle.SAFE, MidRaidBurnLevel.HIGH);
			case HIGH_INVO_DEHYDRATION:
				return forPreset(safePreset, Spirit1RiskStyle.SAFE, MidRaidBurnLevel.MEDIUM);
			case SPEED_DPS:
				return forPreset(safePreset, Spirit1RiskStyle.GREEDY, MidRaidBurnLevel.LOW);
			case BALANCED:
			default:
				return forPreset(Preset.BALANCED, Spirit1RiskStyle.BALANCED, MidRaidBurnLevel.MEDIUM);
		}
	}

	public static OptimizerPreferences forPreset(
		Preset preset,
		Spirit1RiskStyle riskStyle,
		MidRaidBurnLevel midRaidBurn
	)
	{
		Preset p = preset == null ? Preset.BALANCED : preset;
		Spirit1RiskStyle rs = riskStyle == null ? Spirit1RiskStyle.BALANCED : riskStyle;
		MidRaidBurnLevel burn = midRaidBurn == null ? MidRaidBurnLevel.MEDIUM : midRaidBurn;

		OptimizerPreferencesBuilder b = OptimizerPreferences.builder()
			.preset(p)
			.riskStyle(rs)
			.riskAversion(rs.getRiskAversion())
			.midRaidBurn(burn);

		switch (p)
		{
			case SAFE_LEARNER:
				return b
					.minSaltDosesPerPlayer(2)
					.minAmbrosiaDosesPerPlayer(2)
					.minAdrenalineDosesPerPlayer(0)
					.targetBrewDosesPerPlayer(20)
					.targetPrayerDosesPerPlayer(20)
					.targetScarabDosesPerPlayer(2)
					.targetSilkDosesPerPlayer(4)
					.saltWeight(85)
					.ambrosiaWeight(100)
					.adrenalineWeight(20)
					.nectarWeight(85)
					.tearsWeight(85)
					.scarabWeight(55)
					.silkWeight(55)
					.build();

			case HIGH_INVO_DEHYDRATION:
				return b
					.minSaltDosesPerPlayer(2)
					.minAmbrosiaDosesPerPlayer(0)
					.minAdrenalineDosesPerPlayer(2)
					.targetBrewDosesPerPlayer(0)
					.targetPrayerDosesPerPlayer(14)
					.targetScarabDosesPerPlayer(4)
					.targetSilkDosesPerPlayer(2)
					.saltWeight(100)
					.ambrosiaWeight(0)
					.adrenalineWeight(85)
					.nectarWeight(0)
					.tearsWeight(90)
					.scarabWeight(85)
					.silkWeight(40)
					.build();

			case SPEED_DPS:
				return b
					.minSaltDosesPerPlayer(2)
					.minAmbrosiaDosesPerPlayer(1)
					.minAdrenalineDosesPerPlayer(2)
					.targetBrewDosesPerPlayer(4)
					.targetPrayerDosesPerPlayer(8)
					.targetScarabDosesPerPlayer(2)
					.targetSilkDosesPerPlayer(0)
					.saltWeight(100)
					.ambrosiaWeight(55)
					.adrenalineWeight(95)
					.nectarWeight(25)
					.tearsWeight(55)
					.scarabWeight(45)
					.silkWeight(15)
					.build();

			case BALANCED:
			default:
				return b.build();
		}
	}
}
