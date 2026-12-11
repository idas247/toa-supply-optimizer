package com.toasupplyoptimizer.model;

import java.util.Arrays;
import java.util.EnumMap;
import java.util.Map;

/**
 * Immutable dose count vector across all tracked supply types.
 * Backed by a compact int array indexed by {@link SupplyType#ordinal()} for fast solver arithmetic.
 */
public final class SupplyVector
{
	public static final int SIZE = SupplyType.values().length;
	public static final SupplyVector EMPTY = new SupplyVector(new int[SIZE]);

	private final int[] doses;

	private SupplyVector(int[] doses)
	{
		this.doses = doses;
	}

	public static SupplyVector fromArray(int[] raw)
	{
		if (raw == null)
		{
			return EMPTY;
		}
		int[] copy = new int[SIZE];
		int len = Math.min(raw.length, SIZE);
		for (int i = 0; i < len; i++)
		{
			copy[i] = Math.max(0, raw[i]);
		}
		return new SupplyVector(copy);
	}

	public static SupplyVector of(Map<SupplyType, Integer> map)
	{
		int[] arr = new int[SIZE];
		if (map != null)
		{
			for (Map.Entry<SupplyType, Integer> entry : map.entrySet())
			{
				if (entry.getKey() != null && entry.getValue() != null && entry.getValue() > 0)
				{
					arr[entry.getKey().ordinal()] = entry.getValue();
				}
			}
		}
		return new SupplyVector(arr);
	}

	public static Builder builder()
	{
		return new Builder();
	}

	public int get(SupplyType type)
	{
		return doses[type.ordinal()];
	}

	public int[] toArray()
	{
		return Arrays.copyOf(doses, SIZE);
	}

	public SupplyVector add(SupplyVector other)
	{
		if (other == null || other.isEmpty())
		{
			return this;
		}
		if (this.isEmpty())
		{
			return other;
		}
		int[] result = new int[SIZE];
		for (int i = 0; i < SIZE; i++)
		{
			result[i] = this.doses[i] + other.doses[i];
		}
		return new SupplyVector(result);
	}

	public SupplyVector subtractClamped(SupplyVector other)
	{
		if (other == null || other.isEmpty())
		{
			return this;
		}
		int[] result = new int[SIZE];
		for (int i = 0; i < SIZE; i++)
		{
			result[i] = Math.max(0, this.doses[i] - other.doses[i]);
		}
		return new SupplyVector(result);
	}

	public boolean isEmpty()
	{
		for (int d : doses)
		{
			if (d > 0)
			{
				return false;
			}
		}
		return true;
	}

	/**
	 * Total effective doses of healing potions (Nectar + Saradomin Brew).
	 * Returns 0 if Dehydration is active.
	 */
	public int effectiveBrewDoses(RaidInvocations invocations)
	{
		if (invocations != null && invocations.isDehydration())
		{
			return 0;
		}
		return get(SupplyType.NECTAR) + get(SupplyType.BREW);
	}

	/**
	 * Total effective doses of prayer restoration (Tears + Super Restore + Prayer Regen * 1.5).
	 */
	public int effectivePrayerDoses()
	{
		return get(SupplyType.TEARS) + get(SupplyType.RESTORE) + (get(SupplyType.PRAYER_REGEN) * 3) / 2;
	}

	public Map<SupplyType, Integer> toMap()
	{
		Map<SupplyType, Integer> map = new EnumMap<>(SupplyType.class);
		for (SupplyType type : SupplyType.values())
		{
			int val = get(type);
			if (val > 0)
			{
				map.put(type, val);
			}
		}
		return map;
	}

	public String formatShort(boolean includeNonToa)
	{
		StringBuilder sb = new StringBuilder();
		SupplyType[] types = includeNonToa ? SupplyType.values() : SupplyType.TOA_SUPPLIES;
		for (SupplyType type : types)
		{
			int count = get(type);
			if (count > 0)
			{
				if (sb.length() > 0)
				{
					sb.append(", ");
				}
				sb.append(type.formatQuantity(count)).append(" ").append(type.getShortName());
			}
		}
		return sb.length() == 0 ? "None" : sb.toString();
	}

	@Override
	public boolean equals(Object o)
	{
		if (this == o)
		{
			return true;
		}
		if (!(o instanceof SupplyVector))
		{
			return false;
		}
		SupplyVector that = (SupplyVector) o;
		return Arrays.equals(doses, that.doses);
	}

	@Override
	public int hashCode()
	{
		return Arrays.hashCode(doses);
	}

	@Override
	public String toString()
	{
		return formatShort(true);
	}

	public static final class Builder
	{
		private final int[] doses = new int[SIZE];

		public Builder add(SupplyType type, int amount)
		{
			if (type != null && amount > 0)
			{
				doses[type.ordinal()] += amount;
			}
			return this;
		}

		public Builder set(SupplyType type, int amount)
		{
			if (type != null)
			{
				doses[type.ordinal()] = Math.max(0, amount);
			}
			return this;
		}

		public SupplyVector build()
		{
			return new SupplyVector(Arrays.copyOf(doses, SIZE));
		}
	}
}
