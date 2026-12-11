package com.toasupplyoptimizer.tracker;

import com.toasupplyoptimizer.model.SupplyType;
import com.toasupplyoptimizer.solver.DropPlanGenerator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.Value;
import net.runelite.api.Tile;
import net.runelite.api.TileItem;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.ItemDespawned;
import net.runelite.api.events.ItemSpawned;

/**
 * Event-driven tracker for dropped ToA supply items on the Nexus floor.
 * Uses {@link ItemSpawned} and {@link ItemDespawned} exclusively (no scene scanning)
 * and matches ground supplies against the active group drop plan so each player sees
 * bright pickup highlights for their own items and subtle recipient labels for teammates' items.
 */
public class GroundDropTracker
{
	public static final class TrackedGroundItem
	{
		private final WorldPoint location;
		private final int itemId;
		private final SupplyType supplyType;
		private final int doses;
		private String assignedRecipient;

		public TrackedGroundItem(WorldPoint location, int itemId, SupplyType supplyType, int doses)
		{
			this.location = location;
			this.itemId = itemId;
			this.supplyType = supplyType;
			this.doses = doses;
		}

		public WorldPoint getLocation()
		{
			return location;
		}

		public int getItemId()
		{
			return itemId;
		}

		public SupplyType getSupplyType()
		{
			return supplyType;
		}

		public int getDoses()
		{
			return doses;
		}
	}

	@Value
	public static class GroundDropMarker
	{
		WorldPoint location;
		SupplyType supplyType;
		String recipientName;
		boolean forLocalPlayer;
		int stackIndex;

		public String formatLabel()
		{
			if (forLocalPlayer)
			{
				return "PICK UP: " + supplyType.getShortName();
			}
			return "For " + recipientName + " (" + supplyType.getShortName() + ")";
		}
	}

	private final List<TrackedGroundItem> spawnedItems = new ArrayList<>();
	private final Map<SupplyType, List<DemandBucket>> cachedNexusDemand = new HashMap<>();
	private volatile List<GroundDropMarker> activeMarkers = Collections.emptyList();

	public synchronized boolean onItemSpawned(ItemSpawned event, boolean inNexus)
	{
		if (!inNexus || event == null || event.getTile() == null || event.getItem() == null)
		{
			return false;
		}
		return trackSpawnedItem(event.getTile(), event.getItem());
	}

	public synchronized boolean onItemDespawned(ItemDespawned event)
	{
		if (event == null || event.getTile() == null || event.getItem() == null)
		{
			return false;
		}
		return untrackDespawnedItem(event.getTile().getWorldLocation(), event.getItem().getId());
	}

	boolean trackSpawnedItem(Tile tile, TileItem item)
	{
		return addGroundItem(tile.getWorldLocation(), item.getId());
	}

	synchronized boolean addGroundItem(WorldPoint location, int itemId)
	{
		SupplyItemMapper.SupplyItemInfo info = SupplyItemMapper.lookup(itemId);
		if (location == null || info == null || !info.getType().isToaSupply())
		{
			return false;
		}
		spawnedItems.add(new TrackedGroundItem(location, itemId, info.getType(), info.getDoses()));
		return true;
	}

	synchronized boolean untrackDespawnedItem(WorldPoint location, int itemId)
	{
		if (location == null || spawnedItems.isEmpty())
		{
			return false;
		}
		Iterator<TrackedGroundItem> it = spawnedItems.iterator();
		while (it.hasNext())
		{
			TrackedGroundItem cur = it.next();
			if (cur.getItemId() == itemId && location.equals(cur.getLocation()))
			{
				it.remove();
				// Decrement cached Nexus demand for this supply type when an item leaves the floor
				List<DemandBucket> cached = cachedNexusDemand.get(cur.getSupplyType());
				if (cached != null)
				{
					for (DemandBucket b : cached)
					{
						if (cur.assignedRecipient != null && cur.assignedRecipient.equalsIgnoreCase(b.recipient) && b.remainingDoses > 0)
						{
							b.remainingDoses = Math.max(0, b.remainingDoses - cur.getDoses());
							break;
						}
					}
					cached.removeIf(b -> b.remainingDoses <= 0);
					if (cached.isEmpty())
					{
						cachedNexusDemand.remove(cur.getSupplyType());
					}
				}
				return true;
			}
		}
		return false;
	}

	public synchronized void clear()
	{
		spawnedItems.clear();
		cachedNexusDemand.clear();
		activeMarkers = Collections.emptyList();
	}

	/**
	 * Matches currently spawned Nexus ground items against the active group drop plan
	 * and precomputes lightweight render markers.
	 *
	 * <p>Caches unfulfilled Nexus demand so if a donor's WebSocket inventory update arrives
	 * slightly before OSRS delivers {@code ItemSpawned}, the receiver still sees {@code PICK UP}.
	 * Recomputes recipient assignments dynamically from live/cached demand so stacked multi-recipient
	 * piles keep accurate labels when one teammate picks up before another.</p>
	 */
	public synchronized void recompute(
		String localPlayerName,
		List<DropPlanGenerator.DropTransfer> dropPlan,
		boolean activeInNexus
	)
	{
		if (!activeInNexus)
		{
			cachedNexusDemand.clear();
			activeMarkers = Collections.emptyList();
			return;
		}

		// Build live demand buckets from the latest drop plan
		Map<SupplyType, List<DemandBucket>> liveDemand = new HashMap<>();
		if (dropPlan != null)
		{
			for (DropPlanGenerator.DropTransfer t : dropPlan)
			{
				if (t.getDoses() <= 0 || t.getToPlayer() == null)
				{
					continue;
				}
				liveDemand
					.computeIfAbsent(t.getSupplyType(), k -> new ArrayList<>())
					.add(new DemandBucket(t.getToPlayer(), t.getDoses()));
			}
		}

		// Track which supply types currently have items sitting on the Nexus floor
		Map<SupplyType, Integer> floorDosesByType = new HashMap<>();
		for (TrackedGroundItem item : spawnedItems)
		{
			floorDosesByType.merge(item.getSupplyType(), item.getDoses(), Integer::sum);
		}

		// Sync cachedNexusDemand:
		// - If NO items of a supply type are currently on the floor, mirror liveDemand directly.
		// - While items ARE on the floor (e.g. donor is dropping 3 Salts/Nectars one by one),
		//   NEVER shrink cachedNexusDemand just because the donor's inventory went down;
		//   only raise it if floor + live exceeds cached (e.g. donor picked one back up or teammate scanned late).
		for (SupplyType type : SupplyType.TOA_SUPPLIES)
		{
			List<DemandBucket> live = liveDemand.get(type);
			int floorDoses = floorDosesByType.getOrDefault(type, 0);
			if (floorDoses <= 0)
			{
				if (live != null && !live.isEmpty())
				{
					cachedNexusDemand.put(type, copyBuckets(live));
				}
				// Note: when live is empty and floorDoses == 0, keep cachedNexusDemand until clear() or despawn
				// so a donor's WS inventory update arriving slightly before ItemSpawned never wipes pickup labels.
			}
			else if (live != null && !live.isEmpty())
			{
				List<DemandBucket> cached = cachedNexusDemand.get(type);
				int cachedTotal = sumBucketDoses(cached);
				int liveTotal = sumBucketDoses(live);
				if (cached == null || cached.isEmpty())
				{
					cachedNexusDemand.put(type, copyBuckets(live));
				}
				else if (liveTotal > cachedTotal)
				{
					cachedNexusDemand.put(type, copyBuckets(live));
				}
				else if (floorDoses + liveTotal > cachedTotal)
				{
					// E.g. donor dropped 3, picked up 1 (cached decremented 12 -> 8, floor=8, live=4):
					// top up cached demand back to floor + live so re-dropping the 3rd item still gets labeled!
					int deficit = (floorDoses + liveTotal) - cachedTotal;
					DemandBucket primaryLive = live.get(0);
					boolean merged = false;
					for (DemandBucket cb : cached)
					{
						if (cb.recipient.equalsIgnoreCase(primaryLive.recipient))
						{
							cb.remainingDoses += deficit;
							merged = true;
							break;
						}
					}
					if (!merged)
					{
						cached.add(new DemandBucket(primaryLive.recipient, deficit));
					}
				}
			}
		}

		if (spawnedItems.isEmpty())
		{
			activeMarkers = Collections.emptyList();
			return;
		}

		// Working demand map: always use cachedNexusDemand (which preserves full multi-item floor demand
		// as the donor drops 1st, 2nd, 3rd item), prioritizing local player & currently-needing recipients.
		Map<SupplyType, List<DemandBucket>> workingDemand = new HashMap<>();
		for (SupplyType type : SupplyType.TOA_SUPPLIES)
		{
			List<DemandBucket> source = cachedNexusDemand.get(type);
			if (source == null || source.isEmpty())
			{
				source = liveDemand.get(type);
			}
			if (source == null || source.isEmpty())
			{
				continue;
			}
			List<DemandBucket> copy = copyBuckets(source);
			if (!copy.isEmpty())
			{
				List<DemandBucket> liveForType = liveDemand.get(type);
				copy.sort((a, b) ->
				{
					// 1. Recipients still actively needing this type in liveDemand come first
					boolean aLive = containsRecipient(liveForType, a.recipient);
					boolean bLive = containsRecipient(liveForType, b.recipient);
					if (aLive != bLive)
					{
						return Boolean.compare(bLive, aLive);
					}
					// 2. Local player takes priority over teammates
					if (localPlayerName != null)
					{
						boolean aLocal = localPlayerName.equalsIgnoreCase(a.recipient);
						boolean bLocal = localPlayerName.equalsIgnoreCase(b.recipient);
						if (aLocal != bLocal)
						{
							return Boolean.compare(bLocal, aLocal);
						}
					}
					return 0;
				});
				workingDemand.put(type, copy);
			}
		}

		Map<WorldPoint, Integer> stackCountByTile = new LinkedHashMap<>();
		List<GroundDropMarker> nextMarkers = new ArrayList<>();

		for (TrackedGroundItem item : spawnedItems)
		{
			String recipient = null;
			List<DemandBucket> buckets = workingDemand.get(item.getSupplyType());
			if (buckets != null)
			{
				for (DemandBucket b : buckets)
				{
					if (b.remainingDoses > 0)
					{
						recipient = b.recipient;
						b.remainingDoses = Math.max(0, b.remainingDoses - item.getDoses());
						break;
					}
				}
			}

			// If live/cached demand didn't cover it, retain a previously matched recipient only if no live plan contradicted it
			if (recipient == null && !liveDemand.containsKey(item.getSupplyType()))
			{
				recipient = item.assignedRecipient;
			}
			item.assignedRecipient = recipient;

			if (recipient == null)
			{
				continue;
			}

			int stackIdx = stackCountByTile.getOrDefault(item.getLocation(), 0);
			stackCountByTile.put(item.getLocation(), stackIdx + 1);

			boolean isLocal = localPlayerName != null && localPlayerName.equalsIgnoreCase(recipient);
			nextMarkers.add(new GroundDropMarker(
				item.getLocation(),
				item.getSupplyType(),
				recipient,
				isLocal,
				stackIdx
			));
		}

		activeMarkers = Collections.unmodifiableList(nextMarkers);
	}

	public List<GroundDropMarker> getActiveMarkers()
	{
		return activeMarkers;
	}

	/**
	 * Returns the set of ToA supply types currently spawned on the Nexus floor.
	 */
	public synchronized Set<SupplyType> getActiveSupplyTypes()
	{
		if (spawnedItems.isEmpty())
		{
			return Collections.emptySet();
		}
		Set<SupplyType> types = EnumSet.noneOf(SupplyType.class);
		for (TrackedGroundItem item : spawnedItems)
		{
			types.add(item.getSupplyType());
		}
		return Collections.unmodifiableSet(types);
	}

	private static List<DemandBucket> copyBuckets(List<DemandBucket> source)
	{
		List<DemandBucket> copy = new ArrayList<>(source.size());
		for (DemandBucket b : source)
		{
			if (b.remainingDoses > 0)
			{
				copy.add(new DemandBucket(b.recipient, b.remainingDoses));
			}
		}
		return copy;
	}

	private static int sumBucketDoses(List<DemandBucket> buckets)
	{
		if (buckets == null)
		{
			return 0;
		}
		int sum = 0;
		for (DemandBucket b : buckets)
		{
			sum += Math.max(0, b.remainingDoses);
		}
		return sum;
	}

	private static boolean containsRecipient(List<DemandBucket> buckets, String name)
	{
		if (buckets == null || name == null)
		{
			return false;
		}
		for (DemandBucket b : buckets)
		{
			if (b.remainingDoses > 0 && name.equalsIgnoreCase(b.recipient))
			{
				return true;
			}
		}
		return false;
	}

	private static final class DemandBucket
	{
		final String recipient;
		int remainingDoses;

		DemandBucket(String recipient, int remainingDoses)
		{
			this.recipient = recipient;
			this.remainingDoses = remainingDoses;
		}
	}
}
