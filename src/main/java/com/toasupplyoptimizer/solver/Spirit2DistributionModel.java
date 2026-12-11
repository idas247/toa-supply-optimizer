package com.toasupplyoptimizer.solver;

import com.toasupplyoptimizer.model.BundleType;
import com.toasupplyoptimizer.model.PlayerSupplyState;
import com.toasupplyoptimizer.model.RaidInvocations;
import com.toasupplyoptimizer.model.SupplyInvocation;
import com.toasupplyoptimizer.model.SupplyType;
import com.toasupplyoptimizer.model.SupplyVector;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;

/**
 * Calibrated empirical OSRS Helpful Spirit bundle distribution model for Spirit #2 lookahead.
 *
 * <p>All probabilities and item ranges are isolated here so they can be easily refined
 * as additional real-raid Helpful Spirit roll logs are collected.</p>
 */
public class Spirit2DistributionModel
{
	public static final long DEFAULT_SEED = 0x70A5_5912L;

	/**
	 * Represents one sampled Spirit #2 scenario: for each player index, the 3 offered bundles.
	 */
	public static final class Scenario
	{
		private final List<Map<BundleType, SupplyVector>> playerOffers;

		public Scenario(List<Map<BundleType, SupplyVector>> playerOffers)
		{
			this.playerOffers = playerOffers;
		}

		public Map<BundleType, SupplyVector> getOfferForPlayer(int playerIndex)
		{
			return playerOffers.get(playerIndex);
		}

		public int playerCount()
		{
			return playerOffers.size();
		}
	}

	/**
	 * Generates deterministic-seed Monte Carlo Spirit #2 scenarios for a group of players.
	 */
	public List<Scenario> generateScenarios(
		RaidInvocations invocations,
		int playerCount,
		int scenarioCount,
		long seed
	)
	{
		SplittableRandom rng = new SplittableRandom(seed ^ (invocations.toBitmask() * 31L) ^ playerCount);
		List<Scenario> scenarios = new ArrayList<>(scenarioCount);

		for (int s = 0; s < scenarioCount; s++)
		{
			List<Map<BundleType, SupplyVector>> offers = new ArrayList<>(playerCount);
			for (int p = 0; p < playerCount; p++)
			{
				Map<BundleType, SupplyVector> bundleMap = new EnumMap<>(BundleType.class);
				bundleMap.put(BundleType.LIFE, sampleLife(invocations, rng));
				bundleMap.put(BundleType.CHAOS, sampleChaos(invocations, rng));
				bundleMap.put(BundleType.POWER, samplePower(invocations, rng));
				offers.add(bundleMap);
			}
			scenarios.add(new Scenario(offers));
		}
		return scenarios;
	}

	/**
	 * Deterministic expected-value average bundle for fast pre-screening / upper-bound ranking.
	 */
	public Map<BundleType, SupplyVector> expectedOffer(RaidInvocations invocations)
	{
		SupplyInvocation sup = invocations.getSupplyInvocation();
		boolean onADiet = invocations.isOnADiet();

		Map<BundleType, SupplyVector> map = new EnumMap<>(BundleType.class);
		map.put(BundleType.POWER, expectedPower(sup));
		map.put(BundleType.LIFE, expectedLife(sup, onADiet));
		map.put(BundleType.CHAOS, expectedChaos(sup));
		return map;
	}

	private SupplyVector samplePower(RaidInvocations invocations, SplittableRandom rng)
	{
		SupplyInvocation sup = invocations.getSupplyInvocation();
		int saltDoses;
		int adrenDoses;

		switch (sup)
		{
			case NO_HELP_NEEDED:
				// 10% supplies: 1 Salt (2-dose, occasionally 1-dose) + 1 Adrenaline (1- or 2-dose)
				saltDoses = rng.nextDouble() < 0.80 ? 2 : 1;
				adrenDoses = rng.nextDouble() < 0.55 ? 2 : 1;
				break;
			case NEED_LESS_HELP:
				// 33% supplies: 1 Salt (2-dose) + 1 Adrenaline (2-dose)
				saltDoses = 2;
				adrenDoses = 2;
				break;
			case NEED_SOME_HELP:
				// 66% supplies: 1-2 Salts (2 or 4 doses) + 1 Adrenaline (2-dose)
				saltDoses = rng.nextDouble() < 0.45 ? 4 : 2;
				adrenDoses = 2;
				break;
			case NONE:
			default:
				// 100% supplies: 2 Salts (4 doses) + 1 Adrenaline (2 doses)
				saltDoses = 4;
				adrenDoses = 2;
				break;
		}

		return SupplyVector.builder()
			.add(SupplyType.SALT, saltDoses)
			.add(SupplyType.ADRENALINE, adrenDoses)
			.build();
	}

	private SupplyVector sampleLife(RaidInvocations invocations, SplittableRandom rng)
	{
		SupplyInvocation sup = invocations.getSupplyInvocation();
		boolean onADiet = invocations.isOnADiet();

		int nectarVials;
		int tearsVials;
		int silkVials;
		int scarabVials;
		int ambrosiaDoses;

		switch (sup)
		{
			case NO_HELP_NEEDED:
				// 10% supplies: 1-dose Ambrosia, reduced Nectar/Tears/Scarab/Silk
				nectarVials = rng.nextDouble() < 0.65 ? 1 : 2;
				tearsVials = rng.nextDouble() < 0.65 ? 1 : 2;
				silkVials = onADiet ? 0 : 1;
				scarabVials = onADiet ? (rng.nextDouble() < 0.65 ? 1 : 2) : 1;
				ambrosiaDoses = (onADiet && rng.nextDouble() < 0.25) ? 2 : 1;
				break;

			case NEED_LESS_HELP:
				// 33% supplies
				nectarVials = 1 + rng.nextInt(2); // 1-2
				tearsVials = 1 + rng.nextInt(2);  // 1-2
				silkVials = onADiet ? 0 : 1;
				scarabVials = onADiet ? (1 + rng.nextInt(2)) : 1;
				ambrosiaDoses = (onADiet && rng.nextDouble() < 0.45) ? 4 : 2;
				break;

			case NEED_SOME_HELP:
				// 66% supplies
				nectarVials = 3 + rng.nextInt(2); // 3-4
				tearsVials = 3 + rng.nextInt(2);  // 3-4
				silkVials = onADiet ? 0 : (1 + rng.nextInt(2));
				scarabVials = onADiet ? (2 + rng.nextInt(2)) : (1 + rng.nextInt(2));
				ambrosiaDoses = rng.nextDouble() < (onADiet ? 0.60 : 0.35) ? 4 : 2;
				break;

			case NONE:
			default:
				// 100% supplies: 5 Nectar, 5 Tears, 1-3 Silk (replaced by Scarab/Ambrosia if On a Diet), 1-3 Scarabs, 1-2 Ambrosia
				nectarVials = 5;
				tearsVials = 5;
				silkVials = onADiet ? 0 : (1 + rng.nextInt(3));
				scarabVials = onADiet ? (2 + rng.nextInt(3)) : (1 + rng.nextInt(3));
				ambrosiaDoses = rng.nextDouble() < (onADiet ? 0.70 : 0.50) ? 4 : 2;
				break;
		}

		return SupplyVector.builder()
			.add(SupplyType.NECTAR, nectarVials * 4)
			.add(SupplyType.TEARS, tearsVials * 4)
			.add(SupplyType.SILK, silkVials * 2)
			.add(SupplyType.SCARAB, scarabVials * 2)
			.add(SupplyType.AMBROSIA, ambrosiaDoses)
			.build();
	}

	private SupplyVector sampleChaos(RaidInvocations invocations, SplittableRandom rng)
	{
		SupplyInvocation sup = invocations.getSupplyInvocation();
		double mult = sup.getSupplyMultiplier();

		// Realistic total-item budget for Chaos scaled by supply invocation:
		// None (100%): ~5-7 items; Need Some Help (66%): ~4-5 items; Need Less (33%): ~2-3 items; No Help (10%): ~1-2 items.
		int maxTotalItems;
		switch (sup)
		{
			case NO_HELP_NEEDED:
				maxTotalItems = 1 + rng.nextInt(2); // 1-2
				break;
			case NEED_LESS_HELP:
				maxTotalItems = 2 + rng.nextInt(2); // 2-3
				break;
			case NEED_SOME_HELP:
				maxTotalItems = 4 + rng.nextInt(2); // 4-5
				break;
			case NONE:
			default:
				maxTotalItems = 5 + rng.nextInt(3); // 5-7
				break;
		}

		// Empirical Salt roll in Chaos: ~32% 0 salts, ~48% 1 salt, ~20% 2 salts (capped to 1 under Need Less / No Help)
		double saltRoll = rng.nextDouble();
		int saltVials;
		if (saltRoll < 0.32)
		{
			saltVials = 0;
		}
		else if (saltRoll < 0.80 || sup == SupplyInvocation.NEED_LESS_HELP || sup == SupplyInvocation.NO_HELP_NEEDED)
		{
			saltVials = 1;
		}
		else
		{
			saltVials = 2;
		}
		saltVials = Math.min(saltVials, maxTotalItems);
		int remainingSlots = maxTotalItems - saltVials;

		// Rare rolls (Ambrosia & Adrenaline ~22% each when budget allows)
		int ambrosiaVials = (remainingSlots > 0 && rng.nextDouble() < 0.22) ? 1 : 0;
		remainingSlots -= ambrosiaVials;
		int adrenVials = (remainingSlots > 0 && rng.nextDouble() < 0.22) ? 1 : 0;
		remainingSlots -= adrenVials;

		// Fill remaining Chaos slots with Nectar & Tears (always at least 1 Nectar when slots exist)
		int nectarVials = 0;
		int tearsVials = 0;
		if (remainingSlots > 0)
		{
			nectarVials = 1;
			remainingSlots--;
			for (int i = 0; i < remainingSlots; i++)
			{
				if (rng.nextDouble() < 0.55)
				{
					nectarVials++;
				}
				else
				{
					tearsVials++;
				}
			}
		}
		else if (saltVials == 0 && ambrosiaVials == 0 && adrenVials == 0)
		{
			nectarVials = Math.max(1, (int) Math.round(2 * mult));
		}

		int saltDoses = saltVials == 0 ? 0 : (sup == SupplyInvocation.NO_HELP_NEEDED && rng.nextDouble() < 0.20 ? 1 : saltVials * 2);
		int ambrosiaDoses = ambrosiaVials == 0 ? 0 : (sup == SupplyInvocation.NO_HELP_NEEDED ? 1 : 2);
		int adrenDoses = adrenVials == 0 ? 0 : (sup == SupplyInvocation.NO_HELP_NEEDED && rng.nextDouble() < 0.45 ? 1 : 2);

		return SupplyVector.builder()
			.add(SupplyType.NECTAR, nectarVials * 4)
			.add(SupplyType.TEARS, tearsVials * 4)
			.add(SupplyType.SALT, saltDoses)
			.add(SupplyType.AMBROSIA, ambrosiaDoses)
			.add(SupplyType.ADRENALINE, adrenDoses)
			.build();
	}

	private SupplyVector expectedPower(SupplyInvocation sup)
	{
		switch (sup)
		{
			case NO_HELP_NEEDED:
				return SupplyVector.builder().add(SupplyType.SALT, 2).add(SupplyType.ADRENALINE, 2).build();
			case NEED_LESS_HELP:
				return SupplyVector.builder().add(SupplyType.SALT, 2).add(SupplyType.ADRENALINE, 2).build();
			case NEED_SOME_HELP:
				return SupplyVector.builder().add(SupplyType.SALT, 3).add(SupplyType.ADRENALINE, 2).build();
			case NONE:
			default:
				return SupplyVector.builder().add(SupplyType.SALT, 4).add(SupplyType.ADRENALINE, 2).build();
		}
	}

	private SupplyVector expectedLife(SupplyInvocation sup, boolean onADiet)
	{
		switch (sup)
		{
			case NO_HELP_NEEDED:
				return SupplyVector.builder()
					.add(SupplyType.NECTAR, 5)
					.add(SupplyType.TEARS, 5)
					.add(SupplyType.SILK, onADiet ? 0 : 2)
					.add(SupplyType.SCARAB, onADiet ? 3 : 2)
					.add(SupplyType.AMBROSIA, 1)
					.build();
			case NEED_LESS_HELP:
				return SupplyVector.builder()
					.add(SupplyType.NECTAR, 6)
					.add(SupplyType.TEARS, 6)
					.add(SupplyType.SILK, onADiet ? 0 : 2)
					.add(SupplyType.SCARAB, onADiet ? 3 : 2)
					.add(SupplyType.AMBROSIA, onADiet ? 3 : 2)
					.build();
			case NEED_SOME_HELP:
				return SupplyVector.builder()
					.add(SupplyType.NECTAR, 14)
					.add(SupplyType.TEARS, 14)
					.add(SupplyType.SILK, onADiet ? 0 : 3)
					.add(SupplyType.SCARAB, onADiet ? 5 : 3)
					.add(SupplyType.AMBROSIA, onADiet ? 3 : 3)
					.build();
			case NONE:
			default:
				return SupplyVector.builder()
					.add(SupplyType.NECTAR, 20)
					.add(SupplyType.TEARS, 20)
					.add(SupplyType.SILK, onADiet ? 0 : 4)
					.add(SupplyType.SCARAB, onADiet ? 6 : 4)
					.add(SupplyType.AMBROSIA, onADiet ? 3 : 3)
					.build();
		}
	}

	/**
	 * Whole-vial typical offers suitable for pre-filling UI dialogs (no fractional potions like 1.25 Nectar).
	 */
	public Map<BundleType, SupplyVector> typicalOffer(RaidInvocations invocations)
	{
		SupplyInvocation sup = invocations.getSupplyInvocation();
		boolean onADiet = invocations.isOnADiet();
		SupplyVector life;
		SupplyVector chaos;
		SupplyVector power;
		switch (sup)
		{
			case NO_HELP_NEEDED:
				life = SupplyVector.builder()
					.add(SupplyType.NECTAR, 4).add(SupplyType.TEARS, 4)
					.add(SupplyType.SILK, onADiet ? 0 : 2)
					.add(SupplyType.SCARAB, 2)
					.add(SupplyType.AMBROSIA, 1)
					.build();
				chaos = SupplyVector.builder()
					.add(SupplyType.NECTAR, 4).add(SupplyType.SALT, 2)
					.build();
				power = SupplyVector.builder()
					.add(SupplyType.SALT, 2).add(SupplyType.ADRENALINE, 1)
					.build();
				break;
			case NEED_LESS_HELP:
				life = SupplyVector.builder()
					.add(SupplyType.NECTAR, 8).add(SupplyType.TEARS, 8)
					.add(SupplyType.SILK, onADiet ? 0 : 2)
					.add(SupplyType.SCARAB, 2)
					.add(SupplyType.AMBROSIA, 2)
					.build();
				chaos = SupplyVector.builder()
					.add(SupplyType.NECTAR, 4).add(SupplyType.TEARS, 4).add(SupplyType.SALT, 2)
					.build();
				power = SupplyVector.builder()
					.add(SupplyType.SALT, 2).add(SupplyType.ADRENALINE, 2)
					.build();
				break;
			case NEED_SOME_HELP:
				life = SupplyVector.builder()
					.add(SupplyType.NECTAR, 12).add(SupplyType.TEARS, 12)
					.add(SupplyType.SILK, onADiet ? 0 : 2)
					.add(SupplyType.SCARAB, onADiet ? 4 : 2)
					.add(SupplyType.AMBROSIA, 2)
					.build();
				chaos = SupplyVector.builder()
					.add(SupplyType.NECTAR, 8).add(SupplyType.TEARS, 8).add(SupplyType.SALT, 2)
					.build();
				power = SupplyVector.builder()
					.add(SupplyType.SALT, 4).add(SupplyType.ADRENALINE, 2)
					.build();
				break;
			case NONE:
			default:
				life = SupplyVector.builder()
					.add(SupplyType.NECTAR, 20).add(SupplyType.TEARS, 20)
					.add(SupplyType.SILK, onADiet ? 0 : 4)
					.add(SupplyType.SCARAB, onADiet ? 6 : 4)
					.add(SupplyType.AMBROSIA, 4)
					.build();
				chaos = SupplyVector.builder()
					.add(SupplyType.NECTAR, 8).add(SupplyType.TEARS, 8).add(SupplyType.SALT, 2)
					.build();
				power = SupplyVector.builder()
					.add(SupplyType.SALT, 4).add(SupplyType.ADRENALINE, 2)
					.build();
				break;
		}
		return PlayerSupplyState.bundleMap(life, chaos, power);
	}

	private SupplyVector expectedChaos(SupplyInvocation sup)
	{
		// Calibrated to match sampleChaos's actual item count (~5-7 items at 100%, ~4-5 at 66%, ~2-3 at 33%, ~2 at 10%)
		switch (sup)
		{
			case NO_HELP_NEEDED:
				return SupplyVector.builder()
					.add(SupplyType.NECTAR, 4)
					.add(SupplyType.TEARS, 4)
					.add(SupplyType.SALT, 1)
					.build();
			case NEED_LESS_HELP:
				return SupplyVector.builder()
					.add(SupplyType.NECTAR, 4)
					.add(SupplyType.TEARS, 4)
					.add(SupplyType.SALT, 1)
					.build();
			case NEED_SOME_HELP:
				return SupplyVector.builder()
					.add(SupplyType.NECTAR, 8)
					.add(SupplyType.TEARS, 8)
					.add(SupplyType.SALT, 2)
					.build();
			case NONE:
			default:
				return SupplyVector.builder()
					.add(SupplyType.NECTAR, 12)
					.add(SupplyType.TEARS, 8)
					.add(SupplyType.SALT, 2)
					.build();
		}
	}
}
