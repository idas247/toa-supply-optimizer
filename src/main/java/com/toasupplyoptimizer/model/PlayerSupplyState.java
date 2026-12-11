package com.toasupplyoptimizer.model;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import lombok.Builder;
import lombok.Value;

@Value
@Builder(toBuilder = true)
public class PlayerSupplyState
{
	long memberId;
	String displayName;

	/**
	 * OSRS account drop-sharing rules: Main, GIM, or Ironman.
	 */
	@Builder.Default
	AccountSharingType accountSharingType = AccountSharingType.MAIN;

	/**
	 * Optional GIM group name auto-detected from ClanID.GROUP_IRONMAN (empty for Mains/IMs or manual GIMs).
	 * Two GIMs share internally if they have the same non-empty group name or if either is unspecified.
	 */
	@Builder.Default
	String gimGroupName = "";

	boolean hasSunKeris;

	/**
	 * Combined doses currently held in inventory + ToA supply pouch.
	 */
	@Builder.Default
	SupplyVector currentSupplies = SupplyVector.EMPTY;

	/**
	 * Which Helpful Spirit pass these offers belong to: 0 = none, 1 = first spirit, 2 = second spirit.
	 */
	int spiritPass;

	/**
	 * Offered bundle contents for the current spiritPass. Empty when the player has not opened the Spirit yet.
	 */
	@Builder.Default
	Map<BundleType, SupplyVector> offeredBundles = Collections.emptyMap();

	/**
	 * Non-null once the player has already claimed (or locked) a bundle for this spiritPass.
	 */
	BundleType claimedBundle;

	/**
	 * True when {@code claimedBundle}'s items are already present inside {@code currentSupplies}
	 * (live in-game claim into pouch), preventing double-counting during recalibration.
	 */
	boolean claimedAlreadyInSupplies;

	/**
	 * True when this member has sent at least one inventory/account-type sync (or is local/manual/sim).
	 * Prevents bare placeholder entries from being treated as Mains with empty supplies before sync arrives.
	 */
	@Builder.Default
	boolean inventorySynced = true;

	/**
	 * Live raid presence metadata synced over PartyService so bankstanders in the same RuneLite party
	 * (or a second raid team on another world) do not block WAITING ON PARTY.
	 */
	boolean inRaid;
	int worldId;

	long lastUpdatedMs;

	public AccountSharingType getEffectiveAccountType()
	{
		return accountSharingType == null ? AccountSharingType.MAIN : accountSharingType;
	}

	public boolean isMain()
	{
		return getEffectiveAccountType() == AccountSharingType.MAIN;
	}

	public boolean isGim()
	{
		return getEffectiveAccountType() == AccountSharingType.GIM;
	}

	public boolean isIronman()
	{
		return getEffectiveAccountType() == AccountSharingType.IRON;
	}

	/**
	 * Returns true if {@code this} player can drop a ToA supply item and {@code receiver} can legally pick it up in OSRS.
	 * <ul>
	 *   <li>Mains can pick up drops from anyone (Main, GIM, Ironman).</li>
	 *   <li>GIMs can only pick up drops from GIMs in the same verified GIM group (unknown-group live GIMs are isolated).</li>
	 *   <li>Ironmen can never pick up another player's drops.</li>
	 * </ul>
	 */
	public boolean canDropTo(PlayerSupplyState receiver)
	{
		if (receiver == null || receiver.memberId == this.memberId)
		{
			return false;
		}
		switch (receiver.getEffectiveAccountType())
		{
			case MAIN:
				return true;
			case GIM:
				if (!this.isGim())
				{
					return false;
				}
				String a = normalizeGroup(this.gimGroupName);
				String b = normalizeGroup(receiver.gimGroupName);
				if (!a.isEmpty() && !b.isEmpty())
				{
					return a.equals(b);
				}
				// Live GIMs with an unloaded/unknown group name never share with other GIMs;
				// manual/sim GIMs (negative IDs) with both blank share as a default manual GIM squad.
				return a.isEmpty() && b.isEmpty() && this.memberId < 0L && receiver.memberId < 0L;
			case IRON:
			default:
				return false;
		}
	}

	public static String normalizeGroup(String groupName)
	{
		return groupName == null ? "" : groupName.trim().toLowerCase();
	}

	public boolean hasScannedSpirit(int expectedPass)
	{
		return spiritPass == expectedPass
			&& offeredBundles != null
			&& offeredBundles.containsKey(BundleType.LIFE)
			&& offeredBundles.containsKey(BundleType.CHAOS)
			&& offeredBundles.containsKey(BundleType.POWER);
	}

	public SupplyVector getOffer(BundleType type)
	{
		if (offeredBundles == null || type == null)
		{
			return SupplyVector.EMPTY;
		}
		return offeredBundles.getOrDefault(type, SupplyVector.EMPTY);
	}

	/**
	 * Returns the additional supplies gained by picking {@code type}, or {@link SupplyVector#EMPTY}
	 * if this player has already claimed their bundle and its items are already reflected in {@code currentSupplies}.
	 */
	public SupplyVector getPendingOfferGain(BundleType type)
	{
		if (type == null || (claimedBundle != null && claimedAlreadyInSupplies))
		{
			return SupplyVector.EMPTY;
		}
		return getOffer(type);
	}

	public static Map<BundleType, SupplyVector> bundleMap(
		SupplyVector life,
		SupplyVector chaos,
		SupplyVector power
	)
	{
		Map<BundleType, SupplyVector> map = new EnumMap<>(BundleType.class);
		map.put(BundleType.LIFE, life == null ? SupplyVector.EMPTY : life);
		map.put(BundleType.CHAOS, chaos == null ? SupplyVector.EMPTY : chaos);
		map.put(BundleType.POWER, power == null ? SupplyVector.EMPTY : power);
		return Collections.unmodifiableMap(map);
	}
}
