package com.toasupplyoptimizer.solver;

import com.toasupplyoptimizer.model.BundleType;
import com.toasupplyoptimizer.model.OptimizerPreferences;
import com.toasupplyoptimizer.model.PlayerSupplyState;
import com.toasupplyoptimizer.model.RaidInvocations;
import com.toasupplyoptimizer.model.SupplyVector;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

/**
 * Exact group supply optimizer for Tombs of Amascut Helpful Spirit selections.
 *
 * <ul>
 *   <li>Partitions players by {@code shareGroupId} so shareable pools optimize jointly while Ironmen optimize individually.</li>
 *   <li>At Spirit #2: runs exact exhaustive search across all 3^N combinations.</li>
 *   <li>At Spirit #1: runs two-stage stochastic lookahead over Spirit #2 roll scenarios with CVaR risk aversion.</li>
 * </ul>
 */
public class GroupSupplySolver
{
	private static final BundleType[] ALL_BUNDLES = BundleType.values();
	private static final int TOP_RESULTS_TO_RETURN = 3;
	private static final int SPIRIT1_SCENARIO_COUNT = 160;
	private static final int SPIRIT1_BEAM_CANDIDATES = 24;

	private final UtilityScorer scorer;
	private final Spirit2DistributionModel spirit2Model;
	private final DropPlanGenerator dropPlanGenerator;

	public GroupSupplySolver()
	{
		this(new UtilityScorer(), new Spirit2DistributionModel(), new DropPlanGenerator());
	}

	public GroupSupplySolver(
		UtilityScorer scorer,
		Spirit2DistributionModel spirit2Model,
		DropPlanGenerator dropPlanGenerator
	)
	{
		this.scorer = scorer;
		this.spirit2Model = spirit2Model;
		this.dropPlanGenerator = dropPlanGenerator;
	}

	public OptimizationResult solve(
		List<PlayerSupplyState> allPlayers,
		int spiritPass,
		RaidInvocations invocations,
		OptimizerPreferences prefs
	)
	{
		return solve(allPlayers, spiritPass, invocations, prefs, () -> false);
	}

	public OptimizationResult solve(
		List<PlayerSupplyState> allPlayers,
		int spiritPass,
		RaidInvocations invocations,
		OptimizerPreferences prefs,
		BooleanSupplier cancelled
	)
	{
		long startNs = System.nanoTime();
		BooleanSupplier isCancelled = cancelled == null ? () -> false : cancelled;
		if (allPlayers == null || allPlayers.isEmpty() || spiritPass <= 0 || isCancelled.getAsBoolean())
		{
			return OptimizationResult.builder()
				.spiritPass(spiritPass)
				.scannedCount(0)
				.totalPartyCount(allPlayers == null ? 0 : allPlayers.size())
				.rankedPlans(Collections.emptyList())
				.solveTimeMs(0)
				.build();
		}

		List<PlayerSupplyState> scanned = new ArrayList<>();
		for (PlayerSupplyState p : allPlayers)
		{
			// Skip uninitialized placeholder teammates until their inventory/account-type has synced
			if (!p.isInventorySynced())
			{
				continue;
			}
			// Require spiritPass match on claimedBundle so stale Spirit #1 claims never leak into Spirit #2
			boolean claimedThisPass = p.getSpiritPass() == spiritPass && p.getClaimedBundle() != null;
			if (p.hasScannedSpirit(spiritPass) || claimedThisPass)
			{
				scanned.add(p);
			}
		}
		// Canonical ordering by memberId ensures every client in the party computes the exact same
		// bundle picks, tie-breaks, Spirit #2 scenario slots, and drop plan!
		scanned.sort(Comparator.comparingLong(PlayerSupplyState::getMemberId));

		// OSRS ToA hard party cap is 8; guard against oversized clan RuneLite parties blowing up 3^N
		if (scanned.size() > 8)
		{
			scanned = new ArrayList<>(scanned.subList(0, 8));
		}

		if (scanned.isEmpty())
		{
			return OptimizationResult.builder()
				.spiritPass(spiritPass)
				.scannedCount(0)
				.totalPartyCount(allPlayers.size())
				.rankedPlans(Collections.emptyList())
				.solveTimeMs(0)
				.build();
		}

		// Analyze exact OSRS sharing topology (Mains clique, GIM group cliques, Ironman singletons)
		DirectedSharingModel.PartyTopology topology = DirectedSharingModel.analyze(scanned);

		List<OptimizationResult.CandidatePlan> rankedPlans = new ArrayList<>();
		if (topology.hasDirectedCrossFlow())
		{
			// Mixed Main + (GIM / Ironman) party: solve jointly with exact directed surplus transfers (donor -> Main)
			List<GroupCandidate> solved = (spiritPass == 1)
				? solveMixedPartySpirit1(topology, invocations, prefs, isCancelled)
				: solveMixedPartySpirit2(topology, invocations, prefs, isCancelled);

			if (isCancelled.getAsBoolean())
			{
				return emptyCancelledResult(spiritPass, scanned.size(), allPlayers.size(), startNs);
			}

			for (int i = 0; i < Math.min(TOP_RESULTS_TO_RETURN, solved.size()); i++)
			{
				GroupCandidate gc = solved.get(i);
				List<DropPlanGenerator.DropTransfer> allDrops = dropPlanGenerator.generatePlan(
					scanned, gc.picks, invocations, prefs, spiritPass == 1);
				String note = buildSummaryNote(spiritPass, gc.targetHitChance, allDrops.size(), invocations);
				rankedPlans.add(OptimizationResult.CandidatePlan.builder()
					.picksByMemberId(Collections.unmodifiableMap(gc.picks))
					.totalScore(gc.score)
					.wardensTargetHitChance(gc.targetHitChance)
					.postPickTotalSupplies(gc.postPickPool)
					.expectedFinalSupplies(gc.expectedFinalPool)
					.dropPlan(Collections.unmodifiableList(allDrops))
					.summaryNote(note)
					.build());
			}
		}
		else
		{
			// Independent cliques (all Mains, all same-group GIMs, all IMs, or GIM+IM with no Mains)
			List<List<PlayerSupplyState>> groups = topology.getAllComponents();
			// Solve each independent group for its top-K candidate assignments
			List<List<GroupCandidate>> groupSolutions = new ArrayList<>(groups.size());
			for (List<PlayerSupplyState> group : groups)
			{
				if (isCancelled.getAsBoolean())
				{
					return emptyCancelledResult(spiritPass, scanned.size(), allPlayers.size(), startNs);
				}
				List<GroupCandidate> solved = (spiritPass == 1)
					? solveSpirit1Group(group, spiritPass, invocations, prefs, isCancelled)
					: solveSpirit2Group(group, spiritPass, invocations, prefs, isCancelled);
				groupSolutions.add(solved);
			}

			if (isCancelled.getAsBoolean())
			{
				return emptyCancelledResult(spiritPass, scanned.size(), allPlayers.size(), startNs);
			}

			List<CombinedGroupCandidate> combined = combineGroupSolutions(groupSolutions);
			for (int i = 0; i < Math.min(TOP_RESULTS_TO_RETURN, combined.size()); i++)
			{
				CombinedGroupCandidate c = combined.get(i);
				Map<Long, BundleType> picksMap = new LinkedHashMap<>();
				SupplyVector postPickTotal = SupplyVector.EMPTY;
				SupplyVector expectedFinalTotal = SupplyVector.EMPTY;

				for (int g = 0; g < groups.size(); g++)
				{
					GroupCandidate gc = c.groupCandidates.get(g);
					picksMap.putAll(gc.picks);
					postPickTotal = postPickTotal.add(gc.postPickPool);
					expectedFinalTotal = expectedFinalTotal.add(gc.expectedFinalPool);
				}

				List<DropPlanGenerator.DropTransfer> allDrops = dropPlanGenerator.generatePlan(
					scanned, picksMap, invocations, prefs, spiritPass == 1);
				String note = buildSummaryNote(spiritPass, c.targetHitChance, allDrops.size(), invocations);
				rankedPlans.add(OptimizationResult.CandidatePlan.builder()
					.picksByMemberId(Collections.unmodifiableMap(picksMap))
					.totalScore(c.totalScore)
					.wardensTargetHitChance(c.targetHitChance)
					.postPickTotalSupplies(postPickTotal)
					.expectedFinalSupplies(expectedFinalTotal)
					.dropPlan(Collections.unmodifiableList(allDrops))
					.summaryNote(note)
					.build());
			}
		}

		long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
		return OptimizationResult.builder()
			.spiritPass(spiritPass)
			.scannedCount(scanned.size())
			.totalPartyCount(allPlayers.size())
			.rankedPlans(Collections.unmodifiableList(rankedPlans))
			.solveTimeMs(elapsedMs)
			.build();
	}

	private static OptimizationResult emptyCancelledResult(int spiritPass, int scanned, int total, long startNs)
	{
		return OptimizationResult.builder()
			.spiritPass(spiritPass)
			.scannedCount(scanned)
			.totalPartyCount(total)
			.rankedPlans(Collections.emptyList())
			.solveTimeMs((System.nanoTime() - startNs) / 1_000_000L)
			.build();
	}

	private List<GroupCandidate> solveSpirit2Group(
		List<PlayerSupplyState> group,
		int spiritPass,
		RaidInvocations invocations,
		OptimizerPreferences prefs,
		BooleanSupplier cancelled
	)
	{
		int n = group.size();
		SupplyVector basePool = sumCurrentSupplies(group);
		BundleType[][] choicesPerPlayer = availableChoices(group, spiritPass);
		BundleType[] currentPick = new BundleType[n];
		List<GroupCandidate> allCandidates = new ArrayList<>();

		enumerateSpirit2(0, n, group, basePool, choicesPerPlayer, currentPick, invocations, prefs, allCandidates, cancelled);

		allCandidates.sort(Comparator.comparingDouble((GroupCandidate c) -> c.score).reversed());
		return allCandidates.subList(0, Math.min(TOP_RESULTS_TO_RETURN, allCandidates.size()));
	}

	private void enumerateSpirit2(
		int idx,
		int n,
		List<PlayerSupplyState> group,
		SupplyVector runningPool,
		BundleType[][] choicesPerPlayer,
		BundleType[] currentPick,
		RaidInvocations invocations,
		OptimizerPreferences prefs,
		List<GroupCandidate> out,
		BooleanSupplier cancelled
	)
	{
		if (cancelled.getAsBoolean())
		{
			return;
		}
		if (idx == n)
		{
			double util = scorer.scoreWardensPool(runningPool, group, invocations, prefs);
			int drops = dropPlanGenerator.estimateDropCount(group, currentPick, invocations);
			double adjusted = util - (drops * prefs.getDropFrictionPenalty());
			boolean hitsMin = scorer.meetsWardensMinimums(runningPool, group, invocations, prefs);

			out.add(new GroupCandidate(
				toPickMap(group, currentPick),
				adjusted,
				hitsMin ? 1.0 : 0.0,
				runningPool,
				runningPool
			));
			return;
		}

		PlayerSupplyState player = group.get(idx);
		for (BundleType bundle : choicesPerPlayer[idx])
		{
			currentPick[idx] = bundle;
			SupplyVector nextPool = runningPool.add(player.getPendingOfferGain(bundle));
			enumerateSpirit2(idx + 1, n, group, nextPool, choicesPerPlayer, currentPick, invocations, prefs, out, cancelled);
		}
	}

	private List<GroupCandidate> solveSpirit1Group(
		List<PlayerSupplyState> group,
		int spiritPass,
		RaidInvocations invocations,
		OptimizerPreferences prefs,
		BooleanSupplier cancelled
	)
	{
		int n = group.size();
		SupplyVector basePool = sumCurrentSupplies(group);
		BundleType[][] choicesPerPlayer = availableChoices(group, spiritPass);
		BundleType[] currentPick = new BundleType[n];

		// Step 1: Fast expected-value screening of all 3^N Spirit #1 assignments
		Map<BundleType, SupplyVector> expectedS2Offer = spirit2Model.expectedOffer(invocations);
		List<Spirit1Candidate> screened = new ArrayList<>();
		enumerateSpirit1Screen(0, n, group, basePool, choicesPerPlayer, currentPick, expectedS2Offer, invocations, prefs, screened, cancelled);
		if (cancelled.getAsBoolean())
		{
			return Collections.emptyList();
		}

		screened.sort(Comparator.comparingDouble((Spirit1Candidate c) -> c.quickScore).reversed());
		int evalCount = Math.min(SPIRIT1_BEAM_CANDIDATES, screened.size());

		// Step 2: Generate deterministic Monte Carlo Spirit #2 scenarios for the group
		List<Spirit2DistributionModel.Scenario> scenarios = spirit2Model.generateScenarios(
			invocations,
			n,
			SPIRIT1_SCENARIO_COUNT,
			Spirit2DistributionModel.DEFAULT_SEED
		);

		double alpha = Math.max(0.0, Math.min(1.0, prefs.getRiskAversion()));
		double[] scenarioScores = new double[scenarios.size()];
		List<GroupCandidate> evaluated = new ArrayList<>(evalCount);

		for (int cIdx = 0; cIdx < evalCount; cIdx++)
		{
			if (cancelled.getAsBoolean())
			{
				return Collections.emptyList();
			}
			Spirit1Candidate cand = screened.get(cIdx);
			SupplyVector afterPaths34 = scorer.projectAfterPaths3And4(cand.postSpirit1Pool, group, invocations, prefs);

			double sumScore = 0.0;
			int hits = 0;
			long[] sumFinalDoses = new long[SupplyVector.SIZE];

			for (int s = 0; s < scenarios.size(); s++)
			{
				Spirit2DistributionModel.Scenario scenario = scenarios.get(s);
				Spirit2Best bestS2 = solveBestSpirit2ForScenario(afterPaths34, group, scenario, invocations, prefs);
				scenarioScores[s] = bestS2.score;
				sumScore += bestS2.score;
				if (bestS2.hitsMin)
				{
					hits++;
				}
				int[] arr = bestS2.finalPool.toArray();
				for (int k = 0; k < SupplyVector.SIZE; k++)
				{
					sumFinalDoses[k] += arr[k];
				}
			}

			double meanS2 = sumScore / scenarios.size();
			Arrays.sort(scenarioScores);
			int tailCount = Math.max(1, scenarios.size() / 5); // Worst 20% CVaR
			double tailSum = 0.0;
			for (int t = 0; t < tailCount; t++)
			{
				tailSum += scenarioScores[t];
			}
			double cvar20 = tailSum / tailCount;

			double riskAdjustedS2 = (1.0 - alpha) * meanS2 + alpha * cvar20;
			double totalScore = cand.midRaidScore + riskAdjustedS2 - (cand.dropCount * prefs.getDropFrictionPenalty());
			double hitChance = (double) hits / scenarios.size();

			int[] avgFinal = new int[SupplyVector.SIZE];
			for (int k = 0; k < SupplyVector.SIZE; k++)
			{
				avgFinal[k] = (int) Math.round((double) sumFinalDoses[k] / scenarios.size());
			}

			evaluated.add(new GroupCandidate(
				toPickMap(group, cand.picks),
				totalScore,
				hitChance,
				cand.postSpirit1Pool,
				SupplyVector.fromArray(avgFinal)
			));
		}

		evaluated.sort(Comparator.comparingDouble((GroupCandidate c) -> c.score).reversed());
		return evaluated.subList(0, Math.min(TOP_RESULTS_TO_RETURN, evaluated.size()));
	}

	private void enumerateSpirit1Screen(
		int idx,
		int n,
		List<PlayerSupplyState> group,
		SupplyVector runningPool,
		BundleType[][] choicesPerPlayer,
		BundleType[] currentPick,
		Map<BundleType, SupplyVector> expectedS2Offer,
		RaidInvocations invocations,
		OptimizerPreferences prefs,
		List<Spirit1Candidate> out,
		BooleanSupplier cancelled
	)
	{
		if (cancelled.getAsBoolean())
		{
			return;
		}
		if (idx == n)
		{
			double midScore = scorer.scoreMidRaidImmediate(runningPool, group, invocations, prefs);
			SupplyVector projected = scorer.projectAfterPaths3And4(runningPool, group, invocations, prefs);

			// Fast greedy expected Spirit #2 response for quick upper-bound screening
			SupplyVector greedyFinal = projected;
			for (int p = 0; p < n; p++)
			{
				BundleType bestB = BundleType.LIFE;
				double bestScore = Double.NEGATIVE_INFINITY;
				for (BundleType b : ALL_BUNDLES)
				{
					double sc = scorer.scoreWardensPool(greedyFinal.add(expectedS2Offer.get(b)), group, invocations, prefs);
					if (sc > bestScore)
					{
						bestScore = sc;
						bestB = b;
					}
				}
				greedyFinal = greedyFinal.add(expectedS2Offer.get(bestB));
			}
			double approxS2 = scorer.scoreWardensPool(greedyFinal, group, invocations, prefs);
			int drops = dropPlanGenerator.estimateDropCount(group, currentPick, invocations);

			out.add(new Spirit1Candidate(
				Arrays.copyOf(currentPick, n),
				runningPool,
				midScore,
				midScore + approxS2 - (drops * prefs.getDropFrictionPenalty()),
				drops
			));
			return;
		}

		PlayerSupplyState player = group.get(idx);
		for (BundleType bundle : choicesPerPlayer[idx])
		{
			currentPick[idx] = bundle;
			SupplyVector nextPool = runningPool.add(player.getPendingOfferGain(bundle));
			enumerateSpirit1Screen(idx + 1, n, group, nextPool, choicesPerPlayer, currentPick, expectedS2Offer, invocations, prefs, out, cancelled);
		}
	}

	/**
	 * Inner Spirit #2 response inside a sampled scenario:
	 * exact 3^N search for N <= 4, fast sequential greedy + 1-opt polish for N >= 5 (keeps 8-man < 40ms).
	 */
	private Spirit2Best solveBestSpirit2ForScenario(
		SupplyVector startingPool,
		List<PlayerSupplyState> group,
		Spirit2DistributionModel.Scenario scenario,
		RaidInvocations invocations,
		OptimizerPreferences prefs
	)
	{
		int n = group.size();
		if (n <= 4)
		{
			Spirit2Best[] best = new Spirit2Best[]{new Spirit2Best(Double.NEGATIVE_INFINITY, false, startingPool)};
			enumerateScenarioExact(0, n, startingPool, group, scenario, invocations, prefs, best);
			return best[0];
		}

		// Fast greedy + 1-opt coordinate ascent for larger raids (N = 5..8)
		BundleType[] picks = new BundleType[n];
		SupplyVector pool = startingPool;
		for (int i = 0; i < n; i++)
		{
			Map<BundleType, SupplyVector> offers = scenario.getOfferForPlayer(i);
			BundleType bestB = BundleType.POWER;
			double bestSc = Double.NEGATIVE_INFINITY;
			for (BundleType b : ALL_BUNDLES)
			{
				double sc = scorer.scoreWardensPool(pool.add(offers.get(b)), group, invocations, prefs);
				if (sc > bestSc)
				{
					bestSc = sc;
					bestB = b;
				}
			}
			picks[i] = bestB;
			pool = pool.add(offers.get(bestB));
		}

		// 1-opt refinement pass
		double bestScore = scorer.scoreWardensPool(pool, group, invocations, prefs);
		for (int i = 0; i < n; i++)
		{
			Map<BundleType, SupplyVector> offers = scenario.getOfferForPlayer(i);
			SupplyVector withoutI = pool.subtractClamped(offers.get(picks[i]));
			for (BundleType b : ALL_BUNDLES)
			{
				if (b == picks[i])
				{
					continue;
				}
				SupplyVector candidatePool = withoutI.add(offers.get(b));
				double sc = scorer.scoreWardensPool(candidatePool, group, invocations, prefs);
				if (sc > bestScore)
				{
					bestScore = sc;
					picks[i] = b;
					pool = candidatePool;
				}
			}
		}

		boolean hits = scorer.meetsWardensMinimums(pool, group, invocations, prefs);
		return new Spirit2Best(bestScore, hits, pool);
	}

	private void enumerateScenarioExact(
		int idx,
		int n,
		SupplyVector runningPool,
		List<PlayerSupplyState> group,
		Spirit2DistributionModel.Scenario scenario,
		RaidInvocations invocations,
		OptimizerPreferences prefs,
		Spirit2Best[] best
	)
	{
		if (idx == n)
		{
			double sc = scorer.scoreWardensPool(runningPool, group, invocations, prefs);
			if (sc > best[0].score)
			{
				boolean hits = scorer.meetsWardensMinimums(runningPool, group, invocations, prefs);
				best[0] = new Spirit2Best(sc, hits, runningPool);
			}
			return;
		}

		Map<BundleType, SupplyVector> offers = scenario.getOfferForPlayer(idx);
		for (BundleType b : ALL_BUNDLES)
		{
			enumerateScenarioExact(idx + 1, n, runningPool.add(offers.get(b)), group, scenario, invocations, prefs, best);
		}
	}

	// ==================== Mixed-Party Directed Solver (Main + GIM / Ironman) ====================

	private List<GroupCandidate> solveMixedPartySpirit2(
		DirectedSharingModel.PartyTopology topology,
		RaidInvocations invocations,
		OptimizerPreferences prefs,
		BooleanSupplier cancelled
	)
	{
		List<PlayerSupplyState> players = topology.getOrderedPlayers();
		int n = players.size();
		SupplyVector[] baseCompPools = sumComponentBaseSupplies(topology);
		BundleType[][] choicesPerPlayer = availableChoices(players, 2);
		BundleType[] currentPick = new BundleType[n];
		List<GroupCandidate> allCandidates = new ArrayList<>();

		enumerateMixedSpirit2(0, n, topology, baseCompPools, choicesPerPlayer, currentPick, invocations, prefs, allCandidates, cancelled);

		allCandidates.sort(Comparator.comparingDouble((GroupCandidate c) -> c.score).reversed());
		return allCandidates.subList(0, Math.min(TOP_RESULTS_TO_RETURN, allCandidates.size()));
	}

	private void enumerateMixedSpirit2(
		int idx,
		int n,
		DirectedSharingModel.PartyTopology topology,
		SupplyVector[] runningCompPools,
		BundleType[][] choicesPerPlayer,
		BundleType[] currentPick,
		RaidInvocations invocations,
		OptimizerPreferences prefs,
		List<GroupCandidate> out,
		BooleanSupplier cancelled
	)
	{
		if (cancelled.getAsBoolean())
		{
			return;
		}
		if (idx == n)
		{
			MixedScore eval = evaluateMixedWardens(runningCompPools, topology, invocations, prefs);
			int drops = dropPlanGenerator.estimateMixedDropCount(topology, currentPick, invocations, prefs, false);
			double adjusted = eval.score - (drops * prefs.getDropFrictionPenalty());
			SupplyVector totalPool = sumAllVectors(runningCompPools);

			out.add(new GroupCandidate(
				toPickMap(topology.getOrderedPlayers(), currentPick),
				adjusted,
				eval.hitsMin ? 1.0 : 0.0,
				totalPool,
				totalPool
			));
			return;
		}

		PlayerSupplyState player = topology.getOrderedPlayers().get(idx);
		int compIdx = topology.getComponentIndexForPlayer(idx);
		SupplyVector prevComp = runningCompPools[compIdx];
		for (BundleType bundle : choicesPerPlayer[idx])
		{
			currentPick[idx] = bundle;
			runningCompPools[compIdx] = prevComp.add(player.getPendingOfferGain(bundle));
			enumerateMixedSpirit2(idx + 1, n, topology, runningCompPools, choicesPerPlayer, currentPick, invocations, prefs, out, cancelled);
		}
		runningCompPools[compIdx] = prevComp;
	}

	private List<GroupCandidate> solveMixedPartySpirit1(
		DirectedSharingModel.PartyTopology topology,
		RaidInvocations invocations,
		OptimizerPreferences prefs,
		BooleanSupplier cancelled
	)
	{
		List<PlayerSupplyState> players = topology.getOrderedPlayers();
		int n = players.size();
		SupplyVector[] baseCompPools = sumComponentBaseSupplies(topology);
		BundleType[][] choicesPerPlayer = availableChoices(players, 1);
		BundleType[] currentPick = new BundleType[n];

		Map<BundleType, SupplyVector> expectedS2Offer = spirit2Model.expectedOffer(invocations);
		List<MixedSpirit1Candidate> screened = new ArrayList<>();
		enumerateMixedSpirit1Screen(0, n, topology, baseCompPools, choicesPerPlayer, currentPick, expectedS2Offer, invocations, prefs, screened, cancelled);
		if (cancelled.getAsBoolean())
		{
			return Collections.emptyList();
		}

		screened.sort(Comparator.comparingDouble((MixedSpirit1Candidate c) -> c.quickScore).reversed());
		int evalCount = Math.min(SPIRIT1_BEAM_CANDIDATES, screened.size());

		List<Spirit2DistributionModel.Scenario> scenarios = spirit2Model.generateScenarios(
			invocations,
			n,
			SPIRIT1_SCENARIO_COUNT,
			Spirit2DistributionModel.DEFAULT_SEED
		);

		double alpha = Math.max(0.0, Math.min(1.0, prefs.getRiskAversion()));
		double[] scenarioScores = new double[scenarios.size()];
		List<GroupCandidate> evaluated = new ArrayList<>(evalCount);

		for (int cIdx = 0; cIdx < evalCount; cIdx++)
		{
			if (cancelled.getAsBoolean())
			{
				return Collections.emptyList();
			}
			MixedSpirit1Candidate cand = screened.get(cIdx);
			SupplyVector[] afterPaths34 = projectMixedAfterPaths3And4(cand.postS1CompPools, topology, invocations, prefs);

			double sumScore = 0.0;
			int hits = 0;
			long[] sumFinalDoses = new long[SupplyVector.SIZE];

			for (int s = 0; s < scenarios.size(); s++)
			{
				Spirit2DistributionModel.Scenario scenario = scenarios.get(s);
				Spirit2Best bestS2 = solveBestMixedSpirit2ForScenario(afterPaths34, topology, scenario, invocations, prefs);
				scenarioScores[s] = bestS2.score;
				sumScore += bestS2.score;
				if (bestS2.hitsMin)
				{
					hits++;
				}
				int[] arr = bestS2.finalPool.toArray();
				for (int k = 0; k < SupplyVector.SIZE; k++)
				{
					sumFinalDoses[k] += arr[k];
				}
			}

			double meanS2 = sumScore / scenarios.size();
			Arrays.sort(scenarioScores);
			int tailCount = Math.max(1, scenarios.size() / 5);
			double tailSum = 0.0;
			for (int t = 0; t < tailCount; t++)
			{
				tailSum += scenarioScores[t];
			}
			double cvar20 = tailSum / tailCount;

			double riskAdjustedS2 = (1.0 - alpha) * meanS2 + alpha * cvar20;
			double totalScore = cand.midRaidScore + riskAdjustedS2 - (cand.dropCount * prefs.getDropFrictionPenalty());
			double hitChance = (double) hits / scenarios.size();

			int[] avgFinal = new int[SupplyVector.SIZE];
			for (int k = 0; k < SupplyVector.SIZE; k++)
			{
				avgFinal[k] = (int) Math.round((double) sumFinalDoses[k] / scenarios.size());
			}

			evaluated.add(new GroupCandidate(
				toPickMap(players, cand.picks),
				totalScore,
				hitChance,
				sumAllVectors(cand.postS1CompPools),
				SupplyVector.fromArray(avgFinal)
			));
		}

		evaluated.sort(Comparator.comparingDouble((GroupCandidate c) -> c.score).reversed());
		return evaluated.subList(0, Math.min(TOP_RESULTS_TO_RETURN, evaluated.size()));
	}

	private void enumerateMixedSpirit1Screen(
		int idx,
		int n,
		DirectedSharingModel.PartyTopology topology,
		SupplyVector[] runningCompPools,
		BundleType[][] choicesPerPlayer,
		BundleType[] currentPick,
		Map<BundleType, SupplyVector> expectedS2Offer,
		RaidInvocations invocations,
		OptimizerPreferences prefs,
		List<MixedSpirit1Candidate> out,
		BooleanSupplier cancelled
	)
	{
		if (cancelled.getAsBoolean())
		{
			return;
		}
		if (idx == n)
		{
			double midScore = scoreMixedMidRaid(runningCompPools, topology, invocations, prefs);
			SupplyVector[] projected = projectMixedAfterPaths3And4(runningCompPools, topology, invocations, prefs);

			// Fast greedy expected Spirit #2 response per player respecting their component
			SupplyVector[] greedyComp = Arrays.copyOf(projected, projected.length);
			for (int p = 0; p < n; p++)
			{
				int c = topology.getComponentIndexForPlayer(p);
				SupplyVector orig = greedyComp[c];
				BundleType bestB = BundleType.LIFE;
				double bestSc = Double.NEGATIVE_INFINITY;
				for (BundleType b : ALL_BUNDLES)
				{
					greedyComp[c] = orig.add(expectedS2Offer.get(b));
					double sc = evaluateMixedWardens(greedyComp, topology, invocations, prefs).score;
					if (sc > bestSc)
					{
						bestSc = sc;
						bestB = b;
					}
				}
				greedyComp[c] = orig.add(expectedS2Offer.get(bestB));
			}
			double approxS2 = evaluateMixedWardens(greedyComp, topology, invocations, prefs).score;
			int drops = dropPlanGenerator.estimateMixedDropCount(topology, currentPick, invocations, prefs, true);

			out.add(new MixedSpirit1Candidate(
				Arrays.copyOf(currentPick, n),
				Arrays.copyOf(runningCompPools, runningCompPools.length),
				midScore,
				midScore + approxS2 - (drops * prefs.getDropFrictionPenalty()),
				drops
			));
			return;
		}

		PlayerSupplyState player = topology.getOrderedPlayers().get(idx);
		int compIdx = topology.getComponentIndexForPlayer(idx);
		SupplyVector prevComp = runningCompPools[compIdx];
		for (BundleType bundle : choicesPerPlayer[idx])
		{
			currentPick[idx] = bundle;
			runningCompPools[compIdx] = prevComp.add(player.getPendingOfferGain(bundle));
			enumerateMixedSpirit1Screen(idx + 1, n, topology, runningCompPools, choicesPerPlayer, currentPick, expectedS2Offer, invocations, prefs, out, cancelled);
		}
		runningCompPools[compIdx] = prevComp;
	}

	private Spirit2Best solveBestMixedSpirit2ForScenario(
		SupplyVector[] startingCompPools,
		DirectedSharingModel.PartyTopology topology,
		Spirit2DistributionModel.Scenario scenario,
		RaidInvocations invocations,
		OptimizerPreferences prefs
	)
	{
		int n = topology.getOrderedPlayers().size();
		SupplyVector[] working = Arrays.copyOf(startingCompPools, startingCompPools.length);
		if (n <= 4)
		{
			Spirit2Best[] best = new Spirit2Best[]{new Spirit2Best(Double.NEGATIVE_INFINITY, false, sumAllVectors(startingCompPools))};
			enumerateMixedScenarioExact(0, n, working, topology, scenario, invocations, prefs, best);
			return best[0];
		}

		// Fast greedy + 1-opt coordinate ascent for larger mixed raids (N = 5..8)
		BundleType[] picks = new BundleType[n];
		for (int i = 0; i < n; i++)
		{
			int c = topology.getComponentIndexForPlayer(i);
			Map<BundleType, SupplyVector> offers = scenario.getOfferForPlayer(i);
			SupplyVector orig = working[c];
			BundleType bestB = BundleType.POWER;
			double bestSc = Double.NEGATIVE_INFINITY;
			for (BundleType b : ALL_BUNDLES)
			{
				working[c] = orig.add(offers.get(b));
				double sc = evaluateMixedWardens(working, topology, invocations, prefs).score;
				if (sc > bestSc)
				{
					bestSc = sc;
					bestB = b;
				}
			}
			picks[i] = bestB;
			working[c] = orig.add(offers.get(bestB));
		}

		MixedScore bestEval = evaluateMixedWardens(working, topology, invocations, prefs);
		for (int i = 0; i < n; i++)
		{
			int c = topology.getComponentIndexForPlayer(i);
			Map<BundleType, SupplyVector> offers = scenario.getOfferForPlayer(i);
			SupplyVector withoutI = working[c].subtractClamped(offers.get(picks[i]));
			for (BundleType b : ALL_BUNDLES)
			{
				if (b == picks[i])
				{
					continue;
				}
				SupplyVector prev = working[c];
				working[c] = withoutI.add(offers.get(b));
				MixedScore eval = evaluateMixedWardens(working, topology, invocations, prefs);
				if (eval.score > bestEval.score)
				{
					bestEval = eval;
					picks[i] = b;
				}
				else
				{
					working[c] = prev;
				}
			}
		}

		return new Spirit2Best(bestEval.score, bestEval.hitsMin, sumAllVectors(working));
	}

	private void enumerateMixedScenarioExact(
		int idx,
		int n,
		SupplyVector[] workingCompPools,
		DirectedSharingModel.PartyTopology topology,
		Spirit2DistributionModel.Scenario scenario,
		RaidInvocations invocations,
		OptimizerPreferences prefs,
		Spirit2Best[] best
	)
	{
		if (idx == n)
		{
			MixedScore eval = evaluateMixedWardens(workingCompPools, topology, invocations, prefs);
			if (eval.score > best[0].score)
			{
				best[0] = new Spirit2Best(eval.score, eval.hitsMin, sumAllVectors(workingCompPools));
			}
			return;
		}

		int c = topology.getComponentIndexForPlayer(idx);
		SupplyVector prev = workingCompPools[c];
		Map<BundleType, SupplyVector> offers = scenario.getOfferForPlayer(idx);
		for (BundleType b : ALL_BUNDLES)
		{
			workingCompPools[c] = prev.add(offers.get(b));
			enumerateMixedScenarioExact(idx + 1, n, workingCompPools, topology, scenario, invocations, prefs, best);
		}
		workingCompPools[c] = prev;
	}

	private MixedScore evaluateMixedWardens(
		SupplyVector[] rawCompPools,
		DirectedSharingModel.PartyTopology topology,
		RaidInvocations invocations,
		OptimizerPreferences prefs
	)
	{
		int dCount = topology.getDonorGroups().size();
		SupplyVector[] donorRaw = Arrays.copyOf(rawCompPools, dCount);
		SupplyVector mainRaw = rawCompPools[topology.getMainComponentIndex()];

		DirectedSharingModel.TransferOutcome outcome = DirectedSharingModel.applyDirectedSurplusFlow(
			donorRaw, mainRaw, topology, invocations, prefs, false);

		double totalScore = 0.0;
		boolean allHit = true;

		for (int k = 0; k < dCount; k++)
		{
			List<PlayerSupplyState> dg = topology.getDonorGroups().get(k);
			totalScore += scorer.scoreWardensPool(outcome.getDonorEffective()[k], dg, invocations, prefs);
			if (!scorer.meetsWardensMinimums(outcome.getDonorEffective()[k], dg, invocations, prefs))
			{
				allHit = false;
			}
		}

		List<PlayerSupplyState> mg = topology.getMainGroup();
		totalScore += scorer.scoreWardensPool(outcome.getMainEffective(), mg, invocations, prefs);
		if (!scorer.meetsWardensMinimums(outcome.getMainEffective(), mg, invocations, prefs))
		{
			allHit = false;
		}

		return new MixedScore(totalScore, allHit);
	}

	private double scoreMixedMidRaid(
		SupplyVector[] rawCompPools,
		DirectedSharingModel.PartyTopology topology,
		RaidInvocations invocations,
		OptimizerPreferences prefs
	)
	{
		int dCount = topology.getDonorGroups().size();
		SupplyVector[] donorRaw = Arrays.copyOf(rawCompPools, dCount);
		SupplyVector mainRaw = rawCompPools[topology.getMainComponentIndex()];

		DirectedSharingModel.TransferOutcome outcome = DirectedSharingModel.applyDirectedSurplusFlow(
			donorRaw, mainRaw, topology, invocations, prefs, true);

		double totalScore = 0.0;
		for (int k = 0; k < dCount; k++)
		{
			totalScore += scorer.scoreMidRaidImmediate(
				outcome.getDonorEffective()[k], topology.getDonorGroups().get(k), invocations, prefs);
		}
		totalScore += scorer.scoreMidRaidImmediate(
			outcome.getMainEffective(), topology.getMainGroup(), invocations, prefs);
		return totalScore;
	}

	private SupplyVector[] projectMixedAfterPaths3And4(
		SupplyVector[] postS1CompPools,
		DirectedSharingModel.PartyTopology topology,
		RaidInvocations invocations,
		OptimizerPreferences prefs
	)
	{
		int dCount = topology.getDonorGroups().size();
		SupplyVector[] donorRaw = Arrays.copyOf(postS1CompPools, dCount);
		SupplyVector mainRaw = postS1CompPools[topology.getMainComponentIndex()];

		// Apply Spirit #1 directed surplus drops first (e.g., IM/GIM dropping spare Salt to Main before Paths 3-4)
		DirectedSharingModel.TransferOutcome afterS1Drops = DirectedSharingModel.applyDirectedSurplusFlow(
			donorRaw, mainRaw, topology, invocations, prefs, true);

		SupplyVector[] projected = new SupplyVector[postS1CompPools.length];
		for (int k = 0; k < dCount; k++)
		{
			projected[k] = scorer.projectAfterPaths3And4(
				afterS1Drops.getDonorEffective()[k], topology.getDonorGroups().get(k), invocations, prefs);
		}
		projected[topology.getMainComponentIndex()] = scorer.projectAfterPaths3And4(
			afterS1Drops.getMainEffective(), topology.getMainGroup(), invocations, prefs);
		return projected;
	}

	private SupplyVector[] sumComponentBaseSupplies(DirectedSharingModel.PartyTopology topology)
	{
		SupplyVector[] compPools = new SupplyVector[topology.getComponentCount()];
		Arrays.fill(compPools, SupplyVector.EMPTY);
		List<PlayerSupplyState> players = topology.getOrderedPlayers();
		for (int i = 0; i < players.size(); i++)
		{
			int c = topology.getComponentIndexForPlayer(i);
			compPools[c] = compPools[c].add(players.get(i).getCurrentSupplies());
		}
		return compPools;
	}

	private SupplyVector sumAllVectors(SupplyVector[] arr)
	{
		SupplyVector sum = SupplyVector.EMPTY;
		for (SupplyVector v : arr)
		{
			sum = sum.add(v);
		}
		return sum;
	}

	private BundleType[][] availableChoices(List<PlayerSupplyState> group, int spiritPass)
	{
		BundleType[][] choices = new BundleType[group.size()][];
		for (int i = 0; i < group.size(); i++)
		{
			PlayerSupplyState p = group.get(i);
			BundleType claimed = p.getSpiritPass() == spiritPass ? p.getClaimedBundle() : null;
			choices[i] = claimed != null ? new BundleType[]{claimed} : ALL_BUNDLES;
		}
		return choices;
	}

	private SupplyVector sumCurrentSupplies(List<PlayerSupplyState> group)
	{
		SupplyVector sum = SupplyVector.EMPTY;
		for (PlayerSupplyState p : group)
		{
			sum = sum.add(p.getCurrentSupplies());
		}
		return sum;
	}

	private Map<Long, BundleType> toPickMap(List<PlayerSupplyState> group, BundleType[] picks)
	{
		Map<Long, BundleType> map = new HashMap<>();
		for (int i = 0; i < group.size(); i++)
		{
			map.put(group.get(i).getMemberId(), picks[i]);
		}
		return map;
	}

	private List<CombinedGroupCandidate> combineGroupSolutions(List<List<GroupCandidate>> groupSolutions)
	{
		List<CombinedGroupCandidate> current = new ArrayList<>();
		current.add(new CombinedGroupCandidate(Collections.emptyList(), 0.0, 1.0));

		for (List<GroupCandidate> gList : groupSolutions)
		{
			List<CombinedGroupCandidate> next = new ArrayList<>();
			for (CombinedGroupCandidate prev : current)
			{
				for (GroupCandidate gc : gList)
				{
					List<GroupCandidate> joined = new ArrayList<>(prev.groupCandidates.size() + 1);
					joined.addAll(prev.groupCandidates);
					joined.add(gc);
					next.add(new CombinedGroupCandidate(
						joined,
						prev.totalScore + gc.score,
						prev.targetHitChance * gc.targetHitChance
					));
				}
			}
			next.sort(Comparator.comparingDouble((CombinedGroupCandidate c) -> c.totalScore).reversed());
			current = next.subList(0, Math.min(TOP_RESULTS_TO_RETURN * 2, next.size()));
		}
		return current;
	}

	private String buildSummaryNote(int spiritPass, double hitChance, int dropCount, RaidInvocations invocations)
	{
		StringBuilder sb = new StringBuilder();
		if (spiritPass == 1)
		{
			sb.append(String.format("%.0f%% Spirit #2 target chance", hitChance * 100.0));
		}
		else
		{
			sb.append(hitChance >= 0.999 ? "Meets all Wardens targets" : "Best achievable Wardens spread");
		}
		if (dropCount > 0)
		{
			sb.append(" | ").append(dropCount).append(dropCount == 1 ? " drop" : " drops");
		}
		if (invocations.isDehydration())
		{
			sb.append(" | Dehy active");
		}
		return sb.toString();
	}

	private static final class GroupCandidate
	{
		final Map<Long, BundleType> picks;
		final double score;
		final double targetHitChance;
		final SupplyVector postPickPool;
		final SupplyVector expectedFinalPool;

		GroupCandidate(
			Map<Long, BundleType> picks,
			double score,
			double targetHitChance,
			SupplyVector postPickPool,
			SupplyVector expectedFinalPool
		)
		{
			this.picks = picks;
			this.score = score;
			this.targetHitChance = targetHitChance;
			this.postPickPool = postPickPool;
			this.expectedFinalPool = expectedFinalPool;
		}
	}

	private static final class Spirit1Candidate
	{
		final BundleType[] picks;
		final SupplyVector postSpirit1Pool;
		final double midRaidScore;
		final double quickScore;
		final int dropCount;

		Spirit1Candidate(
			BundleType[] picks,
			SupplyVector postSpirit1Pool,
			double midRaidScore,
			double quickScore,
			int dropCount
		)
		{
			this.picks = picks;
			this.postSpirit1Pool = postSpirit1Pool;
			this.midRaidScore = midRaidScore;
			this.quickScore = quickScore;
			this.dropCount = dropCount;
		}
	}

	private static final class Spirit2Best
	{
		final double score;
		final boolean hitsMin;
		final SupplyVector finalPool;

		Spirit2Best(double score, boolean hitsMin, SupplyVector finalPool)
		{
			this.score = score;
			this.hitsMin = hitsMin;
			this.finalPool = finalPool;
		}
	}

	private static final class MixedSpirit1Candidate
	{
		final BundleType[] picks;
		final SupplyVector[] postS1CompPools;
		final double midRaidScore;
		final double quickScore;
		final int dropCount;

		MixedSpirit1Candidate(
			BundleType[] picks,
			SupplyVector[] postS1CompPools,
			double midRaidScore,
			double quickScore,
			int dropCount
		)
		{
			this.picks = picks;
			this.postS1CompPools = postS1CompPools;
			this.midRaidScore = midRaidScore;
			this.quickScore = quickScore;
			this.dropCount = dropCount;
		}
	}

	private static final class MixedScore
	{
		final double score;
		final boolean hitsMin;

		MixedScore(double score, boolean hitsMin)
		{
			this.score = score;
			this.hitsMin = hitsMin;
		}
	}

	private static final class CombinedGroupCandidate
	{
		final List<GroupCandidate> groupCandidates;
		final double totalScore;
		final double targetHitChance;

		CombinedGroupCandidate(List<GroupCandidate> groupCandidates, double totalScore, double targetHitChance)
		{
			this.groupCandidates = groupCandidates;
			this.totalScore = totalScore;
			this.targetHitChance = targetHitChance;
		}
	}
}
