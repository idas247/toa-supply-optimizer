package com.toasupplyoptimizer.solver;

import com.toasupplyoptimizer.model.AccountSharingType;
import com.toasupplyoptimizer.model.OptimizerPreferences;
import com.toasupplyoptimizer.model.PlayerSupplyState;
import com.toasupplyoptimizer.model.RaidInvocations;
import com.toasupplyoptimizer.model.SupplyInvocation;
import com.toasupplyoptimizer.model.SupplyType;
import com.toasupplyoptimizer.model.SupplyVector;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Models OSRS's exact asymmetric ToA drop-sharing topology:
 * <ul>
 *   <li><b>Mains</b> form an undirected clique and can receive surplus drops from any GIM or Ironman.</li>
 *   <li><b>GIMs</b> in the same GIM group form an undirected clique, cannot receive from Mains/IMs/other GIM groups,
 *       and can export surplus drops to Mains.</li>
 *   <li><b>Ironmen</b> each form a size-1 group, cannot receive from anyone, and can export surplus drops to Mains.</li>
 * </ul>
 */
public final class DirectedSharingModel
{
	private DirectedSharingModel()
	{
	}

	public static final class PartyTopology
	{
		private final List<PlayerSupplyState> orderedPlayers;
		private final List<PlayerSupplyState> mainGroup;
		private final List<List<PlayerSupplyState>> donorGroups;
		/**
		 * Maps index in {@code orderedPlayers} to component index:
		 * {@code 0 .. donorGroups.size()-1} for donor groups, or {@code donorGroups.size()} for {@code mainGroup}.
		 */
		private final int[] playerComponentIndex;

		PartyTopology(
			List<PlayerSupplyState> orderedPlayers,
			List<PlayerSupplyState> mainGroup,
			List<List<PlayerSupplyState>> donorGroups,
			int[] playerComponentIndex
		)
		{
			this.orderedPlayers = orderedPlayers;
			this.mainGroup = mainGroup;
			this.donorGroups = donorGroups;
			this.playerComponentIndex = playerComponentIndex;
		}

		public List<PlayerSupplyState> getOrderedPlayers()
		{
			return orderedPlayers;
		}

		public List<PlayerSupplyState> getMainGroup()
		{
			return mainGroup;
		}

		public List<List<PlayerSupplyState>> getDonorGroups()
		{
			return donorGroups;
		}

		public int getMainComponentIndex()
		{
			return donorGroups.size();
		}

		public int getComponentCount()
		{
			return donorGroups.size() + (mainGroup.isEmpty() ? 0 : 1);
		}

		public int getComponentIndexForPlayer(int playerIndex)
		{
			return playerComponentIndex[playerIndex];
		}

		/**
		 * True when the party mixes at least one Main with at least one GIM or Ironman,
		 * creating one-way surplus drop flow (donor groups -> Main group).
		 */
		public boolean hasDirectedCrossFlow()
		{
			return !mainGroup.isEmpty() && !donorGroups.isEmpty();
		}

		/**
		 * Returns all independent cliques when {@link #hasDirectedCrossFlow()} is false.
		 */
		public List<List<PlayerSupplyState>> getAllComponents()
		{
			List<List<PlayerSupplyState>> all = new ArrayList<>(donorGroups.size() + 1);
			all.addAll(donorGroups);
			if (!mainGroup.isEmpty())
			{
				all.add(mainGroup);
			}
			return all;
		}
	}

	public static final class TransferOutcome
	{
		private final SupplyVector[] donorEffective;
		private final SupplyVector mainEffective;

		TransferOutcome(SupplyVector[] donorEffective, SupplyVector mainEffective)
		{
			this.donorEffective = donorEffective;
			this.mainEffective = mainEffective;
		}

		public SupplyVector[] getDonorEffective()
		{
			return donorEffective;
		}

		public SupplyVector getMainEffective()
		{
			return mainEffective;
		}
	}

	/**
	 * Analyzes a list of players into their exact OSRS drop-sharing cliques and directed topology.
	 */
	public static PartyTopology analyze(List<PlayerSupplyState> players)
	{
		// Canonical ordering by memberId guarantees every client computes the exact same topology,
		// tie-breaks, and drop plan regardless of local-first UI ordering.
		List<PlayerSupplyState> ordered = new ArrayList<>(players);
		ordered.sort(Comparator.comparingLong(PlayerSupplyState::getMemberId));

		List<PlayerSupplyState> mains = new ArrayList<>();
		List<PlayerSupplyState> irons = new ArrayList<>();
		Map<String, List<PlayerSupplyState>> namedGimGroups = new LinkedHashMap<>();
		List<PlayerSupplyState> isolatedUnknownLiveGims = new ArrayList<>();
		List<PlayerSupplyState> unnamedManualGims = new ArrayList<>();

		for (PlayerSupplyState p : ordered)
		{
			AccountSharingType type = p.getEffectiveAccountType();
			if (type == AccountSharingType.MAIN)
			{
				mains.add(p);
			}
			else if (type == AccountSharingType.IRON)
			{
				irons.add(p);
			}
			else
			{
				String key = PlayerSupplyState.normalizeGroup(p.getGimGroupName());
				if (!key.isEmpty())
				{
					namedGimGroups.computeIfAbsent(key, k -> new ArrayList<>()).add(p);
				}
				else if (p.getMemberId() < 0L)
				{
					// Manual/sim GIMs without explicit group name share as a single manual GIM squad
					unnamedManualGims.add(p);
				}
				else
				{
					// Live GIM whose clan channel hasn't loaded yet: isolate as its own size-1 donor group
					// (can still drop surplus to Mains, never receives from another GIM group).
					isolatedUnknownLiveGims.add(p);
				}
			}
		}

		List<List<PlayerSupplyState>> donorGroups = new ArrayList<>();
		for (PlayerSupplyState iron : irons)
		{
			donorGroups.add(Collections.singletonList(iron));
		}
		for (PlayerSupplyState unknownGim : isolatedUnknownLiveGims)
		{
			donorGroups.add(Collections.singletonList(unknownGim));
		}
		for (List<PlayerSupplyState> gimGroup : namedGimGroups.values())
		{
			donorGroups.add(Collections.unmodifiableList(gimGroup));
		}
		if (!unnamedManualGims.isEmpty())
		{
			donorGroups.add(Collections.unmodifiableList(unnamedManualGims));
		}

		Map<Long, Integer> idToComp = new LinkedHashMap<>();
		for (int c = 0; c < donorGroups.size(); c++)
		{
			for (PlayerSupplyState p : donorGroups.get(c))
			{
				idToComp.put(p.getMemberId(), c);
			}
		}
		int mainCompIdx = donorGroups.size();
		for (PlayerSupplyState m : mains)
		{
			idToComp.put(m.getMemberId(), mainCompIdx);
		}

		int[] playerCompIdx = new int[ordered.size()];
		for (int i = 0; i < ordered.size(); i++)
		{
			playerCompIdx[i] = idToComp.get(ordered.get(i).getMemberId());
		}

		return new PartyTopology(
			Collections.unmodifiableList(ordered),
			Collections.unmodifiableList(mains),
			Collections.unmodifiableList(donorGroups),
			playerCompIdx
		);
	}

	/**
	 * Applies legal one-way surplus transfers from donor groups (Ironmen & GIM cliques) into the Main clique.
	 * Donors never starve themselves below their own safe floor and never drop below the Main per-player average.
	 */
	public static TransferOutcome applyDirectedSurplusFlow(
		SupplyVector[] donorRaw,
		SupplyVector mainRaw,
		PartyTopology topology,
		RaidInvocations invocations,
		OptimizerPreferences prefs,
		boolean isSpirit1
	)
	{
		int dCount = donorRaw.length;
		int mainSize = topology.getMainGroup().size();
		if (dCount == 0 || mainSize == 0)
		{
			return new TransferOutcome(donorRaw, mainRaw);
		}

		int[][] donorArr = new int[dCount][];
		for (int k = 0; k < dCount; k++)
		{
			donorArr[k] = donorRaw[k].toArray();
		}
		int[] mainArr = mainRaw.toArray();

		for (SupplyType type : SupplyType.TOA_SUPPLIES)
		{
			if (invocations.isDehydration() && (type == SupplyType.AMBROSIA || type == SupplyType.NECTAR))
			{
				continue;
			}
			if (invocations.isOnADiet() && type == SupplyType.SILK)
			{
				continue;
			}

			int idx = type.ordinal();
			int step = type.getDosesPerFullItem();

			// Pass 1: Full-item surplus exports from each donor group to the Main group
			for (int k = 0; k < dCount; k++)
			{
				int g = topology.getDonorGroups().get(k).size();
				int donorHeld = donorArr[k][idx];
				int mainHeld = mainArr[idx];
				int safeFloor = donorSafeFloorDoses(type, g, donorArr[k], invocations, prefs, isSpirit1);

				int exportable = computeFullItemExport(donorHeld, mainHeld, g, mainSize, step, safeFloor);
				if (exportable > 0)
				{
					donorArr[k][idx] -= exportable;
					mainArr[idx] += exportable;
				}
			}

			// Pass 2: Smelling salts 1/2-vial pre-room share if any Main still has 0 Salt doses
			if (type == SupplyType.SALT && mainArr[idx] < mainSize)
			{
				for (int k = 0; k < dCount && mainArr[idx] < mainSize; k++)
				{
					int g = topology.getDonorGroups().get(k).size();
					// Donor must keep at least 1 dose per donor member, and can only share from a 2-dose vial
					int spareSingleDoses = Math.max(0, donorArr[k][idx] - g);
					int needed = mainSize - mainArr[idx];
					int share = Math.min(spareSingleDoses, needed);
					if (share > 0)
					{
						donorArr[k][idx] -= share;
						mainArr[idx] += share;
					}
				}
			}
		}

		SupplyVector[] donorOut = new SupplyVector[dCount];
		for (int k = 0; k < dCount; k++)
		{
			donorOut[k] = SupplyVector.fromArray(donorArr[k]);
		}
		return new TransferOutcome(donorOut, SupplyVector.fromArray(mainArr));
	}

	/**
	 * Computes how many full-item doses a donor group of size {@code donorSize} should export
	 * to a Main group of size {@code mainSize}, protecting {@code safeFloor} doses for the donor group
	 * and ensuring the donor group is never left with fewer doses per player than the Main group.
	 */
	public static int computeFullItemExport(
		int donorHeld,
		int mainHeld,
		int donorSize,
		int mainSize,
		int step,
		int safeFloor
	)
	{
		if (donorHeld <= safeFloor || donorSize <= 0 || mainSize <= 0 || step <= 0)
		{
			return 0;
		}
		int exported = 0;
		int curDonor = donorHeld;
		int curMain = mainHeld;
		// Export full items while donor stays >= safeFloor and donor's post-transfer per-player supply
		// remains >= Main's pre-transfer per-player supply (strictly reducing disparity without overshooting).
		while (curDonor - step >= safeFloor
			&& (long) curDonor * mainSize > (long) curMain * donorSize
			&& (long) (curDonor - step) * mainSize >= (long) curMain * donorSize)
		{
			curDonor -= step;
			curMain += step;
			exported += step;
		}
		return exported;
	}

	/**
	 * Minimum doses of {@code type} a donor group of size {@code g} protects for its own members
	 * before exporting surplus ToA supplies to Mains.
	 */
	public static int donorSafeFloorDoses(
		SupplyType type,
		int g,
		int[] donorDoses,
		RaidInvocations invocations,
		OptimizerPreferences prefs,
		boolean isSpirit1
	)
	{
		boolean noHelp = invocations.getSupplyInvocation() == SupplyInvocation.NO_HELP_NEEDED;
		switch (type)
		{
			case SALT:
			{
				int perPlayer = isSpirit1 ? 2 : Math.max(2, prefs.getMinSaltDosesPerPlayer());
				return perPlayer * g;
			}
			case AMBROSIA:
				return (noHelp ? 1 : 2) * g;
			case ADRENALINE:
				return 2 * g;
			case NECTAR:
			{
				int baseFloor = (noHelp ? 4 : 8) * g;
				int broughtBrews = donorDoses[SupplyType.BREW.ordinal()];
				return Math.max(0, baseFloor - broughtBrews);
			}
			case TEARS:
			{
				int baseFloor = (noHelp ? 4 : 8) * g;
				int broughtRestores = donorDoses[SupplyType.RESTORE.ordinal()];
				return Math.max(0, baseFloor - broughtRestores);
			}
			case SCARAB:
				return (invocations.isDehydration() ? 4 : 2) * g;
			case SILK:
				return (invocations.isDehydration() ? 4 : 2) * g;
			default:
				return Integer.MAX_VALUE;
		}
	}
}
