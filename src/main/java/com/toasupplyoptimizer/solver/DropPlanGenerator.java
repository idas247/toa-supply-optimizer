package com.toasupplyoptimizer.solver;

import com.toasupplyoptimizer.model.BundleType;
import com.toasupplyoptimizer.model.OptimizerPreferences;
import com.toasupplyoptimizer.model.PlayerSupplyState;
import com.toasupplyoptimizer.model.RaidInvocations;
import com.toasupplyoptimizer.model.SupplyType;
import com.toasupplyoptimizer.model.SupplyVector;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.Value;

/**
 * Generates a minimal drop/sharing plan honoring OSRS's exact account drop rules:
 * <ul>
 *   <li>Mains share freely with Mains and can receive surplus drops from GIMs and Ironmen.</li>
 *   <li>Same-group GIMs share freely with each other and can drop surplus to Mains (never receive from Mains/IMs).</li>
 *   <li>Ironmen never receive drops from anyone, and can drop surplus supplies to Mains.</li>
 * </ul>
 */
public class DropPlanGenerator
{
	@Value
	public static class DropTransfer
	{
		long fromMemberId;
		long toMemberId;
		String fromPlayer;
		String toPlayer;
		SupplyType supplyType;
		int doses;

		public DropTransfer(String fromPlayer, String toPlayer, SupplyType supplyType, int doses)
		{
			this(0L, 0L, fromPlayer, toPlayer, supplyType, doses);
		}

		public DropTransfer(
			long fromMemberId,
			long toMemberId,
			String fromPlayer,
			String toPlayer,
			SupplyType supplyType,
			int doses
		)
		{
			this.fromMemberId = fromMemberId;
			this.toMemberId = toMemberId;
			this.fromPlayer = fromPlayer;
			this.toPlayer = toPlayer;
			this.supplyType = supplyType;
			this.doses = doses;
		}

		public boolean isShareBeforeRoom()
		{
			return supplyType == SupplyType.SALT && doses < supplyType.getDosesPerFullItem();
		}

		public String formatInstruction()
		{
			String qty = supplyType.formatQuantity(doses);
			if (isShareBeforeRoom())
			{
				return String.format("%s shares %s %s with %s (before room)",
					fromPlayer, qty, supplyType.getDisplayName(), toPlayer);
			}
			return String.format("%s drops %s %s -> %s",
				fromPlayer, qty, supplyType.getDisplayName(), toPlayer);
		}
	}

	public List<DropTransfer> generatePlan(
		List<PlayerSupplyState> players,
		Map<Long, BundleType> picks,
		RaidInvocations invocations
	)
	{
		return generatePlan(players, picks, invocations, OptimizerPreferences.forPreset(OptimizerPreferences.Preset.BALANCED), false);
	}

	public List<DropTransfer> generatePlan(
		List<PlayerSupplyState> players,
		Map<Long, BundleType> picks,
		RaidInvocations invocations,
		OptimizerPreferences prefs,
		boolean isSpirit1
	)
	{
		if (players == null || players.size() <= 1)
		{
			return Collections.emptyList();
		}

		DirectedSharingModel.PartyTopology topology = DirectedSharingModel.analyze(players);
		List<PlayerSupplyState> ordered = topology.getOrderedPlayers();
		int n = ordered.size();

		// Map each memberId to its index in ordered[]
		Map<Long, Integer> idToIndex = new LinkedHashMap<>();
		int[][] held = new int[n][SupplyVector.SIZE];
		for (int i = 0; i < n; i++)
		{
			PlayerSupplyState p = ordered.get(i);
			idToIndex.put(p.getMemberId(), i);
			BundleType pick = picks.get(p.getMemberId());
			SupplyVector postPick = p.getCurrentSupplies().add(p.getPendingOfferGain(pick));
			held[i] = postPick.toArray();
		}

		List<DropTransfer> rawTransfers = new ArrayList<>();

		// Phase 1: Intra-clique balance each donor clique (same-group GIMs) first
		for (List<PlayerSupplyState> donorClique : topology.getDonorGroups())
		{
			if (donorClique.size() > 1)
			{
				balanceClique(donorClique, idToIndex, held, invocations, rawTransfers);
			}
		}

		// Phase 2: Directed full-item surplus export from donor cliques (Ironmen & GIMs) -> neediest Mains
		if (topology.hasDirectedCrossFlow())
		{
			exportDonorFullItemsToMains(topology, idToIndex, held, invocations, prefs, isSpirit1, rawTransfers);
		}

		// Phase 3: Intra-clique balance Mains (now including any surplus received from donors, avoiding bogus 1/2 Salt splits!)
		if (topology.getMainGroup().size() > 1)
		{
			balanceClique(topology.getMainGroup(), idToIndex, held, invocations, rawTransfers);
		}

		// Phase 4: Directed 1/2-Salt pre-room share from donors -> Mains ONLY if any Main still has 0 Salt doses
		if (topology.hasDirectedCrossFlow())
		{
			exportDonorHalfSaltToMains(topology, idToIndex, held, rawTransfers);
		}

		return consolidateTransfers(rawTransfers);
	}

	private void balanceClique(
		List<PlayerSupplyState> clique,
		Map<Long, Integer> idToIndex,
		int[][] held,
		RaidInvocations invocations,
		List<DropTransfer> transfers
	)
	{
		int m = clique.size();
		int[] globalIdx = new int[m];
		for (int i = 0; i < m; i++)
		{
			globalIdx[i] = idToIndex.get(clique.get(i).getMemberId());
		}

		for (SupplyType type : SupplyType.TOA_SUPPLIES)
		{
			if (isSkippedByInvocations(type, invocations))
			{
				continue;
			}

			int tIdx = type.ordinal();
			int step = type.getDosesPerFullItem();

			// Exact greedy max-to-min full-item balancing:
			// Transfer 1 full item (step doses) from richest to poorest while (maxHeld - minHeld) > step.
			// Correctly handles uneven splits like [4,0,0] -> [2,2,0], [4,4,4,0] -> [2,4,4,2], [8,0,0] -> [4,4,0].
			while (true)
			{
				int maxI = 0;
				int minI = 0;
				for (int i = 1; i < m; i++)
				{
					int v = held[globalIdx[i]][tIdx];
					if (v > held[globalIdx[maxI]][tIdx])
					{
						maxI = i;
					}
					if (v < held[globalIdx[minI]][tIdx])
					{
						minI = i;
					}
				}
				int diff = held[globalIdx[maxI]][tIdx] - held[globalIdx[minI]][tIdx];
				if (diff <= step || held[globalIdx[maxI]][tIdx] < step)
				{
					break;
				}
				PlayerSupplyState donor = clique.get(maxI);
				PlayerSupplyState receiver = clique.get(minI);
				transfers.add(new DropTransfer(
					donor.getMemberId(),
					receiver.getMemberId(),
					donor.getDisplayName(),
					receiver.getDisplayName(),
					type,
					step
				));
				held[globalIdx[maxI]][tIdx] -= step;
				held[globalIdx[minI]][tIdx] += step;
			}

			// Smelling salts only: if someone in the clique still has 0 while a clique teammate holds >= 2 doses,
			// suggest sharing 1/2 Salt before entering the room.
			if (type == SupplyType.SALT)
			{
				for (int r = 0; r < m; r++)
				{
					if (held[globalIdx[r]][tIdx] > 0)
					{
						continue;
					}
					int bestDonor = -1;
					int maxHeld = 1;
					for (int d = 0; d < m; d++)
					{
						int dHeld = held[globalIdx[d]][tIdx];
						if (dHeld > maxHeld)
						{
							maxHeld = dHeld;
							bestDonor = d;
						}
					}
					if (bestDonor >= 0)
					{
						PlayerSupplyState donor = clique.get(bestDonor);
						PlayerSupplyState receiver = clique.get(r);
						transfers.add(new DropTransfer(
							donor.getMemberId(),
							receiver.getMemberId(),
							donor.getDisplayName(),
							receiver.getDisplayName(),
							type,
							1
						));
						held[globalIdx[bestDonor]][tIdx] -= 1;
						held[globalIdx[r]][tIdx] += 1;
					}
				}
			}
		}
	}

	private void exportDonorFullItemsToMains(
		DirectedSharingModel.PartyTopology topology,
		Map<Long, Integer> idToIndex,
		int[][] held,
		RaidInvocations invocations,
		OptimizerPreferences prefs,
		boolean isSpirit1,
		List<DropTransfer> transfers
	)
	{
		List<PlayerSupplyState> mains = topology.getMainGroup();
		int mainSize = mains.size();
		int[] mainIdx = new int[mainSize];
		for (int i = 0; i < mainSize; i++)
		{
			mainIdx[i] = idToIndex.get(mains.get(i).getMemberId());
		}

		for (SupplyType type : SupplyType.TOA_SUPPLIES)
		{
			if (isSkippedByInvocations(type, invocations))
			{
				continue;
			}

			int tIdx = type.ordinal();
			int step = type.getDosesPerFullItem();

			for (List<PlayerSupplyState> donorGroup : topology.getDonorGroups())
			{
				int g = donorGroup.size();
				int[] donorIdx = new int[g];
				int[] donorTotals = new int[SupplyVector.SIZE];
				for (int i = 0; i < g; i++)
				{
					donorIdx[i] = idToIndex.get(donorGroup.get(i).getMemberId());
					for (int s = 0; s < SupplyVector.SIZE; s++)
					{
						donorTotals[s] += held[donorIdx[i]][s];
					}
				}

				int mainTotal = 0;
				for (int m = 0; m < mainSize; m++)
				{
					mainTotal += held[mainIdx[m]][tIdx];
				}

				int safeFloor = DirectedSharingModel.donorSafeFloorDoses(
					type, g, donorTotals, invocations, prefs, isSpirit1);
				int exportDoses = DirectedSharingModel.computeFullItemExport(
					donorTotals[tIdx], mainTotal, g, mainSize, step, safeFloor);

				while (exportDoses >= step)
				{
					int bestD = -1;
					int bestDHeld = step - 1;
					for (int i = 0; i < g; i++)
					{
						int h = held[donorIdx[i]][tIdx];
						if (h > bestDHeld)
						{
							bestDHeld = h;
							bestD = i;
						}
					}
					if (bestD < 0)
					{
						break;
					}

					int neediestM = 0;
					for (int m = 1; m < mainSize; m++)
					{
						if (held[mainIdx[m]][tIdx] < held[mainIdx[neediestM]][tIdx])
						{
							neediestM = m;
						}
					}

					PlayerSupplyState donor = donorGroup.get(bestD);
					PlayerSupplyState receiver = mains.get(neediestM);
					transfers.add(new DropTransfer(
						donor.getMemberId(),
						receiver.getMemberId(),
						donor.getDisplayName(),
						receiver.getDisplayName(),
						type,
						step
					));
					held[donorIdx[bestD]][tIdx] -= step;
					held[mainIdx[neediestM]][tIdx] += step;
					exportDoses -= step;
				}
			}
		}
	}

	private void exportDonorHalfSaltToMains(
		DirectedSharingModel.PartyTopology topology,
		Map<Long, Integer> idToIndex,
		int[][] held,
		List<DropTransfer> transfers
	)
	{
		List<PlayerSupplyState> mains = topology.getMainGroup();
		int mainSize = mains.size();
		int tIdx = SupplyType.SALT.ordinal();

		for (int m = 0; m < mainSize; m++)
		{
			int mIdx = idToIndex.get(mains.get(m).getMemberId());
			if (held[mIdx][tIdx] > 0)
			{
				continue;
			}
			PlayerSupplyState bestDonorPlayer = null;
			int bestDonorGlobalIdx = -1;
			int maxHeld = 1;

			for (List<PlayerSupplyState> donorGroup : topology.getDonorGroups())
			{
				for (PlayerSupplyState dp : donorGroup)
				{
					int gIdx = idToIndex.get(dp.getMemberId());
					if (held[gIdx][tIdx] > maxHeld)
					{
						maxHeld = held[gIdx][tIdx];
						bestDonorPlayer = dp;
						bestDonorGlobalIdx = gIdx;
					}
				}
			}

			if (bestDonorPlayer != null)
			{
				PlayerSupplyState receiver = mains.get(m);
				transfers.add(new DropTransfer(
					bestDonorPlayer.getMemberId(),
					receiver.getMemberId(),
					bestDonorPlayer.getDisplayName(),
					receiver.getDisplayName(),
					SupplyType.SALT,
					1
				));
				held[bestDonorGlobalIdx][tIdx] -= 1;
				held[mIdx][tIdx] += 1;
			}
		}
	}

	private List<DropTransfer> consolidateTransfers(List<DropTransfer> raw)
	{
		if (raw.size() <= 1)
		{
			return raw;
		}
		Map<String, DropTransfer> merged = new LinkedHashMap<>();
		for (DropTransfer t : raw)
		{
			String fromKey = t.getFromMemberId() != 0L ? String.valueOf(t.getFromMemberId()) : t.getFromPlayer();
			String toKey = t.getToMemberId() != 0L ? String.valueOf(t.getToMemberId()) : t.getToPlayer();
			String key = fromKey + "|" + toKey + "|" + t.getSupplyType().name();
			DropTransfer prev = merged.get(key);
			if (prev == null)
			{
				merged.put(key, t);
			}
			else
			{
				merged.put(key, new DropTransfer(
					t.getFromMemberId(),
					t.getToMemberId(),
					t.getFromPlayer(),
					t.getToPlayer(),
					t.getSupplyType(),
					prev.getDoses() + t.getDoses()
				));
			}
		}
		return new ArrayList<>(merged.values());
	}

	/**
	 * Fast estimate of drop count for tie-breaking inside the solver without allocating formatted strings.
	 */
	public int estimateDropCount(
		List<PlayerSupplyState> shareGroup,
		BundleType[] picks,
		RaidInvocations invocations
	)
	{
		int n = shareGroup.size();
		if (n <= 1)
		{
			return 0;
		}
		int drops = 0;
		int[] held = new int[n];
		for (SupplyType type : SupplyType.TOA_SUPPLIES)
		{
			if (isSkippedByInvocations(type, invocations))
			{
				continue;
			}
			int step = type.getDosesPerFullItem();
			for (int i = 0; i < n; i++)
			{
				PlayerSupplyState p = shareGroup.get(i);
				held[i] = p.getCurrentSupplies().get(type) + p.getPendingOfferGain(picks[i]).get(type);
			}
			drops += countGreedyCliqueTransfers(held, n, step);
		}
		return drops;
	}

	/**
	 * Fast drop-count estimate for a mixed party with directed transfers (donor groups -> Main group).
	 */
	public int estimateMixedDropCount(
		DirectedSharingModel.PartyTopology topology,
		BundleType[] picks,
		RaidInvocations invocations,
		OptimizerPreferences prefs,
		boolean isSpirit1
	)
	{
		List<PlayerSupplyState> ordered = topology.getOrderedPlayers();
		int n = ordered.size();
		if (n <= 1)
		{
			return 0;
		}

		int drops = 0;
		int compCount = topology.getComponentCount();
		int[][] compTotals = new int[compCount][SupplyVector.SIZE];
		int[] compSizes = new int[compCount];
		for (int c = 0; c < topology.getDonorGroups().size(); c++)
		{
			compSizes[c] = topology.getDonorGroups().get(c).size();
		}
		int mainComp = topology.getMainComponentIndex();
		if (!topology.getMainGroup().isEmpty())
		{
			compSizes[mainComp] = topology.getMainGroup().size();
		}

		int[][] playerHeld = new int[n][SupplyVector.SIZE];
		for (int i = 0; i < n; i++)
		{
			PlayerSupplyState p = ordered.get(i);
			SupplyVector post = p.getCurrentSupplies().add(p.getPendingOfferGain(picks[i]));
			playerHeld[i] = post.toArray();
			int c = topology.getComponentIndexForPlayer(i);
			for (int s = 0; s < SupplyVector.SIZE; s++)
			{
				compTotals[c][s] += playerHeld[i][s];
			}
		}

		int[] cliqueScratch = new int[n];
		for (SupplyType type : SupplyType.TOA_SUPPLIES)
		{
			if (isSkippedByInvocations(type, invocations))
			{
				continue;
			}
			int tIdx = type.ordinal();
			int step = type.getDosesPerFullItem();

			// Intra-clique drops for each component using the same max-to-min rule as balanceClique
			for (int c = 0; c < compCount; c++)
			{
				if (compSizes[c] <= 1)
				{
					continue;
				}
				int len = 0;
				for (int i = 0; i < n; i++)
				{
					if (topology.getComponentIndexForPlayer(i) == c)
					{
						cliqueScratch[len++] = playerHeld[i][tIdx];
					}
				}
				drops += countGreedyCliqueTransfers(cliqueScratch, len, step);
			}

			// Directed donor -> Main drops
			if (topology.hasDirectedCrossFlow())
			{
				int mainTotal = compTotals[mainComp][tIdx];
				int mainSize = compSizes[mainComp];
				for (int k = 0; k < topology.getDonorGroups().size(); k++)
				{
					int safeFloor = DirectedSharingModel.donorSafeFloorDoses(
						type, compSizes[k], compTotals[k], invocations, prefs, isSpirit1);
					int export = DirectedSharingModel.computeFullItemExport(
						compTotals[k][tIdx], mainTotal, compSizes[k], mainSize, step, safeFloor);
					if (export >= step)
					{
						drops += export / step;
						mainTotal += export;
					}
				}
			}
		}

		return drops;
	}

	private static int countGreedyCliqueTransfers(int[] held, int len, int step)
	{
		if (len <= 1 || step <= 0)
		{
			return 0;
		}
		int count = 0;
		while (true)
		{
			int maxI = 0;
			int minI = 0;
			for (int i = 1; i < len; i++)
			{
				if (held[i] > held[maxI])
				{
					maxI = i;
				}
				if (held[i] < held[minI])
				{
					minI = i;
				}
			}
			if (held[maxI] - held[minI] <= step || held[maxI] < step)
			{
				break;
			}
			held[maxI] -= step;
			held[minI] += step;
			count++;
		}
		return count;
	}

	private static boolean isSkippedByInvocations(SupplyType type, RaidInvocations invocations)
	{
		return (invocations.isDehydration() && (type == SupplyType.AMBROSIA || type == SupplyType.NECTAR))
			|| (invocations.isOnADiet() && type == SupplyType.SILK);
	}
}
