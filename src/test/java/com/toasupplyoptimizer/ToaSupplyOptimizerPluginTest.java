package com.toasupplyoptimizer;

import net.runelite.client.RuneLite;
import net.runelite.client.externalplugins.ExternalPluginManager;

public class ToaSupplyOptimizerPluginTest
{
	public static void main(String[] args) throws Exception
	{
		ExternalPluginManager.loadBuiltin(ToaSupplyOptimizerPlugin.class);
		RuneLite.main(args);
	}
}
