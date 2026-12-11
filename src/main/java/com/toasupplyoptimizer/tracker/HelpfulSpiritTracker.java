package com.toasupplyoptimizer.tracker;

import com.toasupplyoptimizer.model.BundleType;
import com.toasupplyoptimizer.model.SupplyVector;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import lombok.Getter;
import net.runelite.api.Client;
import net.runelite.api.ItemContainer;
import net.runelite.api.WorldView;
import net.runelite.api.events.ItemContainerChanged;
import net.runelite.api.events.MenuOptionClicked;
import net.runelite.api.events.VarbitChanged;
import net.runelite.api.events.WidgetLoaded;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.api.widgets.Widget;

/**
 * Tracks Helpful Spirit interface opens, exact bundle contents (Life/Chaos/Power),
 * Spirit pass (#1 vs #2), and bundle selection claims.
 */
public class HelpfulSpiritTracker
{
	public static final int NEXUS_REGION_ID = 14160;
	public static final int LOBBY_REGION_ID = 13454;

	private static final Set<Integer> TOA_RAID_REGIONS = new HashSet<>();
	private static final Set<Integer> TOA_PATH_BOSS_REGIONS = new HashSet<>();

	static
	{
		// Nexus + Wardens
		TOA_RAID_REGIONS.add(NEXUS_REGION_ID);
		TOA_RAID_REGIONS.add(15184); // Wardens p1-p2
		TOA_RAID_REGIONS.add(15696); // Wardens p3-p4
		TOA_RAID_REGIONS.add(14672); // Tomb / Vault

		// 4 Path puzzle + boss regions
		int[] pathRegions = {
			15698, 15700, // Crondis / Zebak
			14162, 14164, // Scabaras / Kephri
			14674, 14676, // Het / Akkha
			15186, 15188  // Apmeken / Ba-Ba
		};
		for (int r : pathRegions)
		{
			TOA_RAID_REGIONS.add(r);
		}

		// Boss room regions specifically (used to count completed paths if plugin started mid-raid)
		TOA_PATH_BOSS_REGIONS.add(15700); // Zebak
		TOA_PATH_BOSS_REGIONS.add(14164); // Kephri
		TOA_PATH_BOSS_REGIONS.add(14676); // Akkha
		TOA_PATH_BOSS_REGIONS.add(15188); // Ba-Ba
	}

	private final Client client;

	private final Map<BundleType, SupplyVector> currentOffers = new EnumMap<>(BundleType.class);
	private final Set<Integer> visitedBossRegions = new HashSet<>();

	@Getter
	private volatile int spiritPass = 1;

	@Getter
	private volatile int claimedCountThisRaid = 0;

	@Getter
	private volatile BundleType claimedBundleThisPass = null;

	@Getter
	private volatile boolean manualPassOverride = false;

	private volatile BundleType pendingClaimedBundle = null;
	private volatile boolean passAdvancedFlag = false;
	private int lastClaimedVarbit = 0;

	public HelpfulSpiritTracker(Client client)
	{
		this.client = client;
	}

	private int[] getMapRegions()
	{
		WorldView wv = client.getTopLevelWorldView();
		return wv == null ? null : wv.getMapRegions();
	}

	public boolean isInToaRaid()
	{
		int[] regions = getMapRegions();
		if (regions == null)
		{
			return false;
		}
		for (int region : regions)
		{
			if (TOA_RAID_REGIONS.contains(region))
			{
				return true;
			}
		}
		return false;
	}

	public boolean isInLobby()
	{
		int[] regions = getMapRegions();
		if (regions == null)
		{
			return false;
		}
		for (int region : regions)
		{
			if (region == LOBBY_REGION_ID)
			{
				return true;
			}
		}
		return false;
	}

	public boolean isInNexus()
	{
		int[] regions = getMapRegions();
		if (regions == null)
		{
			return false;
		}
		for (int region : regions)
		{
			if (region == NEXUS_REGION_ID)
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * Syncs {@code lastClaimedVarbit} from the live client on startup/login inside a raid
	 * so relogging after Spirit #1 still detects the Spirit #2 varbit reset (1 -> 0).
	 */
	public void syncClaimedVarbitFromClient()
	{
		if (client == null || !isInToaRaid())
		{
			return;
		}
		int val = client.getVarbitValue(VarbitID.TOA_MIDRAIDLOOT_CLAIMED);
		lastClaimedVarbit = val;
		if (val > 0 && claimedCountThisRaid == 0)
		{
			claimedCountThisRaid = 1;
		}
	}

	/**
	 * Updates visited boss regions and advances {@code spiritPass} to 2 when entering Path 3+.
	 *
	 * @return true if {@code spiritPass} changed (caller should clear stale Spirit #1 offers/result)
	 */
	public boolean updateRegionProgress()
	{
		int[] regions = getMapRegions();
		if (regions == null)
		{
			return false;
		}
		for (int r : regions)
		{
			if (TOA_PATH_BOSS_REGIONS.contains(r))
			{
				visitedBossRegions.add(r);
			}
		}
		if (!manualPassOverride)
		{
			// Only advance to Spirit #2 once the Spirit #1 claim varbit has reset back to 0
			// (or after entering a 3rd boss room), never while still in the Spirit #1 Nexus.
			int nextPass = ((claimedCountThisRaid >= 1 && lastClaimedVarbit == 0) || visitedBossRegions.size() >= 3)
				? 2
				: 1;
			if (nextPass != spiritPass)
			{
				spiritPass = nextPass;
				currentOffers.clear();
				claimedBundleThisPass = null;
				pendingClaimedBundle = null;
				passAdvancedFlag = true;
				return true;
			}
		}
		return false;
	}

	public boolean consumePassAdvancedFlag()
	{
		boolean was = passAdvancedFlag;
		passAdvancedFlag = false;
		return was;
	}

	public void clearManualPassOverride()
	{
		this.manualPassOverride = false;
	}

	public void setManualSpiritPass(int pass)
	{
		this.spiritPass = pass == 2 ? 2 : 1;
		this.manualPassOverride = true;
	}

	public Map<BundleType, SupplyVector> getCurrentOffers()
	{
		return Collections.unmodifiableMap(new EnumMap<>(currentOffers));
	}

	public boolean hasAllThreeOffers()
	{
		return currentOffers.containsKey(BundleType.LIFE)
			&& currentOffers.containsKey(BundleType.CHAOS)
			&& currentOffers.containsKey(BundleType.POWER);
	}

	public boolean onWidgetLoaded(WidgetLoaded event)
	{
		if (event.getGroupId() != InterfaceID.TOA_MIDRAID_LOOT)
		{
			return false;
		}
		boolean passChanged = updateRegionProgress();
		boolean updated = readAllBundleContainers() || passChanged;
		// Always clear stale claim/pending state when reopening an unclaimed Helpful Spirit
		// (even if the 3 bundle containers haven't changed, e.g. after a failed 28/28 inventory claim).
		if (client.getVarbitValue(VarbitID.TOA_MIDRAIDLOOT_CLAIMED) == 0)
		{
			if (claimedBundleThisPass != null || pendingClaimedBundle != null)
			{
				claimedBundleThisPass = null;
				pendingClaimedBundle = null;
				updated = true;
			}
		}
		return updated;
	}

	public boolean onItemContainerChanged(ItemContainerChanged event)
	{
		BundleType bundle = BundleType.byInventoryId(event.getContainerId());
		if (bundle == null)
		{
			return false;
		}
		SupplyVector vec = SupplyItemMapper.fromItems(event.getItemContainer().getItems(), true);
		SupplyVector prev = currentOffers.put(bundle, vec);
		return !vec.equals(prev);
	}

	public boolean onMenuOptionClicked(MenuOptionClicked event)
	{
		Widget w = event.getWidget();
		if (w == null)
		{
			return false;
		}
		BundleType clicked = BundleType.bySelectWidgetId(w.getId());
		if (clicked != null && "Choose".equalsIgnoreCase(event.getMenuOption()))
		{
			// Record pending bundle selection; commit only when TOA_MIDRAIDLOOT_CLAIMED varbit confirms
			// so a failed 28/28 full-inventory click never locks the wrong bundle or seeds phantom pouch supplies.
			pendingClaimedBundle = clicked;
			return false;
		}
		return false;
	}

	/**
	 * Handles Helpful Spirit claim/reset varbit transitions.
	 *
	 * @return true if claim or pass state changed
	 */
	public boolean onVarbitChanged(VarbitChanged event)
	{
		if (event.getVarbitId() == VarbitID.TOA_MIDRAIDLOOT_CLAIMED)
		{
			int val = event.getValue();
			if (val > 0 && lastClaimedVarbit == 0)
			{
				claimedCountThisRaid++;
				lastClaimedVarbit = val;
				if (pendingClaimedBundle != null)
				{
					claimedBundleThisPass = pendingClaimedBundle;
					pendingClaimedBundle = null;
				}
				return true;
			}
			if (val == 0 && lastClaimedVarbit > 0)
			{
				// New Helpful Spirit appeared (Spirit #2): clear any sticky manual pass override too
				lastClaimedVarbit = 0;
				manualPassOverride = false;
				currentOffers.clear();
				claimedBundleThisPass = null;
				pendingClaimedBundle = null;
				if (claimedCountThisRaid >= 1)
				{
					spiritPass = 2;
					passAdvancedFlag = true;
				}
				return true;
			}
		}
		return false;
	}

	public void resetRaid()
	{
		currentOffers.clear();
		visitedBossRegions.clear();
		spiritPass = 1;
		claimedCountThisRaid = 0;
		claimedBundleThisPass = null;
		pendingClaimedBundle = null;
		passAdvancedFlag = false;
		manualPassOverride = false;
		lastClaimedVarbit = 0;
	}

	private boolean readAllBundleContainers()
	{
		boolean changed = false;
		for (BundleType type : BundleType.values())
		{
			ItemContainer container = client.getItemContainer(type.getInventoryId());
			if (container != null)
			{
				SupplyVector vec = SupplyItemMapper.fromItems(container.getItems(), true);
				SupplyVector prev = currentOffers.put(type, vec);
				if (!vec.equals(prev))
				{
					changed = true;
				}
			}
		}
		return changed;
	}
}
