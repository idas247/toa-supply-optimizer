package com.toasupplyoptimizer.party;

import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import net.runelite.client.party.messages.PartyMemberMessage;

/**
 * Lightweight ping broadcast on plugin startup/re-enable so active teammates immediately
 * re-broadcast their current supplies, account type, Helpful Spirit offers, and invocations.
 */
@Data
@NoArgsConstructor
@EqualsAndHashCode(callSuper = true)
public class ToaSyncRequestMessage extends PartyMemberMessage
{
}
