package com.toasupplyoptimizer.solver;

import com.toasupplyoptimizer.model.OptimizerPreferences;
import com.toasupplyoptimizer.model.PlayerSupplyState;
import com.toasupplyoptimizer.model.RaidInvocations;
import com.toasupplyoptimizer.model.SupplyInvocation;
import com.toasupplyoptimizer.model.SupplyType;
import com.toasupplyoptimizer.model.SupplyVector;
import java.util.List;

/**
 * Evaluates the diminishing-returns utility of a share-group's (or solo Ironman's) supply pool,
 * taking into account active ToA invocations (Dehydration, On a Diet, Overly Draining, Raid Level)
 * and player gear (Keris Partisan of the Sun).
 */
public class UtilityScorer
{
	private static final double DEFICIT_MULTIPLIER = 2.8;
	// Steep Salt floor penalty so teams never enter Paths 3-4 or Wardens with < 1 full Salt per player
	// whenever sufficient Salts are available in the offered bundles.
	private static final double SALT_DEFICIT_MULTIPLIER = 6.5;
	// Per-category diminishing return multipliers above target:
	// Salts & Adrenaline cap sharply once Wardens needs are met; Ambrosia & Tears retain high marginal value.
	private static final double SALT_EXCESS_MULT = 0.05;
	private static final double ADREN_EXCESS_MULT = 0.08;
	private static final double AMBROSIA_EXCESS_MULT = 0.55;
	private static final double TEARS_EXCESS_MULT = 0.28;
	private static final double NECTAR_EXCESS_MULT = 0.22;
	private static final double OTHER_EXCESS_MULT = 0.16;

	/**
	 * Scores a pool's supplies for Wardens (final boss encounter after Spirit #2).
	 */
	public double scoreWardensPool(
		SupplyVector pool,
		List<PlayerSupplyState> group,
		RaidInvocations invocations,
		OptimizerPreferences prefs
	)
	{
		int n = Math.max(1, group.size());
		int sunKerisCount = countSunKeris(group);
		boolean dehydration = invocations.isDehydration();
		boolean onADiet = invocations.isOnADiet();
		boolean overlyDraining = invocations.isOverlyDraining();

		double invoScale = raidLevelSustainScale(invocations);
		double prayerScale = Math.min(1.55, invoScale
			* (invocations.isDeadlyPrayers() ? 1.12 : 1.0)
			* (overlyDraining ? 1.08 : 1.0));

		// Effective weights adjusted by active invocations
		double wSalt = prefs.getSaltWeight();
		double wAmbrosia = dehydration ? 0.0 : prefs.getAmbrosiaWeight();
		double wAdren = prefs.getAdrenalineWeight() * (overlyDraining ? 1.35 : 1.0);
		double wNectar = dehydration ? 0.0 : prefs.getNectarWeight();
		double wTears = prefs.getTearsWeight() * (dehydration ? 1.25 : 1.0);
		double wScarab = prefs.getScarabWeight() * (dehydration ? 1.30 : 1.0);
		double wSilk = onADiet ? 0.0 : prefs.getSilkWeight() * (dehydration ? 1.40 : 1.0);

		// Per-group targets (doses), scaled realistically for restrictive supply invocations
		double supplyTargetFactor = supplyTierTargetFactor(invocations.getSupplyInvocation());
		double minSalt = prefs.getMinSaltDosesPerPlayer() * n;
		double targetSalt = Math.max(minSalt, (prefs.getMinSaltDosesPerPlayer() + 0.5) * n);

		// Sun Keris reduces brew/ambrosia pressure when Dehydration is off, and raises prayer demand (capped)
		double kerisHealDiscount = Math.max(0.65, 1.0 - (0.18 * sunKerisCount / n));
		double combinedPrayerMult = Math.min(1.65, prayerScale * (1.0 + (0.20 * sunKerisCount / n)));

		double minAmbrosia = dehydration ? 0.0 : effectiveMinAmbrosia(n, kerisHealDiscount, invocations, prefs);
		// Keep full marginal value for Ambrosia up to ~2.5-3 full vials/player (maximizing Ambrosia for Wardens)
		double targetAmbrosia = dehydration ? 0.0 : Math.max(minAmbrosia, 5.0 * n * supplyTargetFactor * kerisHealDiscount);

		double minAdren = effectiveMinAdrenaline(n, invocations, prefs);
		double targetAdren = Math.max(minAdren, 2.0 * n * Math.max(0.65, supplyTargetFactor));

		double targetBrews = dehydration ? 0.0 : prefs.getTargetBrewDosesPerPlayer() * n * invoScale * kerisHealDiscount * supplyTargetFactor;
		double minBrews = dehydration ? 0.0 : targetBrews * 0.45;

		// Aim for 4 full Tears/Restores per player (16 doses) scaled by raid level / Keris
		double targetPrayer = prefs.getTargetPrayerDosesPerPlayer() * n * combinedPrayerMult * Math.max(0.65, supplyTargetFactor);
		double minPrayer = targetPrayer * 0.45;

		double targetScarab = prefs.getTargetScarabDosesPerPlayer() * n * (dehydration ? 1.35 : 1.0) * Math.max(0.60, supplyTargetFactor);
		double minScarab = dehydration ? Math.max(1.0, targetScarab * 0.35) : 0.0;

		double targetSilk = onADiet ? 0.0 : prefs.getTargetSilkDosesPerPlayer() * n * (dehydration ? 1.4 : 1.0) * Math.max(0.60, supplyTargetFactor);
		double minSilk = (!onADiet && dehydration) ? Math.max(1.0, n) : 0.0;

		double score = 0.0;
		score += scoreDimension(pool.get(SupplyType.SALT), minSalt, targetSalt, wSalt, 1.9, SALT_EXCESS_MULT, SALT_DEFICIT_MULTIPLIER);
		score += scoreDimension(pool.get(SupplyType.AMBROSIA), minAmbrosia, targetAmbrosia, wAmbrosia, 1.8, AMBROSIA_EXCESS_MULT, DEFICIT_MULTIPLIER);
		score += scoreDimension(pool.get(SupplyType.ADRENALINE), minAdren, targetAdren, wAdren, 1.2, ADREN_EXCESS_MULT, DEFICIT_MULTIPLIER);
		score += scoreDimension(pool.effectiveBrewDoses(invocations), minBrews, targetBrews, wNectar, 0.38, NECTAR_EXCESS_MULT, DEFICIT_MULTIPLIER);
		score += scoreDimension(pool.effectivePrayerDoses(), minPrayer, targetPrayer, wTears, 0.42, TEARS_EXCESS_MULT, DEFICIT_MULTIPLIER);
		score += scoreDimension(pool.get(SupplyType.SCARAB), minScarab, targetScarab, wScarab, 0.9, OTHER_EXCESS_MULT, DEFICIT_MULTIPLIER);
		score += scoreDimension(pool.get(SupplyType.SILK), minSilk, targetSilk, wSilk, 0.8, OTHER_EXCESS_MULT, DEFICIT_MULTIPLIER);

		return score;
	}

	/**
	 * Checks whether the group meets all essential minimum Wardens targets (used for Spirit #1 target-hit probability).
	 */
	public boolean meetsWardensMinimums(
		SupplyVector pool,
		List<PlayerSupplyState> group,
		RaidInvocations invocations,
		OptimizerPreferences prefs
	)
	{
		int n = Math.max(1, group.size());
		int sunKerisCount = countSunKeris(group);
		boolean dehydration = invocations.isDehydration();
		double invoScale = raidLevelSustainScale(invocations);
		double supplyTargetFactor = supplyTierTargetFactor(invocations.getSupplyInvocation());
		double kerisHealDiscount = Math.max(0.65, 1.0 - (0.18 * sunKerisCount / n));
		double prayerScale = Math.min(1.55, invoScale
			* (invocations.isDeadlyPrayers() ? 1.12 : 1.0)
			* (invocations.isOverlyDraining() ? 1.08 : 1.0));
		double combinedPrayerMult = Math.min(1.65, prayerScale * (1.0 + (0.20 * sunKerisCount / n)));

		if (pool.get(SupplyType.SALT) < prefs.getMinSaltDosesPerPlayer() * n)
		{
			return false;
		}
		if (pool.get(SupplyType.ADRENALINE) < effectiveMinAdrenaline(n, invocations, prefs))
		{
			return false;
		}
		if (!dehydration)
		{
			int reqAmbrosia = (int) Math.round(effectiveMinAmbrosia(n, kerisHealDiscount, invocations, prefs));
			if (pool.get(SupplyType.AMBROSIA) < reqAmbrosia)
			{
				return false;
			}
			int reqBrews = (int) Math.floor(prefs.getTargetBrewDosesPerPlayer() * n * 0.45 * invoScale * kerisHealDiscount * supplyTargetFactor);
			if (pool.effectiveBrewDoses(invocations) < reqBrews)
			{
				return false;
			}
		}
		else
		{
			double targetScarab = prefs.getTargetScarabDosesPerPlayer() * n * 1.35 * Math.max(0.60, supplyTargetFactor);
			int reqScarab = (int) Math.floor(Math.max(1.0, targetScarab * 0.35));
			if (pool.get(SupplyType.SCARAB) < reqScarab)
			{
				return false;
			}
			if (!invocations.isOnADiet() && pool.get(SupplyType.SILK) < n)
			{
				return false;
			}
		}
		int reqPrayer = (int) Math.floor(prefs.getTargetPrayerDosesPerPlayer() * n * 0.45 * combinedPrayerMult * Math.max(0.65, supplyTargetFactor));
		return pool.effectivePrayerDoses() >= reqPrayer;
	}

	/**
	 * Scores immediate mid-raid readiness for Paths 3 & 4 right after Spirit #1.
	 *
	 * <p>Reflects standard ToA raid meta: brought-in brews/restores typically cover Paths 3 & 4,
	 * so Spirit #1 strongly rewards Smelling Salts + Liquid Adrenaline for Akkha/Ba-Ba (which also
	 * bank leftover Salts so everyone can take Life at Spirit #2), and only penalizes mid-raid
	 * healing/prayer when the team is actually running low on brought-in supplies.</p>
	 */
	public double scoreMidRaidImmediate(
		SupplyVector poolAfterSpirit1,
		List<PlayerSupplyState> group,
		RaidInvocations invocations,
		OptimizerPreferences prefs
	)
	{
		int n = Math.max(1, group.size());
		boolean dehydration = invocations.isDehydration();
		boolean learner = prefs.getPreset() == OptimizerPreferences.Preset.SAFE_LEARNER;

		// Hard mid-raid Salt floor: every player needs at least 1 full Salt (2 doses) from Spirit #1
		// so nobody gets stuck unsalted in Akkha or Ba-Ba.
		double minMidSalt = 2.0 * n;
		double targetMidSalt = 2.0 * n;
		boolean requireMidAdren = invocations.isOverlyDraining()
			|| prefs.getPreset() == OptimizerPreferences.Preset.SPEED_DPS;
		double minMidAdren = requireMidAdren ? Math.max(1.0, Math.ceil(0.66 * n)) : 0.0;
		double targetMidAdren = requireMidAdren ? 1.5 * n : Math.max(2.0, n);

		double score = 0.0;
		score += 1.05 * scoreDimension(poolAfterSpirit1.get(SupplyType.SALT), minMidSalt, targetMidSalt, prefs.getSaltWeight(), 1.9, 0.06, SALT_DEFICIT_MULTIPLIER);
		score += 0.30 * scoreDimension(poolAfterSpirit1.get(SupplyType.ADRENALINE), minMidAdren, targetMidAdren,
			prefs.getAdrenalineWeight() * (invocations.isOverlyDraining() ? 1.5 : 1.0), 1.0, 0.05, DEFICIT_MULTIPLIER);

		// Emergency check ONLY: if team burned heavy supplies in Paths 1-2, penalize entering Paths 3-4 starved.
		// When brought-in supplies are sufficient, Life at Spirit #1 gets no artificial mid-raid bonus.
		double emergencyPrayerMin = (learner ? 10.0 : 6.0) * n;
		double prayerDeficit = Math.max(0.0, emergencyPrayerMin - poolAfterSpirit1.effectivePrayerDoses());
		if (prayerDeficit > 0.0)
		{
			score -= prefs.getTearsWeight() * 0.45 * DEFICIT_MULTIPLIER * prayerDeficit;
		}

		if (!dehydration)
		{
			double emergencyHealMin = (learner ? 8.0 : 5.0) * n;
			double healDeficit = Math.max(0.0, emergencyHealMin - poolAfterSpirit1.effectiveBrewDoses(invocations));
			if (healDeficit > 0.0)
			{
				score -= prefs.getNectarWeight() * 0.45 * DEFICIT_MULTIPLIER * healDeficit;
			}
		}

		return score;
	}

	/**
	 * Projects expected supply pool remaining at Spirit #2 after completing Paths 3 & 4.
	 */
	public SupplyVector projectAfterPaths3And4(
		SupplyVector poolAfterSpirit1,
		List<PlayerSupplyState> group,
		RaidInvocations invocations,
		OptimizerPreferences prefs
	)
	{
		int n = Math.max(1, group.size());
		double burnMult = prefs.getMidRaidBurn().getMultiplier() * raidLevelSustainScale(invocations);

		int saltBurn = Math.min(poolAfterSpirit1.get(SupplyType.SALT), (int) Math.round(n * (burnMult >= 1.4 ? 1.5 : 1.0)));
		int adrenBurn = Math.min(poolAfterSpirit1.get(SupplyType.ADRENALINE), (int) Math.floor(0.5 * n * burnMult));

		// Prayer consumed across Paths 3 & 4 (drain regular restores, then prayer regen at 1.5x equivalence, then tears)
		int totalPrayerBurn = (int) Math.round(3.5 * n * burnMult);
		int restoreBurn = Math.min(poolAfterSpirit1.get(SupplyType.RESTORE), totalPrayerBurn);
		int remainingPrayerBurn = totalPrayerBurn - restoreBurn;
		int maxRegenNeeded = (int) Math.ceil(remainingPrayerBurn / 1.5);
		int prayerRegenBurn = Math.min(poolAfterSpirit1.get(SupplyType.PRAYER_REGEN), maxRegenNeeded);
		int prayerCoveredByRegen = (int) Math.round(prayerRegenBurn * 1.5);
		int tearsBurn = Math.min(poolAfterSpirit1.get(SupplyType.TEARS), Math.max(0, remainingPrayerBurn - prayerCoveredByRegen));

		// Healing consumed across Paths 3 & 4 (if not Dehydration)
		int brewBurn = 0;
		int nectarBurn = 0;
		if (!invocations.isDehydration())
		{
			int totalHealBurn = (int) Math.round(2.5 * n * burnMult);
			brewBurn = Math.min(poolAfterSpirit1.get(SupplyType.BREW), totalHealBurn);
			nectarBurn = Math.min(poolAfterSpirit1.get(SupplyType.NECTAR), totalHealBurn - brewBurn);
		}

		SupplyVector consumed = SupplyVector.builder()
			.add(SupplyType.SALT, saltBurn)
			.add(SupplyType.ADRENALINE, adrenBurn)
			.add(SupplyType.RESTORE, restoreBurn)
			.add(SupplyType.PRAYER_REGEN, prayerRegenBurn)
			.add(SupplyType.TEARS, tearsBurn)
			.add(SupplyType.BREW, brewBurn)
			.add(SupplyType.NECTAR, nectarBurn)
			.build();

		return poolAfterSpirit1.subtractClamped(consumed);
	}

	private double scoreDimension(
		double actual,
		double minimum,
		double target,
		double weight,
		double doseScale,
		double excessMultiplier,
		double deficitMultiplier
	)
	{
		if (weight <= 0.0)
		{
			return 0.0;
		}
		double normalizedWeight = weight * doseScale;
		double useful = Math.min(actual, target);
		double excess = Math.max(0.0, actual - target);
		double deficit = Math.max(0.0, minimum - actual);

		return (normalizedWeight * useful)
			+ (normalizedWeight * excessMultiplier * excess)
			- (normalizedWeight * deficitMultiplier * deficit);
	}

	private int countSunKeris(List<PlayerSupplyState> group)
	{
		int count = 0;
		for (PlayerSupplyState p : group)
		{
			if (p.isHasSunKeris())
			{
				count++;
			}
		}
		return count;
	}

	private double supplyTierTargetFactor(SupplyInvocation sup)
	{
		if (sup == null)
		{
			return 1.0;
		}
		switch (sup)
		{
			case NO_HELP_NEEDED:
				return 0.50;
			case NEED_LESS_HELP:
				return 0.75;
			case NEED_SOME_HELP:
				return 0.90;
			case NONE:
			default:
				return 1.0;
		}
	}

	private double effectiveMinAmbrosia(
		int n,
		double kerisHealDiscount,
		RaidInvocations invocations,
		OptimizerPreferences prefs
	)
	{
		double base = prefs.getMinAmbrosiaDosesPerPlayer() * n * kerisHealDiscount;
		if (invocations.getSupplyInvocation() == SupplyInvocation.NO_HELP_NEEDED)
		{
			// Under No Help Needed, Life only gives 1-dose (1/2) Ambrosia — target ~1 dose per 2 players
			return Math.min(base, Math.max(1.0, Math.ceil(n * 0.5)));
		}
		if (invocations.getSupplyInvocation() == SupplyInvocation.NEED_LESS_HELP)
		{
			return Math.min(base, Math.max(1.0, Math.round(n * 1.25)));
		}
		return Math.max(0.0, Math.round(base));
	}

	private double effectiveMinAdrenaline(int n, RaidInvocations invocations, OptimizerPreferences prefs)
	{
		double base = prefs.getMinAdrenalineDosesPerPlayer() * n;
		if (base <= 0.0)
		{
			if (!invocations.isOverlyDraining())
			{
				return 0.0;
			}
			base = Math.max(2.0, n);
		}
		if (invocations.getSupplyInvocation() == SupplyInvocation.NO_HELP_NEEDED)
		{
			// Realistic 1 dose per player under 10% supplies (including solo Overly Draining)
			return Math.min(base, n);
		}
		// In groups of 3+, sharing core/BGS roles means ~2/3 doses per player satisfies base requirement
		if (n >= 3 && prefs.getMinAdrenalineDosesPerPlayer() <= 1)
		{
			return Math.max(2.0, Math.floor(0.75 * n));
		}
		return base;
	}

	double raidLevelSustainScale(RaidInvocations invocations)
	{
		int rl = Math.max(0, Math.min(600, invocations.getRaidLevel()));
		// Smooth continuous curve anchored at 300 RL = 1.00x (150 -> 0.76x, 450 -> 1.24x, 500 -> 1.32x, 600 -> 1.48x)
		double scale = 1.0 + (rl - 300) * 0.0016;
		return Math.max(0.75, Math.min(1.50, scale));
	}
}
