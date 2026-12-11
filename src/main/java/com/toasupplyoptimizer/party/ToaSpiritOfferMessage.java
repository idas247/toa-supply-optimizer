package com.toasupplyoptimizer.party;

import com.toasupplyoptimizer.model.AccountSharingType;
import com.toasupplyoptimizer.model.BundleType;
import com.toasupplyoptimizer.model.PlayerSupplyState;
import com.toasupplyoptimizer.model.SupplyVector;
import java.util.Map;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import net.runelite.client.party.messages.PartyMemberMessage;

/**
 * Syncs a party member's rolled Helpful Spirit offers (Life, Chaos, Power), claimed pick,
 * and OSRS account sharing type so Ironman/GIM teammates are never misclassified as Mains.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@EqualsAndHashCode(callSuper = true)
public class ToaSpiritOfferMessage extends PartyMemberMessage
{
	private String displayName;
	private int spiritPass;
	private int[] lifeDoses;
	private int[] chaosDoses;
	private int[] powerDoses;
	/**
	 * -1 if unclaimed, otherwise {@link BundleType#ordinal()}.
	 */
	private int claimedOrdinal;
	private boolean claimedAlreadyInSupplies;
	private int accountTypeOrdinal;
	private String gimGroupName;
	private int worldId;

	public AccountSharingType toAccountSharingType()
	{
		return AccountSharingType.fromOrdinalSafe(accountTypeOrdinal);
	}

	public Map<BundleType, SupplyVector> toBundleMap()
	{
		return PlayerSupplyState.bundleMap(
			SupplyVector.fromArray(lifeDoses),
			SupplyVector.fromArray(chaosDoses),
			SupplyVector.fromArray(powerDoses)
		);
	}

	public BundleType getClaimedBundle()
	{
		BundleType[] vals = BundleType.values();
		if (claimedOrdinal < 0 || claimedOrdinal >= vals.length)
		{
			return null;
		}
		return vals[claimedOrdinal];
	}
}
