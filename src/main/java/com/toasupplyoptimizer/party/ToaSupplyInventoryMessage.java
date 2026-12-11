package com.toasupplyoptimizer.party;

import com.toasupplyoptimizer.model.AccountSharingType;
import com.toasupplyoptimizer.model.SupplyVector;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import net.runelite.client.party.messages.PartyMemberMessage;

/**
 * Syncs a party member's current supply doses (inventory + ToA supply pouch), Sun Keris presence,
 * and OSRS account sharing mode (Main / GIM + GIM group / Ironman) over RuneLite's core PartyService.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@EqualsAndHashCode(callSuper = true)
public class ToaSupplyInventoryMessage extends PartyMemberMessage
{
	private String displayName;
	private int accountTypeOrdinal;
	private String gimGroupName;
	private boolean hasSunKeris;
	private int[] supplyDoses;
	private boolean inRaid;
	private int worldId;

	public AccountSharingType toAccountSharingType()
	{
		return AccountSharingType.fromOrdinalSafe(accountTypeOrdinal);
	}

	public SupplyVector toSupplyVector()
	{
		return SupplyVector.fromArray(supplyDoses);
	}
}
