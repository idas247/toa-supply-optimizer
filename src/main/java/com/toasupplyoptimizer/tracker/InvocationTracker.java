package com.toasupplyoptimizer.tracker;

import com.toasupplyoptimizer.model.BundleType;
import com.toasupplyoptimizer.model.RaidInvocations;
import com.toasupplyoptimizer.model.SupplyInvocation;
import com.toasupplyoptimizer.model.SupplyType;
import com.toasupplyoptimizer.model.SupplyVector;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.Getter;
import net.runelite.api.Client;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.util.Text;

/**
 * Detects active ToA invocations (Supply tier, Dehydration, On a Diet, Overly Draining,
 * Quiet/Deadly Prayers) from the ToA Party Board / Active Invocations widget (774:52),
 * falls back to bundle-based inference if the board wasn't viewed, and supports manual overrides.
 */
public class InvocationTracker
{
	// Widget child indices = Invocation ordinal * 3 (verified against OSRS ToA Party Board widget)
	private static final int IX_NEED_SOME_HELP = 8 * 3;
	private static final int IX_NEED_LESS_HELP = 9 * 3;
	private static final int IX_NO_HELP_NEEDED = 10 * 3;
	private static final int IX_QUIET_PRAYERS = 15 * 3;
	private static final int IX_DEADLY_PRAYERS = 16 * 3;
	private static final int IX_ON_A_DIET = 17 * 3;
	private static final int IX_DEHYDRATION = 18 * 3;
	private static final int IX_OVERLY_DRAINING = 19 * 3;

	private static final Pattern FIRST_INT = Pattern.compile("\\d+");

	private final Client client;

	@Getter
	private volatile RaidInvocations invocations = RaidInvocations.DEFAULT;

	private volatile boolean hasManualOverride = false;
	private volatile boolean inferredFromBundles = false;

	public InvocationTracker(Client client)
	{
		this.client = client;
	}

	public boolean hasKnownInvocations()
	{
		return invocations.isDetectedFromBoard() || hasManualOverride || inferredFromBundles;
	}

	/**
	 * Reads active invocations from the ToA Party Board / Active Invocations widget when visible.
	 *
	 * @return true if invocation state changed
	 */
	public boolean pollInvocationWidget()
	{
		if (hasManualOverride)
		{
			return updateRaidLevelOnly();
		}

		Widget parent = client.getWidget(InterfaceID.ToaPartydetails.INVOCATIONS_CONTENT);
		if (parent == null || parent.isHidden() || parent.getChildren() == null
			|| parent.getChildren().length <= IX_OVERLY_DRAINING)
		{
			return updateRaidLevelOnly();
		}

		SupplyInvocation supplyInv = SupplyInvocation.NONE;
		if (isInvocationActive(parent, IX_NO_HELP_NEEDED))
		{
			supplyInv = SupplyInvocation.NO_HELP_NEEDED;
		}
		else if (isInvocationActive(parent, IX_NEED_LESS_HELP))
		{
			supplyInv = SupplyInvocation.NEED_LESS_HELP;
		}
		else if (isInvocationActive(parent, IX_NEED_SOME_HELP))
		{
			supplyInv = SupplyInvocation.NEED_SOME_HELP;
		}

		int rl = readRaidLevel(invocations.getRaidLevel());
		RaidInvocations parsed = RaidInvocations.builder()
			.supplyInvocation(supplyInv)
			.dehydration(isInvocationActive(parent, IX_DEHYDRATION))
			.onADiet(isInvocationActive(parent, IX_ON_A_DIET))
			.overlyDraining(isInvocationActive(parent, IX_OVERLY_DRAINING))
			.quietPrayers(isInvocationActive(parent, IX_QUIET_PRAYERS))
			.deadlyPrayers(isInvocationActive(parent, IX_DEADLY_PRAYERS))
			.raidLevel(rl)
			.detectedFromBoard(true)
			.build();

		if (!parsed.equals(invocations))
		{
			invocations = parsed;
			return true;
		}
		return false;
	}

	/**
	 * Fallback inference from offered Helpful Spirit bundles if no teammate opened the party board.
	 */
	public boolean inferFromBundlesIfUnknown(Map<BundleType, SupplyVector> offers)
	{
		if (hasManualOverride || invocations.isDetectedFromBoard() || offers == null)
		{
			return false;
		}
		SupplyVector life = offers.get(BundleType.LIFE);
		SupplyVector power = offers.get(BundleType.POWER);
		if (life == null || power == null || life.isEmpty() || power.isEmpty())
		{
			return false;
		}

		RaidInvocations inferred = inferFromBundleVectors(life, power, invocations);
		inferredFromBundles = true;
		if (!inferred.equals(invocations))
		{
			invocations = inferred;
			return true;
		}
		return false;
	}

	static RaidInvocations inferFromBundleVectors(
		SupplyVector life,
		SupplyVector power,
		RaidInvocations base
	)
	{
		boolean inferredOnADiet = life.get(SupplyType.SILK) == 0;
		int ambDoses = life.get(SupplyType.AMBROSIA);
		int nectarDoses = life.get(SupplyType.NECTAR);
		int powerSaltDoses = power.get(SupplyType.SALT);

		SupplyInvocation inferredSupply;
		if (ambDoses == 1)
		{
			inferredSupply = SupplyInvocation.NO_HELP_NEEDED;
		}
		else if (powerSaltDoses <= 2 && nectarDoses <= 8)
		{
			inferredSupply = SupplyInvocation.NEED_LESS_HELP;
		}
		else if (nectarDoses <= 16)
		{
			inferredSupply = SupplyInvocation.NEED_SOME_HELP;
		}
		else
		{
			inferredSupply = SupplyInvocation.NONE;
		}

		return base.toBuilder()
			.supplyInvocation(inferredSupply)
			.onADiet(inferredOnADiet)
			.build();
	}

	public boolean applyPartySync(RaidInvocations synced)
	{
		if (synced == null || hasManualOverride)
		{
			return false;
		}
		// Prefer board-detected state over unverified default/inferred state
		if (invocations.isDetectedFromBoard() && !synced.isDetectedFromBoard())
		{
			return false;
		}
		if (!synced.equals(invocations))
		{
			invocations = synced;
			return true;
		}
		return false;
	}

	public void applyManualOverride(RaidInvocations manual)
	{
		this.invocations = manual;
		this.hasManualOverride = true;
	}

	public void clearManualOverride()
	{
		this.hasManualOverride = false;
	}

	public void resetForNewRaid()
	{
		this.hasManualOverride = false;
		this.inferredFromBundles = false;
		this.invocations = RaidInvocations.DEFAULT;
	}

	private boolean updateRaidLevelOnly()
	{
		int rl = readRaidLevel(-1);
		if (rl > 0 && rl != invocations.getRaidLevel())
		{
			invocations = invocations.toBuilder().raidLevel(rl).build();
			return true;
		}
		return false;
	}

	private int readRaidLevel(int fallback)
	{
		// 1. In the ToA Lobby Party Board, VarbitID.TOA_CLIENT_RAID_LEVEL is 0, so read directly from the board widgets
		int fromWidget = parseWidgetRaidLevel(InterfaceID.ToaPartydetails.RAID_LEVEL_INVOCATIONS);
		if (fromWidget >= 0)
		{
			return fromWidget;
		}
		fromWidget = parseWidgetRaidLevel(InterfaceID.ToaPartydetails.RAID_LEVEL);
		if (fromWidget >= 0)
		{
			return fromWidget;
		}
		// 2. Inside the raid, VarbitID.TOA_CLIENT_RAID_LEVEL is authoritative
		int rl = client.getVarbitValue(VarbitID.TOA_CLIENT_RAID_LEVEL);
		return rl > 0 ? rl : fallback;
	}

	private int parseWidgetRaidLevel(int widgetId)
	{
		Widget w = client.getWidget(widgetId);
		if (w == null || w.isHidden())
		{
			return -1;
		}
		return parseRaidLevelText(w.getText());
	}

	static int parseRaidLevelText(String rawText)
	{
		if (rawText == null || rawText.isEmpty())
		{
			return -1;
		}
		String clean = Text.removeTags(rawText).trim();
		Matcher m = FIRST_INT.matcher(clean);
		if (!m.find())
		{
			return -1;
		}
		try
		{
			int val = Integer.parseInt(m.group());
			return (val >= 0 && val <= 600) ? val : -1;
		}
		catch (NumberFormatException e)
		{
			return -1;
		}
	}

	private boolean isInvocationActive(Widget parent, int childIndex)
	{
		Widget child = parent.getChild(childIndex);
		if (child == null)
		{
			return false;
		}
		Object[] ops = child.getOnOpListener();
		return ops != null && ops.length >= 4 && ops[3] instanceof Integer && ((Integer) ops[3]) == 1;
	}
}
