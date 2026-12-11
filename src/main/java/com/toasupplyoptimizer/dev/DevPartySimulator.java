package com.toasupplyoptimizer.dev;

import com.toasupplyoptimizer.model.AccountSharingType;
import com.toasupplyoptimizer.model.BundleType;
import com.toasupplyoptimizer.model.OptimizerPreferences;
import com.toasupplyoptimizer.model.PlayerSupplyState;
import com.toasupplyoptimizer.model.RaidInvocations;
import com.toasupplyoptimizer.model.SupplyInvocation;
import com.toasupplyoptimizer.model.SupplyType;
import com.toasupplyoptimizer.model.SupplyVector;
import com.toasupplyoptimizer.solver.DropPlanGenerator;
import com.toasupplyoptimizer.solver.Spirit2DistributionModel;
import com.toasupplyoptimizer.solver.UtilityScorer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.concurrent.ThreadLocalRandom;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.Value;

/**
 * Developer / offline simulator for testing group recommendations, drop plans,
 * invocation reactions, per-player lock-in overrides, and full Spirit #1 -> #2 progression
 * without entering an active ToA raid.
 *
 * <p>Strictly gated behind RuneLite {@code --developer-mode} and never broadcasts over PartyService.</p>
 */
public class DevPartySimulator
{
	private static final String[] SIM_NAMES = {
		"You (Sim)",
		"ZebakEnjoyer",
		"KephriTank",
		"RedXEnjoyer",
		"ShadowDps",
		"SunKerisHealer",
		"BgsSpec",
		"WardenCarry"
	};

	@RequiredArgsConstructor
	@Getter
	public enum ScenarioPreset
	{
		THREE_MAN_425_NSH_CLP("425 3-Man NSH (1S Chaos + 2S Power + Life)"),
		THREE_MAN_425_NSH_CCL("425 3-Man NSH (2S Chaos + 1S Chaos + 2A Life)"),
		THREE_MAN_425_2AMB_SALT_TEST("425 3-Man NSH (2-Amb Life vs Salt Floor)"),
		THREE_MAN_450_NLH_OD("450 3-Man NLH + OD (No Dehy)"),
		DUO_450_NLH_OD("450 Duo NLH + OD (No Dehy)"),
		THREE_MAN_500_NHN_DEHY("500 3-Man NHN + Dehy + OD"),
		DUO_500_NLH_OD("500 Duo NLH + OD (No Dehy)"),
		FOUR_MAN_SPIRIT1("350 4-Man Balanced (Spirit #1)"),
		FOUR_MAN_DEHY_450("450 4-Man Dehy + NHN (Spirit #1)"),
		THREE_MAN_MIXED_IM_S2("350 3-Man 2 Mains + 1 IM (Spirit #2)"),
		TWO_MAN_WAITING("300 2-Man Partial Scan (1/2 Waiting)");

		private final String displayName;

		@Override
		public String toString()
		{
			return displayName;
		}
	}

	public enum SimMemberAction
	{
		AUTO,
		LOCK_LIFE,
		LOCK_CHAOS,
		LOCK_POWER,
		WAITING
	}

	@Value
	public static class SimulatedRaid
	{
		int spiritPass;
		RaidInvocations invocations;
		List<PlayerSupplyState> members;
	}

	private final Spirit2DistributionModel distributionModel = new Spirit2DistributionModel();
	private final UtilityScorer utilityScorer = new UtilityScorer();
	private final DropPlanGenerator dropPlanGenerator = new DropPlanGenerator();

	public SimulatedRaid buildScenario(ScenarioPreset preset)
	{
		switch (preset)
		{
			case THREE_MAN_425_NSH_CLP:
				return build425ThreeManNshClp();
			case THREE_MAN_425_NSH_CCL:
				return build425ThreeManNshCcl();
			case THREE_MAN_425_2AMB_SALT_TEST:
				return build425ThreeMan2AmbSaltTest();
			case THREE_MAN_450_NLH_OD:
				return build450ThreeManNlhOd();
			case DUO_450_NLH_OD:
				return buildDuoNlhOd(450);
			case THREE_MAN_500_NHN_DEHY:
				return build500ThreeManNhnDehy();
			case DUO_500_NLH_OD:
				return buildDuoNlhOd(500);
			case FOUR_MAN_DEHY_450:
				return buildFourManDehy450();
			case THREE_MAN_MIXED_IM_S2:
				return buildThreeManMixedIronmanSpirit2();
			case TWO_MAN_WAITING:
				return buildTwoManWaiting();
			case FOUR_MAN_SPIRIT1:
			default:
				return buildFourManBalancedSpirit1();
		}
	}

	/**
	 * Builds a dry-run Spirit #1 simulation starting from the player's actual current RuneLite party
	 * (preserving names, shareability/IM flags, Sun Keris, and held inventory supplies) using the
	 * active raid invocations detected from the ToA Party Board.
	 */
	public SimulatedRaid buildFromCurrentParty(List<PlayerSupplyState> liveParty, RaidInvocations invocations)
	{
		RaidInvocations inv = invocations == null ? RaidInvocations.DEFAULT : invocations;
		if (liveParty == null || liveParty.isEmpty())
		{
			return buildRandomGroup(1, 1, inv);
		}

		long seed = ThreadLocalRandom.current().nextLong();
		Spirit2DistributionModel.Scenario sampled = distributionModel
			.generateScenarios(inv, liveParty.size(), 1, seed)
			.get(0);

		List<PlayerSupplyState> members = new ArrayList<>(liveParty.size());
		for (int i = 0; i < liveParty.size(); i++)
		{
			PlayerSupplyState real = liveParty.get(i);
			SupplyVector held = real.getCurrentSupplies();
			// If a teammate hasn't geared up at the bank yet, assume a typical starting loadout
			if (held == null || held.isEmpty())
			{
				held = SupplyVector.builder()
					.add(SupplyType.BREW, inv.isDehydration() ? 0 : 8)
					.add(SupplyType.RESTORE, inv.isDehydration() ? 20 : 16)
					.build();
			}

			Map<BundleType, SupplyVector> offers = sampled.getOfferForPlayer(i);
			members.add(PlayerSupplyState.builder()
				.memberId(-101L - i)
				.displayName(real.getDisplayName() != null && !real.getDisplayName().isEmpty()
					? real.getDisplayName()
					: SIM_NAMES[i % SIM_NAMES.length])
				.accountSharingType(real.getEffectiveAccountType())
				.gimGroupName(real.getGimGroupName())
				.hasSunKeris(real.isHasSunKeris())
				.currentSupplies(held)
				.spiritPass(1)
				.offeredBundles(PlayerSupplyState.bundleMap(
					offers.get(BundleType.LIFE),
					offers.get(BundleType.CHAOS),
					offers.get(BundleType.POWER)
				))
				.claimedBundle(null)
				.lastUpdatedMs(System.currentTimeMillis())
				.build());
		}

		return new SimulatedRaid(1, inv, members);
	}

	/**
	 * Builds a fresh randomized simulated group of size 1..8 under the given invocations and Spirit pass.
	 */
	public SimulatedRaid buildRandomGroup(int playerCount, int spiritPass, RaidInvocations invocations)
	{
		int n = Math.max(1, Math.min(8, playerCount));
		int pass = spiritPass == 2 ? 2 : 1;
		long seed = ThreadLocalRandom.current().nextLong();
		SplittableRandom rng = new SplittableRandom(seed);
		Spirit2DistributionModel.Scenario sampled = distributionModel
			.generateScenarios(invocations, n, 1, seed)
			.get(0);

		List<PlayerSupplyState> members = new ArrayList<>(n);
		for (int i = 0; i < n; i++)
		{
			boolean hasKeris = invocations.isDehydration() ? (i < Math.max(1, n / 2)) : (i == 0);
			SupplyVector.Builder held = SupplyVector.builder();
			if (!invocations.isDehydration())
			{
				held.add(SupplyType.BREW, (1 + rng.nextInt(3)) * 4);
			}
			held.add(SupplyType.RESTORE, (2 + rng.nextInt(3)) * 4);
			if (pass == 2)
			{
				// Mid-raid leftover supplies from Spirit #1
				if (rng.nextDouble() < 0.55)
				{
					held.add(SupplyType.SALT, 2);
				}
				if (!invocations.isDehydration() && rng.nextDouble() < 0.35)
				{
					held.add(SupplyType.AMBROSIA, invocations.getSupplyInvocation() == SupplyInvocation.NO_HELP_NEEDED ? 1 : 2);
				}
			}

			Map<BundleType, SupplyVector> offers = sampled.getOfferForPlayer(i);
			members.add(PlayerSupplyState.builder()
				.memberId(-101L - i)
				.displayName(SIM_NAMES[i])
				.accountSharingType(AccountSharingType.MAIN)
				.hasSunKeris(hasKeris)
				.currentSupplies(held.build())
				.spiritPass(pass)
				.offeredBundles(PlayerSupplyState.bundleMap(
					offers.get(BundleType.LIFE),
					offers.get(BundleType.CHAOS),
					offers.get(BundleType.POWER)
				))
				.lastUpdatedMs(System.currentTimeMillis())
				.build());
		}

		return new SimulatedRaid(pass, invocations, members);
	}

	public SimulatedRaid rerollBundles(List<PlayerSupplyState> existingMembers, int spiritPass, RaidInvocations invocations)
	{
		if (existingMembers == null || existingMembers.isEmpty())
		{
			return buildScenario(ScenarioPreset.FOUR_MAN_SPIRIT1);
		}
		long seed = ThreadLocalRandom.current().nextLong();
		Spirit2DistributionModel.Scenario sampled = distributionModel
			.generateScenarios(invocations, existingMembers.size(), 1, seed)
			.get(0);

		List<PlayerSupplyState> updated = new ArrayList<>(existingMembers.size());
		for (int i = 0; i < existingMembers.size(); i++)
		{
			PlayerSupplyState p = existingMembers.get(i);
			Map<BundleType, SupplyVector> offers = sampled.getOfferForPlayer(i);
			updated.add(p.toBuilder()
				.spiritPass(spiritPass)
				.offeredBundles(PlayerSupplyState.bundleMap(
					offers.get(BundleType.LIFE),
					offers.get(BundleType.CHAOS),
					offers.get(BundleType.POWER)
				))
				.claimedBundle(null)
				.lastUpdatedMs(System.currentTimeMillis())
				.build());
		}
		return new SimulatedRaid(spiritPass, invocations, updated);
	}

	/**
	 * Advances a simulated Spirit #1 group into Spirit #2 by applying chosen Spirit #1 bundles,
	 * subtracting expected Paths 3-4 consumption per player, and rolling fresh Spirit #2 offers.
	 */
	public SimulatedRaid advanceToSpirit2(
		List<PlayerSupplyState> members,
		Map<Long, BundleType> chosenPicks,
		RaidInvocations invocations,
		OptimizerPreferences prefs
	)
	{
		if (members == null || members.isEmpty())
		{
			return buildScenario(ScenarioPreset.THREE_MAN_MIXED_IM_S2);
		}

		long seed = ThreadLocalRandom.current().nextLong();
		SplittableRandom rng = new SplittableRandom(seed);
		Spirit2DistributionModel.Scenario s2Rolls = distributionModel
			.generateScenarios(invocations, members.size(), 1, seed)
			.get(0);

		// Apply Spirit #1 picks and drop plan first so every teammate has their shared Salts/supplies before Paths 3-4
		// Key by memberId (never displayName) so duplicate names like "Teammate" never overwrite each other.
		Map<Long, BundleType> effectivePicks = new LinkedHashMap<>();
		Map<Long, int[]> heldById = new LinkedHashMap<>();
		for (PlayerSupplyState p : members)
		{
			BundleType pick = (p.getSpiritPass() == 1 && p.getClaimedBundle() != null)
				? p.getClaimedBundle()
				: (chosenPicks == null ? null : chosenPicks.get(p.getMemberId()));
			effectivePicks.put(p.getMemberId(), pick);
			SupplyVector gained = p.getPendingOfferGain(pick);
			heldById.put(p.getMemberId(), p.getCurrentSupplies().add(gained).toArray());
		}

		List<DropPlanGenerator.DropTransfer> s1Drops = dropPlanGenerator.generatePlan(
			members, effectivePicks, invocations, prefs, true);
		for (DropPlanGenerator.DropTransfer t : s1Drops)
		{
			int idx = t.getSupplyType().ordinal();
			int[] from = heldById.get(t.getFromMemberId());
			int[] to = heldById.get(t.getToMemberId());
			if (from != null && to != null)
			{
				int move = Math.min(from[idx], t.getDoses());
				from[idx] -= move;
				to[idx] += move;
			}
		}

		List<PlayerSupplyState> nextMembers = new ArrayList<>(members.size());
		for (int i = 0; i < members.size(); i++)
		{
			PlayerSupplyState p = members.get(i);
			SupplyVector afterS1Shared = SupplyVector.fromArray(heldById.get(p.getMemberId()));

			// Subtract expected Paths 3-4 burn with 80% chance each player conserves a Salt dose (uses 1 dose instead of 2)
			SupplyVector remaining = utilityScorer.projectAfterPaths3And4(
				afterS1Shared,
				Collections.singletonList(p),
				invocations,
				prefs
			);
			if (rng.nextDouble() >= 0.80 && remaining.get(SupplyType.SALT) > 0)
			{
				remaining = remaining.subtractClamped(SupplyVector.builder().add(SupplyType.SALT, 1).build());
			}

			Map<BundleType, SupplyVector> offers = s2Rolls.getOfferForPlayer(i);
			nextMembers.add(p.toBuilder()
				.currentSupplies(remaining)
				.spiritPass(2)
				.offeredBundles(PlayerSupplyState.bundleMap(
					offers.get(BundleType.LIFE),
					offers.get(BundleType.CHAOS),
					offers.get(BundleType.POWER)
				))
				.claimedBundle(null)
				.lastUpdatedMs(System.currentTimeMillis())
				.build());
		}
		return new SimulatedRaid(2, invocations, nextMembers);
	}

	/**
	 * Applies an interactive simulator override (Auto, Lock Life/Chaos/Power, or Waiting) to one simulated member.
	 */
	public List<PlayerSupplyState> applyMemberAction(
		List<PlayerSupplyState> members,
		long memberId,
		SimMemberAction action,
		int spiritPass,
		RaidInvocations invocations
	)
	{
		List<PlayerSupplyState> updated = new ArrayList<>(members.size());
		for (PlayerSupplyState p : members)
		{
			if (p.getMemberId() != memberId)
			{
				updated.add(p);
				continue;
			}

			if (action == SimMemberAction.WAITING)
			{
				updated.add(p.toBuilder()
					.spiritPass(0)
					.offeredBundles(Collections.emptyMap())
					.claimedBundle(null)
					.build());
				continue;
			}

			// Ensure this player has rolled offers if transitioning back from WAITING
			Map<BundleType, SupplyVector> offers = p.getOfferedBundles();
			if (offers == null || offers.isEmpty())
			{
				Spirit2DistributionModel.Scenario single = distributionModel
					.generateScenarios(invocations, 1, 1, ThreadLocalRandom.current().nextLong())
					.get(0);
				Map<BundleType, SupplyVector> rolled = single.getOfferForPlayer(0);
				offers = PlayerSupplyState.bundleMap(
					rolled.get(BundleType.LIFE),
					rolled.get(BundleType.CHAOS),
					rolled.get(BundleType.POWER)
				);
			}

			BundleType claimed = null;
			if (action == SimMemberAction.LOCK_LIFE)
			{
				claimed = BundleType.LIFE;
			}
			else if (action == SimMemberAction.LOCK_CHAOS)
			{
				claimed = BundleType.CHAOS;
			}
			else if (action == SimMemberAction.LOCK_POWER)
			{
				claimed = BundleType.POWER;
			}

			updated.add(p.toBuilder()
				.spiritPass(spiritPass)
				.offeredBundles(offers)
				.claimedBundle(claimed)
				.build());
		}
		return updated;
	}

	private SimulatedRaid build425ThreeManNshClp()
	{
		RaidInvocations invocs = RaidInvocations.builder()
			.supplyInvocation(SupplyInvocation.NEED_SOME_HELP)
			.onADiet(true)
			.raidLevel(425)
			.detectedFromBoard(true)
			.build();

		SupplyVector life2Amb = SupplyVector.builder()
			.add(SupplyType.AMBROSIA, 4).add(SupplyType.NECTAR, 16).add(SupplyType.TEARS, 16).add(SupplyType.SCARAB, 6).build();
		SupplyVector life1Amb = SupplyVector.builder()
			.add(SupplyType.AMBROSIA, 2).add(SupplyType.NECTAR, 12).add(SupplyType.TEARS, 12).add(SupplyType.SCARAB, 4).build();
		SupplyVector power2Salt = SupplyVector.builder().add(SupplyType.SALT, 4).add(SupplyType.ADRENALINE, 2).build();
		SupplyVector power1Salt = SupplyVector.builder().add(SupplyType.SALT, 2).add(SupplyType.ADRENALINE, 2).build();
		SupplyVector chaos1Salt = SupplyVector.builder().add(SupplyType.SALT, 2).add(SupplyType.NECTAR, 8).add(SupplyType.TEARS, 8).build();
		SupplyVector chaosJunk = SupplyVector.builder().add(SupplyType.NECTAR, 12).add(SupplyType.TEARS, 4).build();
		SupplyVector held = SupplyVector.builder().add(SupplyType.BREW, 12).add(SupplyType.RESTORE, 12).build();

		List<PlayerSupplyState> members = Arrays.asList(
			PlayerSupplyState.builder()
				.memberId(-101L).displayName("You (Sim)").accountSharingType(AccountSharingType.MAIN).hasSunKeris(true)
				.currentSupplies(held).spiritPass(1)
				.offeredBundles(PlayerSupplyState.bundleMap(life1Amb, chaosJunk, power2Salt)).build(),
			PlayerSupplyState.builder()
				.memberId(-102L).displayName("ZebakEnjoyer").accountSharingType(AccountSharingType.MAIN).hasSunKeris(false)
				.currentSupplies(held).spiritPass(1)
				.offeredBundles(PlayerSupplyState.bundleMap(life1Amb, chaos1Salt, power1Salt)).build(),
			PlayerSupplyState.builder()
				.memberId(-103L).displayName("KephriTank").accountSharingType(AccountSharingType.MAIN).hasSunKeris(false)
				.currentSupplies(held).spiritPass(1)
				.offeredBundles(PlayerSupplyState.bundleMap(life2Amb, chaosJunk, power1Salt)).build()
		);
		return new SimulatedRaid(1, invocs, members);
	}

	private SimulatedRaid build425ThreeManNshCcl()
	{
		RaidInvocations invocs = RaidInvocations.builder()
			.supplyInvocation(SupplyInvocation.NEED_SOME_HELP)
			.onADiet(true)
			.raidLevel(425)
			.detectedFromBoard(true)
			.build();

		SupplyVector life2Amb = SupplyVector.builder()
			.add(SupplyType.AMBROSIA, 4).add(SupplyType.NECTAR, 16).add(SupplyType.TEARS, 16).add(SupplyType.SCARAB, 6).build();
		SupplyVector life1Amb = SupplyVector.builder()
			.add(SupplyType.AMBROSIA, 2).add(SupplyType.NECTAR, 12).add(SupplyType.TEARS, 12).add(SupplyType.SCARAB, 4).build();
		SupplyVector power2Salt = SupplyVector.builder().add(SupplyType.SALT, 4).add(SupplyType.ADRENALINE, 2).build();
		SupplyVector power1Salt = SupplyVector.builder().add(SupplyType.SALT, 2).add(SupplyType.ADRENALINE, 2).build();
		SupplyVector chaos2Salt = SupplyVector.builder().add(SupplyType.SALT, 4).add(SupplyType.NECTAR, 8).add(SupplyType.TEARS, 12).build();
		SupplyVector chaos1Salt = SupplyVector.builder().add(SupplyType.SALT, 2).add(SupplyType.NECTAR, 8).add(SupplyType.TEARS, 8).build();
		SupplyVector chaosJunk = SupplyVector.builder().add(SupplyType.NECTAR, 8).add(SupplyType.TEARS, 4).build();
		SupplyVector held = SupplyVector.builder().add(SupplyType.BREW, 12).add(SupplyType.RESTORE, 12).build();

		List<PlayerSupplyState> members = Arrays.asList(
			PlayerSupplyState.builder()
				.memberId(-101L).displayName("You (Sim)").accountSharingType(AccountSharingType.MAIN).hasSunKeris(true)
				.currentSupplies(held).spiritPass(1)
				.offeredBundles(PlayerSupplyState.bundleMap(life1Amb, chaos2Salt, power2Salt)).build(),
			PlayerSupplyState.builder()
				.memberId(-102L).displayName("ZebakEnjoyer").accountSharingType(AccountSharingType.MAIN).hasSunKeris(false)
				.currentSupplies(held).spiritPass(1)
				.offeredBundles(PlayerSupplyState.bundleMap(life1Amb, chaos1Salt, power1Salt)).build(),
			PlayerSupplyState.builder()
				.memberId(-103L).displayName("KephriTank").accountSharingType(AccountSharingType.MAIN).hasSunKeris(false)
				.currentSupplies(held).spiritPass(1)
				.offeredBundles(PlayerSupplyState.bundleMap(life2Amb, chaosJunk, power1Salt)).build()
		);
		return new SimulatedRaid(1, invocs, members);
	}

	private SimulatedRaid build425ThreeMan2AmbSaltTest()
	{
		RaidInvocations invocs = RaidInvocations.builder()
			.supplyInvocation(SupplyInvocation.NEED_SOME_HELP)
			.onADiet(true)
			.raidLevel(425)
			.detectedFromBoard(true)
			.build();

		SupplyVector life2Amb = SupplyVector.builder()
			.add(SupplyType.AMBROSIA, 4).add(SupplyType.NECTAR, 16).add(SupplyType.TEARS, 16).add(SupplyType.SCARAB, 6).build();
		SupplyVector life1Amb = SupplyVector.builder()
			.add(SupplyType.AMBROSIA, 2).add(SupplyType.NECTAR, 12).add(SupplyType.TEARS, 12).add(SupplyType.SCARAB, 4).build();
		SupplyVector power2Salt = SupplyVector.builder().add(SupplyType.SALT, 4).add(SupplyType.ADRENALINE, 2).build();
		SupplyVector power1Salt = SupplyVector.builder().add(SupplyType.SALT, 2).add(SupplyType.ADRENALINE, 2).build();
		SupplyVector chaosJunk = SupplyVector.builder().add(SupplyType.NECTAR, 8).add(SupplyType.TEARS, 4).build();
		SupplyVector held = SupplyVector.builder().add(SupplyType.BREW, 12).add(SupplyType.RESTORE, 12).build();

		// You have BOTH the 2-Amb Life AND the only 2-Salt Power -> must protect Salts (3 total)
		List<PlayerSupplyState> members = Arrays.asList(
			PlayerSupplyState.builder()
				.memberId(-101L).displayName("You (Sim)").accountSharingType(AccountSharingType.MAIN).hasSunKeris(true)
				.currentSupplies(held).spiritPass(1)
				.offeredBundles(PlayerSupplyState.bundleMap(life2Amb, chaosJunk, power2Salt)).build(),
			PlayerSupplyState.builder()
				.memberId(-102L).displayName("ZebakEnjoyer").accountSharingType(AccountSharingType.MAIN).hasSunKeris(false)
				.currentSupplies(held).spiritPass(1)
				.offeredBundles(PlayerSupplyState.bundleMap(life1Amb, chaosJunk, power1Salt)).build(),
			PlayerSupplyState.builder()
				.memberId(-103L).displayName("KephriTank").accountSharingType(AccountSharingType.MAIN).hasSunKeris(false)
				.currentSupplies(held).spiritPass(1)
				.offeredBundles(PlayerSupplyState.bundleMap(life1Amb, chaosJunk, power1Salt)).build()
		);
		return new SimulatedRaid(1, invocs, members);
	}

	private SimulatedRaid build450ThreeManNlhOd()
	{
		RaidInvocations invocs = RaidInvocations.builder()
			.supplyInvocation(SupplyInvocation.NEED_LESS_HELP)
			.onADiet(true)
			.overlyDraining(true)
			.dehydration(false)
			.raidLevel(450)
			.detectedFromBoard(true)
			.build();

		SupplyVector nlhLife2Amb = SupplyVector.builder()
			.add(SupplyType.AMBROSIA, 4).add(SupplyType.NECTAR, 8).add(SupplyType.TEARS, 8).add(SupplyType.SCARAB, 4).build();
		SupplyVector nlhLife1Amb = SupplyVector.builder()
			.add(SupplyType.AMBROSIA, 2).add(SupplyType.NECTAR, 4).add(SupplyType.TEARS, 8).add(SupplyType.SCARAB, 2).build();
		SupplyVector nlhPower = SupplyVector.builder().add(SupplyType.SALT, 2).add(SupplyType.ADRENALINE, 2).build();
		SupplyVector nlhChaosSaltAmb = SupplyVector.builder().add(SupplyType.SALT, 2).add(SupplyType.AMBROSIA, 2).add(SupplyType.NECTAR, 4).build();
		SupplyVector nlhChaosSaltTears = SupplyVector.builder().add(SupplyType.SALT, 2).add(SupplyType.TEARS, 4).add(SupplyType.NECTAR, 4).build();
		SupplyVector nlhChaosJunk = SupplyVector.builder().add(SupplyType.NECTAR, 8).add(SupplyType.TEARS, 4).build();
		SupplyVector held = SupplyVector.builder().add(SupplyType.BREW, 6).add(SupplyType.RESTORE, 18).build();

		List<PlayerSupplyState> members = Arrays.asList(
			PlayerSupplyState.builder()
				.memberId(-101L).displayName("You (Sim)").accountSharingType(AccountSharingType.MAIN).hasSunKeris(true)
				.currentSupplies(held).spiritPass(1)
				.offeredBundles(PlayerSupplyState.bundleMap(nlhLife2Amb, nlhChaosSaltAmb, nlhPower)).build(),
			PlayerSupplyState.builder()
				.memberId(-102L).displayName("ZebakEnjoyer").accountSharingType(AccountSharingType.MAIN).hasSunKeris(true)
				.currentSupplies(held).spiritPass(1)
				.offeredBundles(PlayerSupplyState.bundleMap(nlhLife1Amb, nlhChaosSaltTears, nlhPower)).build(),
			PlayerSupplyState.builder()
				.memberId(-103L).displayName("KephriTank").accountSharingType(AccountSharingType.MAIN).hasSunKeris(true)
				.currentSupplies(held).spiritPass(1)
				.offeredBundles(PlayerSupplyState.bundleMap(nlhLife1Amb, nlhChaosJunk, nlhPower)).build()
		);
		return new SimulatedRaid(1, invocs, members);
	}

	private SimulatedRaid buildDuoNlhOd(int raidLevel)
	{
		RaidInvocations invocs = RaidInvocations.builder()
			.supplyInvocation(SupplyInvocation.NEED_LESS_HELP)
			.onADiet(true)
			.overlyDraining(true)
			.dehydration(false)
			.raidLevel(raidLevel)
			.detectedFromBoard(true)
			.build();

		SupplyVector nlhLife2Amb = SupplyVector.builder()
			.add(SupplyType.AMBROSIA, 4).add(SupplyType.NECTAR, 8).add(SupplyType.TEARS, 8).add(SupplyType.SCARAB, 4).build();
		SupplyVector nlhLife1Amb = SupplyVector.builder()
			.add(SupplyType.AMBROSIA, 2).add(SupplyType.NECTAR, 4).add(SupplyType.TEARS, 8).add(SupplyType.SCARAB, 2).build();
		SupplyVector nlhPower = SupplyVector.builder().add(SupplyType.SALT, 2).add(SupplyType.ADRENALINE, 2).build();
		SupplyVector nlhChaosSaltTears = SupplyVector.builder().add(SupplyType.SALT, 2).add(SupplyType.TEARS, 4).add(SupplyType.NECTAR, 4).build();
		SupplyVector nlhChaosJunk = SupplyVector.builder().add(SupplyType.NECTAR, 8).add(SupplyType.TEARS, 4).build();
		SupplyVector held = SupplyVector.builder().add(SupplyType.BREW, 6).add(SupplyType.RESTORE, 18).build();

		List<PlayerSupplyState> members = Arrays.asList(
			PlayerSupplyState.builder()
				.memberId(-101L).displayName("You (Sim)").accountSharingType(AccountSharingType.MAIN).hasSunKeris(true)
				.currentSupplies(held).spiritPass(1)
				.offeredBundles(PlayerSupplyState.bundleMap(nlhLife2Amb, nlhChaosSaltTears, nlhPower)).build(),
			PlayerSupplyState.builder()
				.memberId(-102L).displayName("DuoPartner").accountSharingType(AccountSharingType.MAIN).hasSunKeris(true)
				.currentSupplies(held).spiritPass(1)
				.offeredBundles(PlayerSupplyState.bundleMap(nlhLife1Amb, nlhChaosJunk, nlhPower)).build()
		);
		return new SimulatedRaid(1, invocs, members);
	}

	private SimulatedRaid build500ThreeManNhnDehy()
	{
		RaidInvocations invocs = RaidInvocations.builder()
			.supplyInvocation(SupplyInvocation.NO_HELP_NEEDED)
			.onADiet(true)
			.dehydration(true)
			.overlyDraining(true)
			.raidLevel(500)
			.detectedFromBoard(true)
			.build();

		SupplyVector nhnLife = SupplyVector.builder()
			.add(SupplyType.AMBROSIA, 1).add(SupplyType.NECTAR, 4).add(SupplyType.TEARS, 8).add(SupplyType.SCARAB, 4).build();
		SupplyVector nhnPower = SupplyVector.builder().add(SupplyType.SALT, 2).add(SupplyType.ADRENALINE, 2).build();
		SupplyVector nhnChaosSaltTears = SupplyVector.builder().add(SupplyType.SALT, 2).add(SupplyType.TEARS, 4).build();
		SupplyVector nhnChaosLow = SupplyVector.builder().add(SupplyType.NECTAR, 4).build();
		SupplyVector held = SupplyVector.builder().add(SupplyType.RESTORE, 20).add(SupplyType.PRAYER_REGEN, 4).build();

		List<PlayerSupplyState> members = Arrays.asList(
			PlayerSupplyState.builder()
				.memberId(-101L).displayName("You (Sim)").accountSharingType(AccountSharingType.MAIN).hasSunKeris(true)
				.currentSupplies(held).spiritPass(1)
				.offeredBundles(PlayerSupplyState.bundleMap(nhnLife, nhnChaosSaltTears, nhnPower)).build(),
			PlayerSupplyState.builder()
				.memberId(-102L).displayName("ShadowDps").accountSharingType(AccountSharingType.MAIN).hasSunKeris(true)
				.currentSupplies(held).spiritPass(1)
				.offeredBundles(PlayerSupplyState.bundleMap(nhnLife, nhnChaosLow, nhnPower)).build(),
			PlayerSupplyState.builder()
				.memberId(-103L).displayName("BgsSpec").accountSharingType(AccountSharingType.MAIN).hasSunKeris(true)
				.currentSupplies(held).spiritPass(1)
				.offeredBundles(PlayerSupplyState.bundleMap(nhnLife, nhnChaosLow, nhnPower)).build()
		);
		return new SimulatedRaid(1, invocs, members);
	}

	private SimulatedRaid buildFourManBalancedSpirit1()
	{
		RaidInvocations invocs = RaidInvocations.builder()
			.supplyInvocation(SupplyInvocation.NEED_SOME_HELP)
			.raidLevel(350)
			.detectedFromBoard(true)
			.build();

		SupplyVector life = SupplyVector.builder()
			.add(SupplyType.NECTAR, 16)
			.add(SupplyType.TEARS, 16)
			.add(SupplyType.AMBROSIA, 2)
			.add(SupplyType.SCARAB, 4)
			.add(SupplyType.SILK, 2)
			.build();
		SupplyVector power = SupplyVector.builder()
			.add(SupplyType.SALT, 4)
			.add(SupplyType.ADRENALINE, 2)
			.build();
		SupplyVector avgChaos = SupplyVector.builder()
			.add(SupplyType.NECTAR, 12)
			.add(SupplyType.TEARS, 8)
			.add(SupplyType.SALT, 2)
			.build();
		SupplyVector godChaos = SupplyVector.builder()
			.add(SupplyType.SALT, 4)
			.add(SupplyType.AMBROSIA, 2)
			.add(SupplyType.TEARS, 12)
			.add(SupplyType.NECTAR, 8)
			.build();

		List<PlayerSupplyState> members = Arrays.asList(
			PlayerSupplyState.builder()
				.memberId(-101L).displayName("You (Sim)")
				.accountSharingType(AccountSharingType.MAIN).hasSunKeris(true)
				.currentSupplies(SupplyVector.builder().add(SupplyType.BREW, 8).add(SupplyType.RESTORE, 12).build())
				.spiritPass(1)
				.offeredBundles(PlayerSupplyState.bundleMap(life, godChaos, power))
				.build(),
			PlayerSupplyState.builder()
				.memberId(-102L).displayName("ZebakEnjoyer")
				.accountSharingType(AccountSharingType.MAIN).hasSunKeris(false)
				.currentSupplies(SupplyVector.builder().add(SupplyType.BREW, 12).add(SupplyType.RESTORE, 8).build())
				.spiritPass(1)
				.offeredBundles(PlayerSupplyState.bundleMap(life, avgChaos, power))
				.build(),
			PlayerSupplyState.builder()
				.memberId(-103L).displayName("KephriTank")
				.accountSharingType(AccountSharingType.MAIN).hasSunKeris(false)
				.currentSupplies(SupplyVector.builder().add(SupplyType.BREW, 4).add(SupplyType.RESTORE, 8).build())
				.spiritPass(1)
				.offeredBundles(PlayerSupplyState.bundleMap(life, avgChaos, power))
				.build(),
			PlayerSupplyState.builder()
				.memberId(-104L).displayName("RedXEnjoyer")
				.accountSharingType(AccountSharingType.MAIN).hasSunKeris(false)
				.currentSupplies(SupplyVector.builder().add(SupplyType.BREW, 8).add(SupplyType.RESTORE, 12).build())
				.spiritPass(1)
				.offeredBundles(PlayerSupplyState.bundleMap(life, avgChaos, power))
				.build()
		);
		return new SimulatedRaid(1, invocs, members);
	}

	private SimulatedRaid buildFourManDehy450()
	{
		RaidInvocations invocs = RaidInvocations.builder()
			.supplyInvocation(SupplyInvocation.NO_HELP_NEEDED)
			.dehydration(true)
			.onADiet(true)
			.overlyDraining(true)
			.raidLevel(450)
			.detectedFromBoard(true)
			.build();

		SupplyVector nhnLife = SupplyVector.builder()
			.add(SupplyType.NECTAR, 4)
			.add(SupplyType.TEARS, 8)
			.add(SupplyType.AMBROSIA, 1)
			.add(SupplyType.SCARAB, 4)
			.build();
		SupplyVector nhnPower = SupplyVector.builder()
			.add(SupplyType.SALT, 2)
			.add(SupplyType.ADRENALINE, 2)
			.build();
		SupplyVector nhnChaosLow = SupplyVector.builder()
			.add(SupplyType.NECTAR, 4)
			.add(SupplyType.TEARS, 4)
			.build();
		SupplyVector nhnChaosSaltTears = SupplyVector.builder()
			.add(SupplyType.SALT, 2)
			.add(SupplyType.TEARS, 8)
			.add(SupplyType.ADRENALINE, 2)
			.build();

		List<PlayerSupplyState> members = Arrays.asList(
			PlayerSupplyState.builder()
				.memberId(-101L).displayName("You (Sim)")
				.accountSharingType(AccountSharingType.MAIN).hasSunKeris(true)
				.currentSupplies(SupplyVector.builder().add(SupplyType.RESTORE, 16).add(SupplyType.PRAYER_REGEN, 4).build())
				.spiritPass(1)
				.offeredBundles(PlayerSupplyState.bundleMap(nhnLife, nhnChaosSaltTears, nhnPower))
				.build(),
			PlayerSupplyState.builder()
				.memberId(-102L).displayName("SunKerisHealer")
				.accountSharingType(AccountSharingType.MAIN).hasSunKeris(true)
				.currentSupplies(SupplyVector.builder().add(SupplyType.RESTORE, 12).build())
				.spiritPass(1)
				.offeredBundles(PlayerSupplyState.bundleMap(nhnLife, nhnChaosLow, nhnPower))
				.build(),
			PlayerSupplyState.builder()
				.memberId(-103L).displayName("ShadowDps")
				.accountSharingType(AccountSharingType.MAIN).hasSunKeris(false)
				.currentSupplies(SupplyVector.builder().add(SupplyType.RESTORE, 10).build())
				.spiritPass(1)
				.offeredBundles(PlayerSupplyState.bundleMap(nhnLife, nhnChaosLow, nhnPower))
				.build(),
			PlayerSupplyState.builder()
				.memberId(-104L).displayName("BgsSpec")
				.accountSharingType(AccountSharingType.MAIN).hasSunKeris(false)
				.currentSupplies(SupplyVector.builder().add(SupplyType.RESTORE, 8).build())
				.spiritPass(1)
				.offeredBundles(PlayerSupplyState.bundleMap(nhnLife, nhnChaosLow, nhnPower))
				.build()
		);
		return new SimulatedRaid(1, invocs, members);
	}

	private SimulatedRaid buildThreeManMixedIronmanSpirit2()
	{
		RaidInvocations invocs = RaidInvocations.builder()
			.supplyInvocation(SupplyInvocation.NEED_LESS_HELP)
			.raidLevel(350)
			.detectedFromBoard(true)
			.build();

		SupplyVector life = SupplyVector.builder()
			.add(SupplyType.NECTAR, 8)
			.add(SupplyType.TEARS, 8)
			.add(SupplyType.AMBROSIA, 2)
			.add(SupplyType.SCARAB, 2)
			.add(SupplyType.SILK, 2)
			.build();
		SupplyVector chaos = SupplyVector.builder()
			.add(SupplyType.NECTAR, 4)
			.add(SupplyType.TEARS, 4)
			.add(SupplyType.SALT, 2)
			.build();
		SupplyVector power = SupplyVector.builder()
			.add(SupplyType.SALT, 2)
			.add(SupplyType.ADRENALINE, 2)
			.build();

		List<PlayerSupplyState> members = Arrays.asList(
			PlayerSupplyState.builder()
				.memberId(-101L).displayName("You (Main)")
				.accountSharingType(AccountSharingType.MAIN).hasSunKeris(false)
				.currentSupplies(SupplyVector.builder().add(SupplyType.BREW, 4).add(SupplyType.RESTORE, 8).build())
				.spiritPass(2)
				.offeredBundles(PlayerSupplyState.bundleMap(life, chaos, power))
				.build(),
			PlayerSupplyState.builder()
				.memberId(-102L).displayName("Buddy (GIM)")
				.accountSharingType(AccountSharingType.GIM).gimGroupName("GIM Squad").hasSunKeris(true)
				.currentSupplies(SupplyVector.builder().add(SupplyType.AMBROSIA, 2).add(SupplyType.RESTORE, 6).build())
				.spiritPass(2)
				.offeredBundles(PlayerSupplyState.bundleMap(life, chaos, power))
				.build(),
			PlayerSupplyState.builder()
				.memberId(-103L).displayName("SoloBTW (IM)")
				.accountSharingType(AccountSharingType.IRON).hasSunKeris(false)
				.currentSupplies(SupplyVector.builder().add(SupplyType.AMBROSIA, 4).add(SupplyType.SALT, 2).add(SupplyType.BREW, 8).add(SupplyType.RESTORE, 10).build())
				.spiritPass(2)
				.offeredBundles(PlayerSupplyState.bundleMap(life, chaos, power))
				.build()
		);
		return new SimulatedRaid(2, invocs, members);
	}

	private SimulatedRaid buildTwoManWaiting()
	{
		RaidInvocations invocs = RaidInvocations.builder()
			.supplyInvocation(SupplyInvocation.NONE)
			.raidLevel(300)
			.detectedFromBoard(true)
			.build();

		SupplyVector life = SupplyVector.builder()
			.add(SupplyType.NECTAR, 20).add(SupplyType.TEARS, 20).add(SupplyType.AMBROSIA, 4).add(SupplyType.SCARAB, 4).add(SupplyType.SILK, 4).build();
		SupplyVector chaos = SupplyVector.builder()
			.add(SupplyType.NECTAR, 12).add(SupplyType.TEARS, 8).add(SupplyType.SALT, 2).build();
		SupplyVector power = SupplyVector.builder()
			.add(SupplyType.SALT, 4).add(SupplyType.ADRENALINE, 2).build();

		List<PlayerSupplyState> members = Arrays.asList(
			PlayerSupplyState.builder()
				.memberId(-101L).displayName("You (Sim)")
				.accountSharingType(AccountSharingType.MAIN)
				.currentSupplies(SupplyVector.builder().add(SupplyType.BREW, 8).add(SupplyType.RESTORE, 8).build())
				.spiritPass(1)
				.offeredBundles(PlayerSupplyState.bundleMap(life, chaos, power))
				.build(),
			PlayerSupplyState.builder()
				.memberId(-102L).displayName("LateTeammate")
				.accountSharingType(AccountSharingType.MAIN)
				.currentSupplies(SupplyVector.builder().add(SupplyType.BREW, 4).add(SupplyType.RESTORE, 8).build())
				.spiritPass(0)
				.offeredBundles(Collections.emptyMap())
				.build()
		);
		return new SimulatedRaid(1, invocs, members);
	}
}
