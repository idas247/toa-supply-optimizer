package com.toasupplyoptimizer.model;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
@Getter
public enum SupplyType
{
	SALT("Smelling salts", "Salt", 2, true),
	AMBROSIA("Ambrosia", "Amb", 2, true),
	ADRENALINE("Liquid adrenaline", "Adren", 2, true),
	NECTAR("Nectar", "Nect", 4, true),
	TEARS("Tears of Elidinis", "Tears", 4, true),
	SCARAB("Blessed crystal scarab", "Scarab", 2, true),
	SILK("Silk dressing", "Silk", 2, true),
	BREW("Saradomin brew", "Brew", 4, false),
	RESTORE("Super restore / Prayer", "Rest", 4, false),
	PRAYER_REGEN("Prayer regen", "PReg", 4, false);

	private final String displayName;
	private final String shortName;
	private final int dosesPerFullItem;
	private final boolean toaSupply;

	public static final SupplyType[] TOA_SUPPLIES = {
		SALT, AMBROSIA, ADRENALINE, NECTAR, TEARS, SCARAB, SILK
	};

	/**
	 * Formats an internal dose count as a human-friendly whole number or reduced fraction
	 * of full potions (e.g. "2", "1/2", "1 1/2", "3/4").
	 */
	public String formatQuantity(int doses)
	{
		if (doses <= 0)
		{
			return "0";
		}
		int whole = doses / dosesPerFullItem;
		int rem = doses % dosesPerFullItem;
		if (rem == 0)
		{
			return String.valueOf(whole);
		}
		int gcd = gcd(rem, dosesPerFullItem);
		String frac = (rem / gcd) + "/" + (dosesPerFullItem / gcd);
		return whole == 0 ? frac : (whole + " " + frac);
	}

	private static int gcd(int a, int b)
	{
		while (b != 0)
		{
			int t = a % b;
			a = b;
			b = t;
		}
		return a;
	}
}
