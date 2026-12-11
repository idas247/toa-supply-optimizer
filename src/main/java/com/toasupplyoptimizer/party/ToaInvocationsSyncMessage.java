package com.toasupplyoptimizer.party;

import com.toasupplyoptimizer.model.RaidInvocations;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import net.runelite.client.party.messages.PartyMemberMessage;

/**
 * Syncs detected ToA raid invocations and raid level across the RuneLite party.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@EqualsAndHashCode(callSuper = true)
public class ToaInvocationsSyncMessage extends PartyMemberMessage
{
	private int invocationBitmask;
	private int raidLevel;
	private boolean detectedFromBoard;

	public RaidInvocations toRaidInvocations()
	{
		return RaidInvocations.fromBitmask(invocationBitmask, raidLevel, detectedFromBoard);
	}
}
