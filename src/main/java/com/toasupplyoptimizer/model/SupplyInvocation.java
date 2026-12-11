package com.toasupplyoptimizer.model;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
@Getter
public enum SupplyInvocation
{
	NONE("None (100%)", 1.00, 0),
	NEED_SOME_HELP("Need Some Help? (66%)", 0.66, 15),
	NEED_LESS_HELP("Need Less Help? (33%)", 0.33, 25),
	NO_HELP_NEEDED("No Help Needed (10%)", 0.10, 40);

	private final String displayName;
	private final double supplyMultiplier;
	private final int raidLevelContribution;

	public static SupplyInvocation fromOrdinalSafe(int ordinal)
	{
		SupplyInvocation[] vals = values();
		if (ordinal < 0 || ordinal >= vals.length)
		{
			return NONE;
		}
		return vals[ordinal];
	}

	@Override
	public String toString()
	{
		return displayName;
	}
}
