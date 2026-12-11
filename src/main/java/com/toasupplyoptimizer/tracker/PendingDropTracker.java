package com.toasupplyoptimizer.tracker;

import com.toasupplyoptimizer.model.SupplyType;
import com.toasupplyoptimizer.model.SupplyVector;
import com.toasupplyoptimizer.solver.DropPlanGenerator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.Value;

/**
 * Tracks the local player's pending drop transfers in the Nexus and precomputes
 * lightweight per-SupplyType highlight instructions for inventory and supply pouch overlays.
 */
public class PendingDropTracker
{
	@Value
	public static class HighlightTask
	{
		SupplyType supplyType;
		int remainingDoses;
		String targetShortName;
		boolean shareBeforeRoom;

		public String badgeText(boolean forPouch)
		{
			String prefix = forPouch ? "OUT" : (shareBeforeRoom ? "SHR" : "DRP");
			if (targetShortName != null && !targetShortName.isEmpty())
			{
				return prefix + ">" + targetShortName;
			}
			return prefix;
		}
	}

	private final Map<SupplyType, Integer> confirmedDroppedDoses = new EnumMap<>(SupplyType.class);
	private final Map<SupplyType, Integer> pendingClickDroppedDoses = new EnumMap<>(SupplyType.class);
	private int pendingClickTicksLeft = 0;
	private final Map<SupplyType, Integer> baselinePlannedDoses = new EnumMap<>(SupplyType.class);
	private final Map<SupplyType, String> baselineTargetLabels = new EnumMap<>(SupplyType.class);
	private final Map<SupplyType, Boolean> baselineShareOnly = new EnumMap<>(SupplyType.class);
	private SupplyVector lastObservedCombined = null;
	private volatile Map<SupplyType, HighlightTask> inventoryDrops = Collections.emptyMap();
	private volatile Map<SupplyType, HighlightTask> pouchWithdraws = Collections.emptyMap();

	/**
	 * Records an optimistic Nexus {@code Drop} click so the highlight clears immediately;
	 * promoted to confirmed drop credit once inventory actually decreases, or automatically
	 * reverted after 3 game ticks if the click was cancelled/failed.
	 */
	public synchronized void recordDroppedItem(int itemId)
	{
		SupplyItemMapper.SupplyItemInfo info = SupplyItemMapper.lookup(itemId);
		if (info != null && info.getType().isToaSupply())
		{
			SupplyType type = info.getType();
			int planned = baselinePlannedDoses.getOrDefault(type, 0);
			if (planned > 0)
			{
				int confirmed = confirmedDroppedDoses.getOrDefault(type, 0);
				int pending = pendingClickDroppedDoses.getOrDefault(type, 0);
				int cap = Math.max(0, planned - confirmed);
				if (cap > 0)
				{
					pendingClickDroppedDoses.put(type, Math.min(cap, pending + info.getDoses()));
					pendingClickTicksLeft = 3;
				}
			}
		}
	}

	/**
	 * Expires unconfirmed optimistic drop clicks after 3 game ticks if the item never left inventory.
	 *
	 * @return true if any unconfirmed drop click expired (caller should refresh highlights)
	 */
	public synchronized boolean onGameTick()
	{
		if (pendingClickDroppedDoses.isEmpty())
		{
			return false;
		}
		if (pendingClickTicksLeft > 0)
		{
			pendingClickTicksLeft--;
			return false;
		}
		pendingClickDroppedDoses.clear();
		return true;
	}

	/**
	 * Clears drop progress (e.g. when leaving the Nexus or advancing to a new Spirit pass).
	 */
	public synchronized void clear()
	{
		confirmedDroppedDoses.clear();
		pendingClickDroppedDoses.clear();
		pendingClickTicksLeft = 0;
		baselinePlannedDoses.clear();
		baselineTargetLabels.clear();
		baselineShareOnly.clear();
		lastObservedCombined = null;
		inventoryDrops = Collections.emptyMap();
		pouchWithdraws = Collections.emptyMap();
	}

	/**
	 * Reconciles confirmed server inventory decreases (drops) and increases (pickups) strictly
	 * on the client thread using an atomic {@link LocalSupplyTracker.SupplySnapshot}, so background
	 * solver threads can never trigger false pickup resets from half-updated inventory/pouch states.
	 */
	public synchronized void reconcileLocalSupplies(SupplyVector combined)
	{
		if (combined == null)
		{
			return;
		}
		if (lastObservedCombined != null)
		{
			for (SupplyType type : SupplyType.TOA_SUPPLIES)
			{
				int delta = combined.get(type) - lastObservedCombined.get(type);
				if (delta < 0)
				{
					int pending = pendingClickDroppedDoses.getOrDefault(type, 0);
					if (pending > 0)
					{
						int confirmedNow = Math.min(pending, -delta);
						confirmedDroppedDoses.merge(type, confirmedNow, Integer::sum);
						int remPending = pending - confirmedNow;
						if (remPending <= 0)
						{
							pendingClickDroppedDoses.remove(type);
						}
						else
						{
							pendingClickDroppedDoses.put(type, remPending);
						}
					}
				}
				else if (delta > 0)
				{
					// Picked up dropped supply -> reduce drop credit so DROP highlight immediately returns
					int toReclaim = delta;
					int pending = pendingClickDroppedDoses.getOrDefault(type, 0);
					if (pending > 0)
					{
						int take = Math.min(pending, toReclaim);
						toReclaim -= take;
						if (pending - take <= 0)
						{
							pendingClickDroppedDoses.remove(type);
						}
						else
						{
							pendingClickDroppedDoses.put(type, pending - take);
						}
					}
					int confirmed = confirmedDroppedDoses.getOrDefault(type, 0);
					if (toReclaim > 0 && confirmed > 0)
					{
						int remConfirmed = confirmed - toReclaim;
						if (remConfirmed <= 0)
						{
							confirmedDroppedDoses.remove(type);
						}
						else
						{
							confirmedDroppedDoses.put(type, remConfirmed);
						}
					}
				}
			}
		}
		lastObservedCombined = combined;
	}

	/**
	 * Recomputes lightweight highlight maps for inventory and pouch overlays.
	 */
	public synchronized void recompute(
		String localPlayerName,
		List<DropPlanGenerator.DropTransfer> fullDropPlan,
		SupplyVector currentInventory,
		SupplyVector currentPouch,
		boolean activeInNexus
	)
	{
		recompute(0L, localPlayerName, fullDropPlan, currentInventory, currentPouch, activeInNexus, null, true);
	}

	public synchronized void recompute(
		String localPlayerName,
		List<DropPlanGenerator.DropTransfer> fullDropPlan,
		SupplyVector currentInventory,
		SupplyVector currentPouch,
		boolean activeInNexus,
		Set<SupplyType> groundSupplyTypesOnFloor
	)
	{
		recompute(0L, localPlayerName, fullDropPlan, currentInventory, currentPouch, activeInNexus, groundSupplyTypesOnFloor, true);
	}

	/**
	 * Recomputes lightweight highlight maps for inventory and pouch overlays.
	 *
	 * @param reconcileSupplies true when called on the client thread (or unit tests) to reconcile drops/pickups;
	 *                          false when called from the background solver thread so stale snapshots never corrupt drop credits
	 */
	public synchronized void recompute(
		long localMemberId,
		String localPlayerName,
		List<DropPlanGenerator.DropTransfer> fullDropPlan,
		SupplyVector currentInventory,
		SupplyVector currentPouch,
		boolean activeInNexus,
		Set<SupplyType> groundSupplyTypesOnFloor,
		boolean reconcileSupplies
	)
	{
		if (!activeInNexus || (localMemberId == 0L && localPlayerName == null))
		{
			inventoryDrops = Collections.emptyMap();
			pouchWithdraws = Collections.emptyMap();
			return;
		}

		SupplyVector safeInv = currentInventory == null ? SupplyVector.EMPTY : currentInventory;
		SupplyVector safePouch = currentPouch == null ? SupplyVector.EMPTY : currentPouch;
		if (reconcileSupplies)
		{
			reconcileLocalSupplies(safeInv.add(safePouch));
		}

		// Sum live planned drop doses per SupplyType where local player is the donor (matched by memberId when available)
		Map<SupplyType, Integer> livePlanned = new EnumMap<>(SupplyType.class);
		Map<SupplyType, List<String>> targetsByType = new EnumMap<>(SupplyType.class);
		Map<SupplyType, Boolean> shareOnlyByType = new EnumMap<>(SupplyType.class);

		if (fullDropPlan != null)
		{
			for (DropPlanGenerator.DropTransfer t : fullDropPlan)
			{
				boolean isLocalDonor = (localMemberId != 0L && t.getFromMemberId() != 0L)
					? (localMemberId == t.getFromMemberId())
					: (localPlayerName != null && localPlayerName.equalsIgnoreCase(t.getFromPlayer()));
				if (isLocalDonor && t.getDoses() > 0)
				{
					livePlanned.merge(t.getSupplyType(), t.getDoses(), Integer::sum);
					targetsByType.computeIfAbsent(t.getSupplyType(), k -> new ArrayList<>())
						.add(shortenName(t.getToPlayer()));
					shareOnlyByType.merge(t.getSupplyType(), t.isShareBeforeRoom(), (prev, cur) -> prev && cur);
				}
			}
		}

		// Anchor baseline planned doses before drops begin, so recomputing the live drop plan
		// after partial drops doesn't double-subtract dropped credit when picking 1 of 2 items back up.
		for (SupplyType type : SupplyType.TOA_SUPPLIES)
		{
			int live = livePlanned.getOrDefault(type, 0);
			int confirmed = confirmedDroppedDoses.getOrDefault(type, 0);
			int pending = pendingClickDroppedDoses.getOrDefault(type, 0);
			int dropped = confirmed + pending;
			if (dropped <= 0)
			{
				if (live > 0)
				{
					baselinePlannedDoses.put(type, live);
					baselineTargetLabels.put(type, targetsByType.get(type).get(0));
					baselineShareOnly.put(type, Boolean.TRUE.equals(shareOnlyByType.get(type)));
				}
				else
				{
					baselinePlannedDoses.remove(type);
					baselineTargetLabels.remove(type);
					baselineShareOnly.remove(type);
				}
			}
			else
			{
				int prevBase = baselinePlannedDoses.getOrDefault(type, 0);
				// Once all originally planned drops are confirmed (confirmed >= prevBase, no unconfirmed click)
				// AND none of this supply type remains on the Nexus floor, the transfer is complete!
				if (pending == 0 && confirmed >= prevBase
					&& groundSupplyTypesOnFloor != null && !groundSupplyTypesOnFloor.contains(type))
				{
					confirmedDroppedDoses.remove(type);
					if (live > 0)
					{
						baselinePlannedDoses.put(type, live);
						baselineTargetLabels.put(type, targetsByType.get(type).get(0));
						baselineShareOnly.put(type, Boolean.TRUE.equals(shareOnlyByType.get(type)));
					}
					else
					{
						baselinePlannedDoses.remove(type);
						baselineTargetLabels.remove(type);
						baselineShareOnly.remove(type);
					}
					continue;
				}
				if (live > prevBase)
				{
					baselinePlannedDoses.put(type, live);
				}
				if (targetsByType.containsKey(type) && !baselineTargetLabels.containsKey(type))
				{
					baselineTargetLabels.put(type, targetsByType.get(type).get(0));
				}
			}
		}

		Map<SupplyType, HighlightTask> nextInv = new EnumMap<>(SupplyType.class);
		Map<SupplyType, HighlightTask> nextPouch = new EnumMap<>(SupplyType.class);

		for (Map.Entry<SupplyType, Integer> entry : baselinePlannedDoses.entrySet())
		{
			SupplyType type = entry.getKey();
			int dropped = confirmedDroppedDoses.getOrDefault(type, 0) + pendingClickDroppedDoses.getOrDefault(type, 0);
			int remaining = Math.max(0, entry.getValue() - dropped);
			if (remaining <= 0)
			{
				continue;
			}

			int inInv = safeInv.get(type);
			int inPouch = safePouch.get(type);
			String targetLabel = baselineTargetLabels.getOrDefault(type, "");
			boolean isShare = Boolean.TRUE.equals(baselineShareOnly.get(type));

			if (inInv > 0)
			{
				int invHighlightDoses = Math.min(remaining, inInv);
				nextInv.put(type, new HighlightTask(type, invHighlightDoses, targetLabel, isShare));
			}

			int stillNeededFromPouch = Math.max(0, remaining - inInv);
			if (stillNeededFromPouch > 0 && inPouch > 0)
			{
				nextPouch.put(type, new HighlightTask(type, Math.min(stillNeededFromPouch, inPouch), targetLabel, isShare));
			}
		}

		inventoryDrops = Collections.unmodifiableMap(nextInv);
		pouchWithdraws = Collections.unmodifiableMap(nextPouch);
	}

	public Map<SupplyType, HighlightTask> getInventoryDrops()
	{
		return inventoryDrops;
	}

	public Map<SupplyType, HighlightTask> getPouchWithdraws()
	{
		return pouchWithdraws;
	}

	public boolean hasPouchWithdraws()
	{
		return !pouchWithdraws.isEmpty();
	}

	private static String shortenName(String name)
	{
		if (name == null)
		{
			return "";
		}
		String trimmed = name.trim();
		return trimmed.length() <= 2 ? trimmed : trimmed.substring(0, 2);
	}
}
