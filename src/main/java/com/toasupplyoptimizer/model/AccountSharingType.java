package com.toasupplyoptimizer.model;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * OSRS account sharing rules for Tombs of Amascut dropped supplies:
 * <ul>
 *   <li>{@link #MAIN}: Can pick up supplies dropped by anyone (Mains, GIMs, Ironmen); can only drop for Mains.</li>
 *   <li>{@link #GIM}: Can pick up supplies only from GIMs in the same GIM group; can drop for same-group GIMs and Mains.</li>
 *   <li>{@link #IRON}: Cannot pick up supplies dropped by anyone; can drop surplus supplies for Mains.</li>
 * </ul>
 */
@Getter
@RequiredArgsConstructor
public enum AccountSharingType
{
	MAIN("Main", "Main"),
	GIM("GIM", "Group Ironman"),
	IRON("IM", "Ironman");

	private final String shortLabel;
	private final String displayName;

	public AccountSharingType next()
	{
		switch (this)
		{
			case MAIN:
				return GIM;
			case GIM:
				return IRON;
			case IRON:
			default:
				return MAIN;
		}
	}

	public static AccountSharingType fromOrdinalSafe(int ordinal)
	{
		AccountSharingType[] values = values();
		if (ordinal >= 0 && ordinal < values.length)
		{
			return values[ordinal];
		}
		return MAIN;
	}

	@Override
	public String toString()
	{
		return displayName;
	}
}
