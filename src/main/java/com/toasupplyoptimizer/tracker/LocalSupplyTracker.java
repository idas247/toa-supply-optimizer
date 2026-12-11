package com.toasupplyoptimizer.tracker;

import com.toasupplyoptimizer.model.AccountSharingType;
import com.toasupplyoptimizer.model.SupplyType;
import com.toasupplyoptimizer.model.SupplyVector;
import lombok.Getter;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.Item;
import net.runelite.api.ItemContainer;
import net.runelite.api.MenuAction;
import net.runelite.api.clan.ClanChannel;
import net.runelite.api.clan.ClanID;
import net.runelite.api.events.ChatMessage;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.ItemContainerChanged;
import net.runelite.api.events.MenuOptionClicked;
import net.runelite.api.events.WidgetLoaded;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.api.widgets.Widget;

/**
 * Built-in ToA Supply Pouch + Inventory + Gear tracker, extending the pouch delta-tracking
 * approach of ToaSuppliesPlugin so total remaining doses stay accurate even when the pouch is closed.
 */
public class LocalSupplyTracker
{
	private enum PendingBagAction
	{
		NONE,
		WITHDRAW,
		DEPOSIT
	}

	private final Client client;

	@Getter
	private volatile SupplyVector inventorySupplies = SupplyVector.EMPTY;

	@Getter
	private volatile SupplyVector pouchSupplies = SupplyVector.EMPTY;

	@Getter
	private volatile boolean hasSunKeris = false;

	@Getter
	private volatile boolean hasSupplyBag = false;

	@Getter
	private volatile boolean pouchAuthoritativelySynced = true;

	private SupplyVector preActionInventorySnapshot = null;
	private PendingBagAction pendingBagAction = PendingBagAction.NONE;
	private SupplyType pendingDepositType = null;
	private int pendingDepositMaxDoses = 0;
	private int pendingDiffTicks = 0;

	public LocalSupplyTracker(Client client)
	{
		this.client = client;
	}

	public boolean needsPouchOpenToSync()
	{
		return hasSupplyBag && !pouchAuthoritativelySynced;
	}

	/**
	 * Pre-seeds cached pouch contents when a Helpful Spirit bundle is claimed, in case
	 * container 810 has not been pushed yet, and flags the pouch as needing an Open to confirm exact sync.
	 */
	public void seedClaimedBundleIntoPouch(SupplyVector claimedBundle)
	{
		if (claimedBundle == null || claimedBundle.isEmpty())
		{
			return;
		}
		pouchSupplies = pouchSupplies.add(claimedBundle);
		pouchAuthoritativelySynced = false;
	}

	public SupplyVector getCombinedSupplies()
	{
		return inventorySupplies.add(pouchSupplies);
	}

	public AccountSharingType detectAccountSharingType()
	{
		int accountType = client.getVarbitValue(VarbitID.IRONMAN);
		// 0 = Normal, 1 = Ironman, 2 = UIM, 3 = HCIM, 4 = GIM, 5 = HCGIM, 6 = Unranked GIM
		if (accountType == 1 || accountType == 2 || accountType == 3)
		{
			return AccountSharingType.IRON;
		}
		if (accountType == 4 || accountType == 5 || accountType == 6)
		{
			return AccountSharingType.GIM;
		}
		return AccountSharingType.MAIN;
	}

	public String detectGimGroupName()
	{
		if (detectAccountSharingType() != AccountSharingType.GIM)
		{
			return "";
		}
		ClanChannel gimChannel = client.getClanChannel(ClanID.GROUP_IRONMAN);
		if (gimChannel == null || gimChannel.getName() == null)
		{
			return "";
		}
		return gimChannel.getName().trim();
	}

	/**
	 * Refreshes inventory, equipment, and supply pouch containers if currently available.
	 *
	 * @return true if tracked state changed
	 */
	public boolean refreshAll()
	{
		boolean changed = false;
		changed |= refreshInventoryAndGear();
		// Only read container 810 (TOA_MIDRAIDLOOT_BAG) if the player actually holds a supply bag
		// AND the bag widget is currently open/visible — otherwise container 810 may hold stale data
		// from earlier in the raid or a previous raid.
		Widget bagItems = client.getWidget(InterfaceID.ToaMidraidlootBag.ITEMS);
		if (hasSupplyBag && bagItems != null && !bagItems.isHidden())
		{
			ItemContainer bag = client.getItemContainer(InventoryID.TOA_MIDRAIDLOOT_BAG);
			if (bag != null)
			{
				SupplyVector updatedBag = SupplyItemMapper.fromItems(bag.getItems(), true);
				pouchAuthoritativelySynced = true;
				if (!updatedBag.equals(pouchSupplies))
				{
					pouchSupplies = updatedBag;
					changed = true;
				}
			}
		}
		return changed;
	}

	public boolean onWidgetLoaded(WidgetLoaded event)
	{
		if (event.getGroupId() != InterfaceID.TOA_MIDRAIDLOOT_BAG)
		{
			return false;
		}
		ItemContainer bag = client.getItemContainer(InventoryID.TOA_MIDRAIDLOOT_BAG);
		if (bag == null)
		{
			return false;
		}
		pouchAuthoritativelySynced = true;
		SupplyVector updatedBag = SupplyItemMapper.fromItems(bag.getItems(), true);
		if (!updatedBag.equals(pouchSupplies))
		{
			pouchSupplies = updatedBag;
			return true;
		}
		return false;
	}

	public boolean onItemContainerChanged(ItemContainerChanged event)
	{
		int id = event.getContainerId();
		if (id == InventoryID.TOA_MIDRAIDLOOT_BAG)
		{
			pouchAuthoritativelySynced = true;
			SupplyVector updatedBag = SupplyItemMapper.fromItems(event.getItemContainer().getItems(), true);
			if (!updatedBag.equals(pouchSupplies))
			{
				pouchSupplies = updatedBag;
				return true;
			}
			return false;
		}
		if (id == InventoryID.INV || id == InventoryID.WORN)
		{
			return refreshInventoryAndGear();
		}
		return false;
	}

	public boolean onMenuOptionClicked(MenuOptionClicked event)
	{
		Widget widget = event.getWidget();
		if (widget == null)
		{
			return false;
		}

		String option = event.getMenuOption();
		if (SupplyItemMapper.isSupplyBag(widget.getItemId())
			&& ("Withdraw 1".equals(option) || "Withdraw All".equals(option) || "Resupply".equals(option)))
		{
			snapshotInventoryForBagAction(PendingBagAction.WITHDRAW, null, 0);
			return false;
		}

		if ("Use".equals(option)
			&& event.getMenuAction() == MenuAction.WIDGET_TARGET_ON_WIDGET
			&& client.getSelectedWidget() != null)
		{
			int firstItemId = client.getSelectedWidget().getItemId();
			int secondItemId = widget.getItemId();

			SupplyItemMapper.SupplyItemInfo deposited = null;
			if (SupplyItemMapper.isToaSupplyItem(firstItemId) && SupplyItemMapper.isSupplyBag(secondItemId))
			{
				deposited = SupplyItemMapper.lookup(firstItemId);
			}
			else if (SupplyItemMapper.isSupplyBag(firstItemId) && SupplyItemMapper.isToaSupplyItem(secondItemId))
			{
				deposited = SupplyItemMapper.lookup(secondItemId);
			}
			if (deposited != null)
			{
				// Wait for server inventory confirmation (avoids 1-tick double-counting and phantom doses on cancel)
				snapshotInventoryForBagAction(PendingBagAction.DEPOSIT, deposited.getType(), deposited.getDoses());
				return false;
			}
		}

		// Any unrelated inventory/ground action cancels a stale pending bag snapshot so dropping/sipping
		// right after an empty Resupply cannot invent phantom pouch doses.
		if (preActionInventorySnapshot != null)
		{
			clearPendingBagAction();
		}

		return false;
	}

	private void snapshotInventoryForBagAction(PendingBagAction action, SupplyType depositType, int maxDoses)
	{
		ItemContainer inv = client.getItemContainer(InventoryID.INV);
		if (inv != null)
		{
			preActionInventorySnapshot = SupplyItemMapper.fromItems(inv.getItems(), true);
			pendingBagAction = action;
			pendingDepositType = depositType;
			pendingDepositMaxDoses = maxDoses;
			pendingDiffTicks = 3;
		}
	}

	private void clearPendingBagAction()
	{
		preActionInventorySnapshot = null;
		pendingBagAction = PendingBagAction.NONE;
		pendingDepositType = null;
		pendingDepositMaxDoses = 0;
		pendingDiffTicks = 0;
	}

	public boolean onGameTick(GameTick event)
	{
		if (preActionInventorySnapshot == null)
		{
			return false;
		}
		if (pendingDiffTicks > 0)
		{
			pendingDiffTicks--;
			return false;
		}

		// Timed out without an inventory change (action cancelled or bag full/empty)
		clearPendingBagAction();
		return false;
	}

	/**
	 * Applies inventory delta to the cached supply pouch (package-visible for unit testing).
	 */
	boolean applyInventoryWithdrawalDelta(SupplyVector beforeInvToa, SupplyVector afterInvToa)
	{
		return applyDirectionalBagDelta(beforeInvToa, afterInvToa, PendingBagAction.WITHDRAW, null, 0);
	}

	boolean applyDirectionalBagDelta(
		SupplyVector beforeInvToa,
		SupplyVector afterInvToa,
		PendingBagAction action,
		SupplyType depositType,
		int depositMaxDoses
	)
	{
		int[] pouchArr = pouchSupplies.toArray();
		boolean changed = false;

		for (SupplyType type : SupplyType.TOA_SUPPLIES)
		{
			int delta = afterInvToa.get(type) - beforeInvToa.get(type);
			if (delta == 0)
			{
				continue;
			}
			int idx = type.ordinal();
			if (action == PendingBagAction.WITHDRAW && delta > 0)
			{
				// Only count items that actually entered inventory from the pouch (ignore concurrent drops/sips)
				int next = Math.max(0, pouchArr[idx] - delta);
				if (next != pouchArr[idx])
				{
					pouchArr[idx] = next;
					changed = true;
				}
			}
			else if (action == PendingBagAction.DEPOSIT && delta < 0 && (depositType == null || type == depositType))
			{
				// Only count the targeted deposited supply leaving inventory into the pouch
				int deposited = depositMaxDoses > 0 ? Math.min(-delta, depositMaxDoses) : -delta;
				if (deposited > 0)
				{
					pouchArr[idx] += deposited;
					changed = true;
				}
			}
		}

		if (changed)
		{
			pouchSupplies = SupplyVector.fromArray(pouchArr);
		}
		return changed;
	}

	public boolean onChatMessage(ChatMessage event)
	{
		ChatMessageType type = event.getType();
		if (type != ChatMessageType.GAMEMESSAGE && type != ChatMessageType.SPAM)
		{
			return false;
		}
		String msg = event.getMessage();
		if (msg != null && msg.contains("The bag disintegrates"))
		{
			pouchAuthoritativelySynced = true;
			hasSupplyBag = false;
			if (!pouchSupplies.isEmpty())
			{
				pouchSupplies = SupplyVector.EMPTY;
				return true;
			}
		}
		return false;
	}

	public void resetRaid()
	{
		pouchSupplies = SupplyVector.EMPTY;
		hasSupplyBag = false;
		pouchAuthoritativelySynced = true;
		clearPendingBagAction();
	}

	private boolean refreshInventoryAndGear()
	{
		ItemContainer inv = client.getItemContainer(InventoryID.INV);
		ItemContainer worn = client.getItemContainer(InventoryID.WORN);

		SupplyVector nextInv = inv == null ? SupplyVector.EMPTY : SupplyItemMapper.fromItems(inv.getItems(), false);
		boolean nextKeris = containsSunKeris(inv) || containsSunKeris(worn);
		boolean nextHasBag = inv != null && containsSupplyBag(inv);

		// If a bag withdraw/resupply/deposit was initiated, apply the exact inventory delta atomically
		// in the same event as the inventory update so combined (inv + pouch) never transiently spikes.
		boolean bagDeltaChanged = false;
		if (inv != null && preActionInventorySnapshot != null && pendingBagAction != PendingBagAction.NONE)
		{
			SupplyVector nowInvToa = SupplyItemMapper.fromItems(inv.getItems(), true);
			if (!nowInvToa.equals(preActionInventorySnapshot))
			{
				bagDeltaChanged = applyDirectionalBagDelta(
					preActionInventorySnapshot,
					nowInvToa,
					pendingBagAction,
					pendingDepositType,
					pendingDepositMaxDoses
				);
				clearPendingBagAction();
			}
		}

		boolean changed = bagDeltaChanged
			|| !nextInv.equals(inventorySupplies)
			|| nextKeris != hasSunKeris
			|| nextHasBag != hasSupplyBag;

		// If the player gained a supply bag without container 810 having updated, flag it for sync
		if (nextHasBag && !hasSupplyBag && pouchSupplies.isEmpty())
		{
			pouchAuthoritativelySynced = false;
		}

		inventorySupplies = nextInv;
		hasSunKeris = nextKeris;
		hasSupplyBag = nextHasBag;

		// If the player has no supply bag in inventory at all, ensure pouch is empty and synced
		if (inv != null && !nextHasBag)
		{
			pouchAuthoritativelySynced = true;
			if (!pouchSupplies.isEmpty())
			{
				pouchSupplies = SupplyVector.EMPTY;
				changed = true;
			}
		}
		return changed;
	}

	private boolean containsSunKeris(ItemContainer container)
	{
		if (container == null)
		{
			return false;
		}
		for (Item item : container.getItems())
		{
			if (item != null && SupplyItemMapper.isSunKeris(item.getId()))
			{
				return true;
			}
		}
		return false;
	}

	private boolean containsSupplyBag(ItemContainer container)
	{
		for (Item item : container.getItems())
		{
			if (item != null && SupplyItemMapper.isSupplyBag(item.getId()))
			{
				return true;
			}
		}
		return false;
	}
}
