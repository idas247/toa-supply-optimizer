package com.toasupplyoptimizer.tracker;

import net.runelite.api.events.VarbitChanged;
import net.runelite.api.gameval.VarbitID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HelpfulSpiritTrackerTest
{
	@Test
	void staysOnSpiritPass1AfterClaimingUntilVarbitResetsForSpirit2()
	{
		HelpfulSpiritTracker tracker = new HelpfulSpiritTracker(null);
		assertEquals(1, tracker.getSpiritPass());

		// Local player claims Spirit #1 bundle -> TOA_MIDRAIDLOOT_CLAIMED goes 0 -> 1
		VarbitChanged claimed = new VarbitChanged();
		claimed.setVarbitId(VarbitID.TOA_MIDRAIDLOOT_CLAIMED);
		claimed.setValue(1);
		assertTrue(tracker.onVarbitChanged(claimed));
		assertEquals(1, tracker.getClaimedCountThisRaid());
		assertEquals(1, tracker.getSpiritPass(),
			"Must remain on Spirit #1 right after claiming so teammates' Spirit #1 offers & drop plan stay active");

		// Spirit #2 spawns after Paths 3-4 -> TOA_MIDRAIDLOOT_CLAIMED resets 1 -> 0
		VarbitChanged resetForS2 = new VarbitChanged();
		resetForS2.setVarbitId(VarbitID.TOA_MIDRAIDLOOT_CLAIMED);
		resetForS2.setValue(0);
		assertTrue(tracker.onVarbitChanged(resetForS2));
		assertEquals(2, tracker.getSpiritPass(),
			"Should advance to Spirit #2 once TOA_MIDRAIDLOOT_CLAIMED resets to 0");
	}
}
