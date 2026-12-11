package com.toasupplyoptimizer.solver;

import com.toasupplyoptimizer.model.BundleType;
import com.toasupplyoptimizer.model.SupplyVector;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import lombok.Builder;
import lombok.Value;

@Value
@Builder
public class OptimizationResult
{
	@Value
	@Builder
	public static class CandidatePlan
	{
		Map<Long, BundleType> picksByMemberId;
		double totalScore;
		/**
		 * Probability [0.0, 1.0] of hitting all Wardens minimum targets.
		 * For Spirit #2 this is deterministic (0.0 or 1.0 across groups); for Spirit #1 it is the
		 * fraction of Spirit #2 scenarios where every group meets all minimum Wardens targets.
		 */
		double wardensTargetHitChance;
		SupplyVector postPickTotalSupplies;
		SupplyVector expectedFinalSupplies;
		List<DropPlanGenerator.DropTransfer> dropPlan;
		String summaryNote;
	}

	int spiritPass;
	int scannedCount;
	int totalPartyCount;
	@Builder.Default
	List<CandidatePlan> rankedPlans = Collections.emptyList();
	long solveTimeMs;

	public boolean isEmpty()
	{
		return rankedPlans == null || rankedPlans.isEmpty();
	}

	public CandidatePlan getBestPlan()
	{
		return isEmpty() ? null : rankedPlans.get(0);
	}

	public BundleType getRecommendedBundle(long memberId)
	{
		CandidatePlan best = getBestPlan();
		if (best == null || best.getPicksByMemberId() == null)
		{
			return null;
		}
		return best.getPicksByMemberId().get(memberId);
	}
}
