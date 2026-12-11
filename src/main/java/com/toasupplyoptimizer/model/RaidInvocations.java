package com.toasupplyoptimizer.model;

import lombok.Builder;
import lombok.Value;

@Value
@Builder(toBuilder = true)
public class RaidInvocations
{
	public static final int BIT_NEED_SOME_HELP = 1 << 0;
	public static final int BIT_NEED_LESS_HELP = 1 << 1;
	public static final int BIT_NO_HELP_NEEDED = 1 << 2;
	public static final int BIT_DEHYDRATION = 1 << 3;
	public static final int BIT_ON_A_DIET = 1 << 4;
	public static final int BIT_OVERLY_DRAINING = 1 << 5;
	public static final int BIT_QUIET_PRAYERS = 1 << 6;
	public static final int BIT_DEADLY_PRAYERS = 1 << 7;

	public static final RaidInvocations DEFAULT = RaidInvocations.builder()
		.supplyInvocation(SupplyInvocation.NONE)
		.dehydration(false)
		.onADiet(false)
		.overlyDraining(false)
		.quietPrayers(false)
		.deadlyPrayers(false)
		.raidLevel(300)
		.detectedFromBoard(false)
		.build();

	@Builder.Default
	SupplyInvocation supplyInvocation = SupplyInvocation.NONE;
	boolean dehydration;
	boolean onADiet;
	boolean overlyDraining;
	boolean quietPrayers;
	boolean deadlyPrayers;
	@Builder.Default
	int raidLevel = 300;
	boolean detectedFromBoard;

	public boolean isHealingPotionsDisabled()
	{
		return dehydration;
	}

	public boolean isSilkDisabled()
	{
		return onADiet;
	}

	public int toBitmask()
	{
		int mask = 0;
		switch (supplyInvocation)
		{
			case NEED_SOME_HELP:
				mask |= BIT_NEED_SOME_HELP;
				break;
			case NEED_LESS_HELP:
				mask |= BIT_NEED_LESS_HELP;
				break;
			case NO_HELP_NEEDED:
				mask |= BIT_NO_HELP_NEEDED;
				break;
			default:
				break;
		}
		if (dehydration)
		{
			mask |= BIT_DEHYDRATION;
		}
		if (onADiet)
		{
			mask |= BIT_ON_A_DIET;
		}
		if (overlyDraining)
		{
			mask |= BIT_OVERLY_DRAINING;
		}
		if (quietPrayers)
		{
			mask |= BIT_QUIET_PRAYERS;
		}
		if (deadlyPrayers)
		{
			mask |= BIT_DEADLY_PRAYERS;
		}
		return mask;
	}

	public static RaidInvocations fromBitmask(int mask, int raidLevel, boolean detectedFromBoard)
	{
		SupplyInvocation supplyInv = SupplyInvocation.NONE;
		if ((mask & BIT_NO_HELP_NEEDED) != 0)
		{
			supplyInv = SupplyInvocation.NO_HELP_NEEDED;
		}
		else if ((mask & BIT_NEED_LESS_HELP) != 0)
		{
			supplyInv = SupplyInvocation.NEED_LESS_HELP;
		}
		else if ((mask & BIT_NEED_SOME_HELP) != 0)
		{
			supplyInv = SupplyInvocation.NEED_SOME_HELP;
		}

		return RaidInvocations.builder()
			.supplyInvocation(supplyInv)
			.dehydration((mask & BIT_DEHYDRATION) != 0)
			.onADiet((mask & BIT_ON_A_DIET) != 0)
			.overlyDraining((mask & BIT_OVERLY_DRAINING) != 0)
			.quietPrayers((mask & BIT_QUIET_PRAYERS) != 0)
			.deadlyPrayers((mask & BIT_DEADLY_PRAYERS) != 0)
			.raidLevel(raidLevel)
			.detectedFromBoard(detectedFromBoard)
			.build();
	}
}
