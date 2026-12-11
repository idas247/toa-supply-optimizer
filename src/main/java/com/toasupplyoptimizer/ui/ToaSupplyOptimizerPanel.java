package com.toasupplyoptimizer.ui;

import com.toasupplyoptimizer.dev.DevPartySimulator;
import com.toasupplyoptimizer.model.AccountSharingType;
import com.toasupplyoptimizer.model.BundleType;
import com.toasupplyoptimizer.model.OptimizerPreferences;
import com.toasupplyoptimizer.model.PlayerSupplyState;
import com.toasupplyoptimizer.model.RaidInvocations;
import com.toasupplyoptimizer.model.SupplyInvocation;
import com.toasupplyoptimizer.solver.DropPlanGenerator;
import com.toasupplyoptimizer.solver.OptimizationResult;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.GridLayout;
import java.awt.Insets;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.LongConsumer;
import java.util.function.LongPredicate;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollBar;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingUtilities;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.PluginPanel;

/**
 * Main RuneLite side panel for ToA Supply Optimizer:
 * displays active invocations, group pick recommendations (Life = Green, Chaos = Orange, Power = Cyan),
 * Spirit #1 target-hit chance, minimal drop/sharing plan, party supplies, clean strategy presets,
 * and an interactive Dev / Offline Party Simulator when running with {@code --developer-mode}.
 */
public class ToaSupplyOptimizerPanel extends PluginPanel
{
	private static final Color AMBER = new Color(0xF1, 0xC4, 0x0F);

	private final Consumer<RaidInvocations> onInvocationsOverride;
	private final IntConsumer onSpiritPassOverride;
	private final LongConsumer onToggleShareable;
	private final BiConsumer<Long, DevPartySimulator.SimMemberAction> onSimMemberAction;
	private final Consumer<PlayerSupplyState> onUpsertTeammate;
	private final LongConsumer onRemoveTeammate;
	private final LongPredicate isEditableMember;

	private boolean updatingInvocationsUi = false;
	private int lastSpiritPass = 1;
	private boolean lastSimActive = false;

	// Context controls
	private final JButton spirit1Btn;
	private final JButton spirit2Btn;
	private final JSpinner raidLevelSpinner;
	private final JLabel partyStatusLabel;
	private final JComboBox<SupplyInvocation> supplyInvocationCombo;
	private final JCheckBox dehydrationCheck;
	private final JCheckBox onADietCheck;
	private final JCheckBox overlyDrainingCheck;

	// Dynamic sections
	private final JPanel recommendationCard;
	private final JPanel partyListCard;
	private final PreferenceControlsPanel preferenceControlsPanel;

	// Pre-Raid Supply Planner / Simulator controls (placed at bottom, collapsed by default)
	private final boolean developerMode;
	private JPanel plannerCard;
	private JPanel plannerBody;
	private JButton plannerToggleBtn;
	private boolean plannerExpanded = false;
	private JLabel simBannerLabel;
	private JButton simCurrentPartyBtn;
	private JButton addMemberBtn;
	private JButton rerollBtn;
	private JButton advanceSpirit2Btn;
	private JButton exitSimBtn;
	private JPanel simInspectorContainer;

	private RaidInvocations lastInvocations = RaidInvocations.DEFAULT;

	public ToaSupplyOptimizerPanel(
		OptimizerPreferences initialPrefs,
		boolean developerMode,
		Consumer<OptimizerPreferences> onPreferencesChanged,
		Consumer<RaidInvocations> onInvocationsOverride,
		IntConsumer onSpiritPassOverride,
		LongConsumer onToggleShareable,
		Consumer<PlayerSupplyState> onUpsertTeammate,
		LongConsumer onRemoveTeammate,
		LongPredicate isEditableMember,
		Runnable onSimulateCurrentParty,
		Consumer<DevPartySimulator.ScenarioPreset> onLoadSimScenario,
		IntConsumer onBuildRandomSimGroup,
		Runnable onRerollSimBundles,
		Runnable onAdvanceToSpirit2,
		Runnable onExitSimMode,
		BiConsumer<Long, DevPartySimulator.SimMemberAction> onSimMemberAction
	)
	{
		super(true);
		this.developerMode = developerMode;
		this.onInvocationsOverride = onInvocationsOverride;
		this.onSpiritPassOverride = onSpiritPassOverride;
		this.onToggleShareable = onToggleShareable;
		this.onUpsertTeammate = onUpsertTeammate;
		this.onRemoveTeammate = onRemoveTeammate;
		this.isEditableMember = isEditableMember;
		this.onSimMemberAction = onSimMemberAction;

		setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
		setBackground(ColorScheme.DARK_GRAY_COLOR);
		setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));

		// Header
		JLabel header = new JLabel("ToA Supply Optimizer");
		header.setFont(FontManager.getRunescapeBoldFont());
		header.setForeground(Color.WHITE);
		header.setAlignmentX(LEFT_ALIGNMENT);
		add(header);

		partyStatusLabel = new JLabel("Solo / Waiting for RuneLite Party");
		partyStatusLabel.setFont(FontManager.getRunescapeSmallFont());
		partyStatusLabel.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		partyStatusLabel.setAlignmentX(LEFT_ALIGNMENT);
		add(partyStatusLabel);
		add(Box.createRigidArea(new Dimension(0, 8)));

		// Context / Invocations Card
		JPanel contextCard = createCard("Raid & Invocations");

		JPanel passRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 2));
		passRow.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		passRow.setAlignmentX(LEFT_ALIGNMENT);

		spirit1Btn = new JButton("Spirit #1");
		spirit2Btn = new JButton("Spirit #2");
		stylePassButton(spirit1Btn, true);
		stylePassButton(spirit2Btn, false);
		spirit1Btn.addActionListener(e -> onSpiritPassOverride.accept(1));
		spirit2Btn.addActionListener(e -> onSpiritPassOverride.accept(2));

		passRow.add(spirit1Btn);
		passRow.add(spirit2Btn);
		contextCard.add(passRow);

		JPanel rlRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 2));
		rlRow.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		rlRow.setAlignmentX(LEFT_ALIGNMENT);

		JLabel rlLbl = new JLabel("Raid Level:");
		rlLbl.setFont(FontManager.getRunescapeBoldFont());
		rlLbl.setForeground(AMBER);

		raidLevelSpinner = new JSpinner(new SpinnerNumberModel(300, 0, 600, 5));
		raidLevelSpinner.setFont(FontManager.getRunescapeSmallFont());
		raidLevelSpinner.setPreferredSize(new Dimension(60, 22));
		raidLevelSpinner.addChangeListener(e -> emitInvocationOverride());

		rlRow.add(rlLbl);
		rlRow.add(raidLevelSpinner);
		contextCard.add(rlRow);

		supplyInvocationCombo = new JComboBox<>(SupplyInvocation.values());
		supplyInvocationCombo.setFont(FontManager.getRunescapeSmallFont());
		supplyInvocationCombo.setAlignmentX(LEFT_ALIGNMENT);
		supplyInvocationCombo.setMaximumSize(new Dimension(Integer.MAX_VALUE, 24));
		supplyInvocationCombo.addActionListener(e -> emitInvocationOverride());
		contextCard.add(Box.createRigidArea(new Dimension(0, 4)));
		contextCard.add(supplyInvocationCombo);

		JPanel flagsPanel = new JPanel(new GridBagLayout());
		flagsPanel.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		flagsPanel.setAlignmentX(LEFT_ALIGNMENT);
		GridBagConstraints gbc = new GridBagConstraints();
		gbc.anchor = GridBagConstraints.WEST;
		gbc.insets = new Insets(2, 0, 0, 4);

		dehydrationCheck = createFlagCheckbox("Dehydration");
		onADietCheck = createFlagCheckbox("On a Diet");
		overlyDrainingCheck = createFlagCheckbox("Overly Draining");

		gbc.gridx = 0;
		gbc.gridy = 0;
		flagsPanel.add(dehydrationCheck, gbc);
		gbc.gridx = 1;
		flagsPanel.add(onADietCheck, gbc);
		gbc.gridx = 0;
		gbc.gridy = 1;
		gbc.gridwidth = 2;
		flagsPanel.add(overlyDrainingCheck, gbc);
		contextCard.add(flagsPanel);

		add(contextCard);
		add(Box.createRigidArea(new Dimension(0, 8)));

		// Group Recommendation Card
		recommendationCard = createCard("Group Recommendation");
		add(recommendationCard);
		add(Box.createRigidArea(new Dimension(0, 8)));

		// Party Supplies & Readiness Card
		partyListCard = createCard("Party Supplies & Scans");
		add(partyListCard);
		add(Box.createRigidArea(new Dimension(0, 8)));

		// Clean Strategy Preferences Card (no raw weighting sliders)
		preferenceControlsPanel = new PreferenceControlsPanel(initialPrefs, onPreferencesChanged);
		preferenceControlsPanel.setAlignmentX(LEFT_ALIGNMENT);
		add(preferenceControlsPanel);
		add(Box.createRigidArea(new Dimension(0, 8)));

		// Pre-Raid Supply Planner / Simulator Card at the bottom (collapsed by default so it stays non-intrusive)
		plannerCard = createPreRaidPlannerCard(
			developerMode,
			onSimulateCurrentParty,
			onLoadSimScenario,
			onBuildRandomSimGroup,
			onRerollSimBundles,
			onAdvanceToSpirit2,
			onExitSimMode
		);
		add(plannerCard);
	}

	private JPanel createPreRaidPlannerCard(
		boolean devMode,
		Runnable onSimulateCurrentParty,
		Consumer<DevPartySimulator.ScenarioPreset> onLoadSimScenario,
		IntConsumer onBuildRandomSimGroup,
		Runnable onRerollSimBundles,
		Runnable onAdvanceToSpirit2,
		Runnable onExitSimMode
	)
	{
		JPanel card = new JPanel();
		card.setLayout(new BoxLayout(card, BoxLayout.Y_AXIS));
		card.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		card.setAlignmentX(LEFT_ALIGNMENT);
		card.setBorder(BorderFactory.createCompoundBorder(
			BorderFactory.createLineBorder(ColorScheme.MEDIUM_GRAY_COLOR),
			BorderFactory.createEmptyBorder(8, 8, 8, 8)
		));

		plannerToggleBtn = new JButton("Supply Planner [+]");
		plannerToggleBtn.setFont(FontManager.getRunescapeBoldFont());
		plannerToggleBtn.setForeground(Color.WHITE);
		plannerToggleBtn.setBackground(ColorScheme.DARK_GRAY_COLOR);
		plannerToggleBtn.setFocusPainted(false);
		plannerToggleBtn.setAlignmentX(LEFT_ALIGNMENT);
		plannerToggleBtn.setMaximumSize(new Dimension(Integer.MAX_VALUE, 26));
		card.add(plannerToggleBtn);

		plannerBody = new JPanel();
		plannerBody.setLayout(new BoxLayout(plannerBody, BoxLayout.Y_AXIS));
		plannerBody.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		plannerBody.setAlignmentX(LEFT_ALIGNMENT);
		plannerBody.setVisible(false);

		plannerBody.add(Box.createRigidArea(new Dimension(0, 6)));
		simBannerLabel = wrappedSmallLabel("Open ToA Party Board to auto-load invos, then simulate your party.");
		simBannerLabel.setForeground(AMBER);
		plannerBody.add(simBannerLabel);
		plannerBody.add(Box.createRigidArea(new Dimension(0, 6)));

		// Primary action: Simulate using current party + board invocations
		JPanel primaryRow = new JPanel(new GridLayout(1, 2, 4, 0));
		primaryRow.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		primaryRow.setAlignmentX(LEFT_ALIGNMENT);
		primaryRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, 24));

		simCurrentPartyBtn = smallButton("Sim My Party");
		simCurrentPartyBtn.setToolTipText("Start a pre-raid dry run using your current party and active invocations");
		simCurrentPartyBtn.addActionListener(e ->
		{
			if (onSimulateCurrentParty != null)
			{
				onSimulateCurrentParty.run();
			}
		});

		addMemberBtn = smallButton("+ Add Member");
		addMemberBtn.setToolTipText("Add another party member to your pre-raid dry run");
		addMemberBtn.addActionListener(e ->
		{
			int targetPass = lastSpiritPass;
			if (!lastSimActive)
			{
				if (onSimulateCurrentParty == null || !simCurrentPartyBtn.isEnabled())
				{
					return;
				}
				onSimulateCurrentParty.run();
				// Auto-starting a pre-raid dry run always starts on Spirit #1
				targetPass = 1;
			}
			openTeammateEditorForPass(null, false, targetPass);
		});

		primaryRow.add(simCurrentPartyBtn);
		primaryRow.add(addMemberBtn);
		plannerBody.add(primaryRow);
		plannerBody.add(Box.createRigidArea(new Dimension(0, 4)));

		// Action row: Re-Roll | -> Spirit #2 | Exit Sim
		JPanel actionRow = new JPanel(new GridLayout(1, 3, 4, 0));
		actionRow.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		actionRow.setAlignmentX(LEFT_ALIGNMENT);
		actionRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, 24));

		rerollBtn = smallButton("Re-Roll");
		rerollBtn.setToolTipText("Roll fresh Life / Chaos / Power bundles under current invocations");
		rerollBtn.addActionListener(e ->
		{
			if (onRerollSimBundles != null)
			{
				onRerollSimBundles.run();
			}
		});

		advanceSpirit2Btn = smallButton("Spirit #2");
		advanceSpirit2Btn.setToolTipText("Apply Spirit #1 picks + drops, burn Paths 3-4, and roll Spirit #2");
		advanceSpirit2Btn.setEnabled(false);
		advanceSpirit2Btn.addActionListener(e ->
		{
			if (onAdvanceToSpirit2 != null)
			{
				onAdvanceToSpirit2.run();
			}
		});

		exitSimBtn = smallButton("Exit Sim");
		exitSimBtn.setEnabled(false);
		exitSimBtn.addActionListener(e ->
		{
			if (onExitSimMode != null)
			{
				onExitSimMode.run();
			}
		});

		actionRow.add(rerollBtn);
		actionRow.add(advanceSpirit2Btn);
		actionRow.add(exitSimBtn);
		plannerBody.add(actionRow);

		// Dev-mode extra presets & quick size generator (hidden in production builds)
		if (devMode)
		{
			plannerBody.add(Box.createRigidArea(new Dimension(0, 6)));
			JLabel devLbl = smallLabel("Dev Presets:");
			devLbl.setForeground(AMBER);
			plannerBody.add(devLbl);
			plannerBody.add(Box.createRigidArea(new Dimension(0, 2)));

			JPanel presetRow = new JPanel(new BorderLayout(4, 0));
			presetRow.setBackground(ColorScheme.DARKER_GRAY_COLOR);
			presetRow.setAlignmentX(LEFT_ALIGNMENT);
			presetRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, 24));

			JComboBox<DevPartySimulator.ScenarioPreset> presetCombo = new JComboBox<>(DevPartySimulator.ScenarioPreset.values());
			presetCombo.setFont(FontManager.getRunescapeSmallFont());

			JButton loadBtn = smallButton("Load");
			loadBtn.addActionListener(e ->
			{
				DevPartySimulator.ScenarioPreset selected = (DevPartySimulator.ScenarioPreset) presetCombo.getSelectedItem();
				if (selected != null && onLoadSimScenario != null)
				{
					onLoadSimScenario.accept(selected);
				}
			});
			presetRow.add(presetCombo, BorderLayout.CENTER);
			presetRow.add(loadBtn, BorderLayout.EAST);
			plannerBody.add(presetRow);
			plannerBody.add(Box.createRigidArea(new Dimension(0, 4)));

			JPanel sizeRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
			sizeRow.setBackground(ColorScheme.DARKER_GRAY_COLOR);
			sizeRow.setAlignmentX(LEFT_ALIGNMENT);
			sizeRow.add(smallLabel("Quick size:"));
			JSpinner sizeSpinner = new JSpinner(new SpinnerNumberModel(3, 1, 8, 1));
			sizeSpinner.setFont(FontManager.getRunescapeSmallFont());
			sizeSpinner.setPreferredSize(new Dimension(42, 22));
			sizeRow.add(sizeSpinner);
			JButton newGroupBtn = smallButton("New Group");
			newGroupBtn.addActionListener(e ->
			{
				if (onBuildRandomSimGroup != null)
				{
					onBuildRandomSimGroup.accept((Integer) sizeSpinner.getValue());
				}
			});
			sizeRow.add(newGroupBtn);
			plannerBody.add(sizeRow);
		}

		// Interactive per-player bundle rolls & lock-in overrides
		simInspectorContainer = new JPanel();
		simInspectorContainer.setLayout(new BoxLayout(simInspectorContainer, BoxLayout.Y_AXIS));
		simInspectorContainer.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		simInspectorContainer.setAlignmentX(LEFT_ALIGNMENT);
		plannerBody.add(simInspectorContainer);

		card.add(plannerBody);

		plannerToggleBtn.addActionListener(e ->
		{
			plannerExpanded = !plannerExpanded;
			plannerBody.setVisible(plannerExpanded);
			plannerToggleBtn.setText(plannerExpanded ? "Supply Planner [-]" : "Supply Planner [+]");
			revalidate();
			repaint();
		});

		return card;
	}

	public void syncPreferences(OptimizerPreferences prefs)
	{
		preferenceControlsPanel.applyPreferencesToControls(prefs);
	}

	public void updateState(
		boolean inParty,
		boolean inRaid,
		boolean simulationActive,
		int spiritPass,
		RaidInvocations invocations,
		List<PlayerSupplyState> members,
		OptimizationResult result
	)
	{
		JScrollPane enclosingScroll = (JScrollPane) SwingUtilities.getAncestorOfClass(JScrollPane.class, this);
		final int savedScrollY = (enclosingScroll != null && enclosingScroll.getVerticalScrollBar() != null)
			? enclosingScroll.getVerticalScrollBar().getValue()
			: -1;
		final int oldPlannerY = plannerCard != null ? plannerCard.getY() : 0;
		final boolean viewingPlanner = enclosingScroll != null
			&& plannerExpanded
			&& savedScrollY > 0
			&& (savedScrollY + enclosingScroll.getViewport().getExtentSize().height) >= oldPlannerY;

		lastInvocations = invocations;
		lastSpiritPass = spiritPass;
		lastSimActive = simulationActive;

		if (simulationActive)
		{
			partyStatusLabel.setText(String.format("PRE-RAID PLANNER | %d players (local dry run)", members.size()));
			partyStatusLabel.setForeground(AMBER);
		}
		else
		{
			partyStatusLabel.setText(inParty
				? String.format("RuneLite Party Active | %d member%s", members.size(), members.size() == 1 ? "" : "s")
				: "Solo mode (join RuneLite Party for group sync)");
			partyStatusLabel.setForeground(inParty ? BundleType.LIFE.getColor() : ColorScheme.LIGHT_GRAY_COLOR);
		}

		// Hide the pre-raid planner inside an active raid (keeps live raid UI clean & focused)
		if (plannerCard != null)
		{
			plannerCard.setVisible(!inRaid || developerMode);
		}
		if (exitSimBtn != null)
		{
			exitSimBtn.setEnabled(simulationActive);
		}
		if (advanceSpirit2Btn != null)
		{
			advanceSpirit2Btn.setEnabled(simulationActive && spiritPass == 1);
		}
		boolean ready = developerMode || invocations.isDetectedFromBoard() || simulationActive;
		if (simCurrentPartyBtn != null)
		{
			simCurrentPartyBtn.setEnabled(!inRaid && ready);
		}
		if (addMemberBtn != null)
		{
			addMemberBtn.setEnabled(!inRaid && ready && members.size() < 8);
		}
		if (rerollBtn != null)
		{
			rerollBtn.setEnabled(simulationActive || (!inRaid && ready));
		}
		if (simBannerLabel != null)
		{
			if (simulationActive)
			{
				simBannerLabel.setText("<html><body style='width: 170px'>Dry run active (local only). Click L/C/P/Wait or + Add Member to test scenarios.</body></html>");
				simBannerLabel.setForeground(AMBER);
			}
			else if (invocations.isDetectedFromBoard())
			{
				simBannerLabel.setText("<html><body style='width: 170px'>Board invos loaded (RL " + invocations.getRaidLevel()
					+ ", " + escapeHtml(invocations.getSupplyInvocation().getDisplayName()) + "). Ready to simulate!</body></html>");
				simBannerLabel.setForeground(BundleType.LIFE.getColor());
			}
			else
			{
				simBannerLabel.setText("<html><body style='width: 170px'>Open the ToA Party Board in the lobby to load your raid invos, then click Sim My Party.</body></html>");
				simBannerLabel.setForeground(AMBER);
			}
		}
		if (simInspectorContainer != null)
		{
			renderSimInspector(simulationActive, spiritPass, members, result);
		}

		stylePassButton(spirit1Btn, spiritPass == 1);
		stylePassButton(spirit2Btn, spiritPass == 2);

		updatingInvocationsUi = true;
		try
		{
			int clampedRl = Math.max(0, Math.min(600, invocations.getRaidLevel()));
			raidLevelSpinner.setValue(clampedRl);
			supplyInvocationCombo.setSelectedItem(invocations.getSupplyInvocation());
			dehydrationCheck.setSelected(invocations.isDehydration());
			onADietCheck.setSelected(invocations.isOnADiet());
			overlyDrainingCheck.setSelected(invocations.isOverlyDraining());
		}
		finally
		{
			updatingInvocationsUi = false;
		}

		renderRecommendationCard(spiritPass, invocations, members, result);
		renderPartyListCard(spiritPass, members);

		revalidate();
		repaint();

		if (savedScrollY >= 0 && enclosingScroll != null)
		{
			SwingUtilities.invokeLater(() ->
			{
				JScrollBar bar = enclosingScroll.getVerticalScrollBar();
				if (bar != null)
				{
					int targetY = savedScrollY;
					if (viewingPlanner && plannerCard != null)
					{
						int deltaY = plannerCard.getY() - oldPlannerY;
						targetY = Math.max(0, savedScrollY + deltaY);
					}
					int maxPos = Math.max(0, bar.getMaximum() - bar.getVisibleAmount());
					bar.setValue(Math.min(targetY, maxPos));
				}
			});
		}
	}

	private void renderSimInspector(
		boolean simulationActive,
		int spiritPass,
		List<PlayerSupplyState> members,
		OptimizationResult result
	)
	{
		simInspectorContainer.removeAll();
		if (!simulationActive || members == null || members.isEmpty())
		{
			return;
		}

		simInspectorContainer.add(Box.createRigidArea(new Dimension(0, 6)));
		JLabel hdr = new JLabel("Simulated Rolls & What-If Locks:");
		hdr.setFont(FontManager.getRunescapeBoldFont());
		hdr.setForeground(Color.WHITE);
		hdr.setAlignmentX(LEFT_ALIGNMENT);
		simInspectorContainer.add(hdr);

		Map<Long, BundleType> recPicks = (result != null && !result.isEmpty())
			? result.getBestPlan().getPicksByMemberId()
			: null;

		for (PlayerSupplyState p : members)
		{
			simInspectorContainer.add(Box.createRigidArea(new Dimension(0, 4)));
			JPanel box = new JPanel();
			box.setLayout(new BoxLayout(box, BoxLayout.Y_AXIS));
			box.setBackground(ColorScheme.DARK_GRAY_COLOR);
			box.setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 6));
			box.setAlignmentX(LEFT_ALIGNMENT);

			BundleType rec = recPicks == null ? null : recPicks.get(p.getMemberId());
			BundleType passClaim = p.getSpiritPass() == spiritPass ? p.getClaimedBundle() : null;
			boolean isWaiting = !p.hasScannedSpirit(spiritPass) && passClaim == null;

			// Line 1: Player name on its own line so long 12-char RSNs never collide with status
			JLabel nameLbl = new JLabel(p.getDisplayName());
			nameLbl.setFont(FontManager.getRunescapeBoldFont());
			nameLbl.setForeground(Color.WHITE);
			nameLbl.setAlignmentX(LEFT_ALIGNMENT);
			box.add(nameLbl);

			// Line 2: Current pick / lock / waiting badge
			JLabel statusBadge = new JLabel();
			statusBadge.setFont(FontManager.getRunescapeSmallFont());
			statusBadge.setAlignmentX(LEFT_ALIGNMENT);
			if (isWaiting)
			{
				statusBadge.setText("Status: WAITING");
				statusBadge.setForeground(AMBER);
			}
			else if (passClaim != null)
			{
				statusBadge.setText("LOCKED: " + passClaim.getDisplayName().toUpperCase());
				statusBadge.setForeground(passClaim.getColor());
			}
			else if (rec != null)
			{
				statusBadge.setText("PICK: " + rec.getDisplayName().toUpperCase());
				statusBadge.setForeground(rec.getColor());
			}
			box.add(statusBadge);

			// Show exact 3 rolled bundles wrapped cleanly
			if (!isWaiting)
			{
				for (BundleType b : BundleType.values())
				{
					boolean chosen = (p.getClaimedBundle() == b) || (p.getClaimedBundle() == null && rec == b);
					String prefix = chosen ? "> " : "  ";
					JLabel rollLbl = wrappedSmallLabel(prefix + b.getDisplayName() + ": " + p.getOffer(b).formatShort(false));
					rollLbl.setForeground(chosen ? b.getColor() : ColorScheme.LIGHT_GRAY_COLOR);
					box.add(rollLbl);
				}
			}

			// 1-click override buttons: Auto | L | C | P | Wait | Edit
			JPanel overrideRow = new JPanel(new GridLayout(1, 6, 2, 0));
			overrideRow.setBackground(ColorScheme.DARK_GRAY_COLOR);
			overrideRow.setAlignmentX(LEFT_ALIGNMENT);
			overrideRow.setBorder(BorderFactory.createEmptyBorder(3, 0, 0, 0));
			overrideRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, 20));

			overrideRow.add(simActionBtn("Auto", p.getMemberId(), DevPartySimulator.SimMemberAction.AUTO,
				!isWaiting && p.getClaimedBundle() == null, Color.WHITE));
			overrideRow.add(simActionBtn("L", p.getMemberId(), DevPartySimulator.SimMemberAction.LOCK_LIFE,
				p.getClaimedBundle() == BundleType.LIFE, BundleType.LIFE.getColor()));
			overrideRow.add(simActionBtn("C", p.getMemberId(), DevPartySimulator.SimMemberAction.LOCK_CHAOS,
				p.getClaimedBundle() == BundleType.CHAOS, BundleType.CHAOS.getColor()));
			overrideRow.add(simActionBtn("P", p.getMemberId(), DevPartySimulator.SimMemberAction.LOCK_POWER,
				p.getClaimedBundle() == BundleType.POWER, BundleType.POWER.getColor()));
			overrideRow.add(simActionBtn("Wait", p.getMemberId(), DevPartySimulator.SimMemberAction.WAITING,
				isWaiting, AMBER));

			JButton editBtn = new JButton("Edit");
			editBtn.setFont(FontManager.getRunescapeSmallFont());
			editBtn.setMargin(new Insets(1, 2, 1, 2));
			editBtn.setFocusPainted(false);
			editBtn.setBackground(ColorScheme.DARKER_GRAY_COLOR);
			editBtn.setForeground(Color.WHITE);
			editBtn.setToolTipText("Edit this player's held supplies and rolled Life/Chaos/Power bundles");
			editBtn.addActionListener(e -> openTeammateEditor(p, members.size() > 1));
			overrideRow.add(editBtn);

			box.add(overrideRow);
			simInspectorContainer.add(box);
		}
	}

	private JButton simActionBtn(
		String text,
		long memberId,
		DevPartySimulator.SimMemberAction action,
		boolean active,
		Color activeColor
	)
	{
		JButton btn = new JButton(text);
		btn.setFont(FontManager.getRunescapeSmallFont());
		btn.setMargin(new Insets(1, 2, 1, 2));
		btn.setFocusPainted(false);
		btn.setBackground(active ? activeColor : ColorScheme.DARKER_GRAY_COLOR);
		btn.setForeground(active ? Color.BLACK : ColorScheme.LIGHT_GRAY_COLOR);
		btn.addActionListener(e ->
		{
			if (onSimMemberAction != null)
			{
				onSimMemberAction.accept(memberId, action);
			}
		});
		return btn;
	}

	private void renderRecommendationCard(
		int spiritPass,
		RaidInvocations invocations,
		List<PlayerSupplyState> members,
		OptimizationResult result
	)
	{
		recommendationCard.removeAll();

		JLabel title = new JLabel(spiritPass == 1
			? "Group Plan (Spirit #1 Lookahead)"
			: "Group Plan (Spirit #2 Final)");
		title.setFont(FontManager.getRunescapeBoldFont());
		title.setForeground(Color.WHITE);
		title.setAlignmentX(LEFT_ALIGNMENT);
		recommendationCard.add(title);

		if (result == null || result.isEmpty())
		{
			JLabel empty = wrappedSmallLabel("Open the Helpful Spirit in the Nexus to scan Life, Chaos, and Power rolls.");
			empty.setBorder(BorderFactory.createEmptyBorder(6, 0, 2, 0));
			recommendationCard.add(empty);
			return;
		}

		OptimizationResult.CandidatePlan best = result.getBestPlan();

		boolean waiting = result.getScannedCount() < result.getTotalPartyCount();
		JLabel statusLbl = wrappedSmallLabel(waiting
			? String.format("Provisional: %d/%d scanned - %s", result.getScannedCount(), result.getTotalPartyCount(), best.getSummaryNote())
			: String.format("All %d scanned - %s", result.getScannedCount(), best.getSummaryNote()));
		statusLbl.setForeground(waiting ? AMBER : BundleType.LIFE.getColor());
		statusLbl.setBorder(BorderFactory.createEmptyBorder(4, 0, 6, 0));
		recommendationCard.add(statusLbl);

		Map<Long, BundleType> picks = best.getPicksByMemberId();
		for (PlayerSupplyState p : members)
		{
			BundleType pick = picks.get(p.getMemberId());
			if (pick == null)
			{
				continue;
			}
			JPanel row = new JPanel();
			row.setLayout(new BoxLayout(row, BoxLayout.Y_AXIS));
			row.setBackground(ColorScheme.DARK_GRAY_COLOR);
			row.setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 6));
			row.setAlignmentX(LEFT_ALIGNMENT);

			JLabel nameLbl = new JLabel(p.getDisplayName());
			nameLbl.setFont(FontManager.getRunescapeBoldFont());
			nameLbl.setForeground(Color.WHITE);
			nameLbl.setAlignmentX(LEFT_ALIGNMENT);

			String pickText = pick.getDisplayName().toUpperCase()
				+ (p.getClaimedBundle() != null ? " (Locked)" : "");
			JLabel pickBadge = new JLabel(pickText);
			pickBadge.setFont(FontManager.getRunescapeBoldFont());
			pickBadge.setForeground(pick.getColor());
			pickBadge.setAlignmentX(LEFT_ALIGNMENT);

			JLabel gainedLbl = wrappedSmallLabel(p.getOffer(pick).formatShort(false));
			gainedLbl.setForeground(ColorScheme.LIGHT_GRAY_COLOR);

			row.add(nameLbl);
			row.add(pickBadge);
			row.add(gainedLbl);

			recommendationCard.add(row);
			recommendationCard.add(Box.createRigidArea(new Dimension(0, 3)));
		}

		JLabel totalsLbl = wrappedHtmlLabel("<b>"
			+ (spiritPass == 1 ? "Expected Wardens Pool: " : "Final Wardens Pool: ")
			+ "</b>" + escapeHtml(best.getExpectedFinalSupplies().formatShort(true)));
		totalsLbl.setBorder(BorderFactory.createEmptyBorder(4, 0, 4, 0));
		recommendationCard.add(totalsLbl);

		List<DropPlanGenerator.DropTransfer> drops = best.getDropPlan();
		if (drops != null && !drops.isEmpty())
		{
			JLabel dropHeader = new JLabel("Drop / Share Plan:");
			dropHeader.setFont(FontManager.getRunescapeBoldFont());
			dropHeader.setForeground(BundleType.POWER.getColor());
			dropHeader.setAlignmentX(LEFT_ALIGNMENT);
			recommendationCard.add(dropHeader);

			for (DropPlanGenerator.DropTransfer transfer : drops)
			{
				JLabel dLbl = wrappedSmallLabel("- " + transfer.formatInstruction());
				dLbl.setForeground(Color.WHITE);
				dLbl.setBorder(BorderFactory.createEmptyBorder(1, 0, 1, 0));
				recommendationCard.add(dLbl);
			}
		}

		if (result.getRankedPlans().size() > 1)
		{
			JLabel altHeader = new JLabel("Runner-Up Options:");
			altHeader.setFont(FontManager.getRunescapeBoldFont());
			altHeader.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
			altHeader.setAlignmentX(LEFT_ALIGNMENT);
			altHeader.setBorder(BorderFactory.createEmptyBorder(6, 0, 2, 0));
			recommendationCard.add(altHeader);

			for (int i = 1; i < result.getRankedPlans().size(); i++)
			{
				OptimizationResult.CandidatePlan alt = result.getRankedPlans().get(i);
				StringBuilder combo = new StringBuilder();
				for (PlayerSupplyState p : members)
				{
					BundleType b = alt.getPicksByMemberId().get(p.getMemberId());
					if (b != null)
					{
						if (combo.length() > 0)
						{
							combo.append(" / ");
						}
						combo.append(b.getDisplayName());
					}
				}
				double scoreDelta = alt.getTotalScore() - best.getTotalScore();
				JLabel altLbl = wrappedSmallLabel(String.format("#%d %s (%.0f pts | %s)",
					i + 1, combo, scoreDelta, alt.getSummaryNote()));
				altLbl.setBorder(BorderFactory.createEmptyBorder(1, 0, 1, 0));
				recommendationCard.add(altLbl);
			}
		}
	}

	private void renderPartyListCard(int spiritPass, List<PlayerSupplyState> members)
	{
		partyListCard.removeAll();

		JLabel title = new JLabel("Party Supplies & Scans");
		title.setFont(FontManager.getRunescapeBoldFont());
		title.setForeground(Color.WHITE);
		title.setAlignmentX(LEFT_ALIGNMENT);
		partyListCard.add(title);
		partyListCard.add(Box.createRigidArea(new Dimension(0, 4)));

		JButton addTeammateBtn = smallButton("+ Add Teammate");
		addTeammateBtn.setAlignmentX(LEFT_ALIGNMENT);
		addTeammateBtn.setMaximumSize(new Dimension(Integer.MAX_VALUE, 24));
		addTeammateBtn.setToolTipText("Manually enter a teammate's supplies & Spirit rolls (great when solo or teammates don't have the plugin)");
		addTeammateBtn.addActionListener(e -> openTeammateEditor(null, false));
		partyListCard.add(addTeammateBtn);

		if (members == null || members.isEmpty())
		{
			partyListCard.add(Box.createRigidArea(new Dimension(0, 4)));
			partyListCard.add(smallLabel("No players tracked yet."));
			return;
		}

		for (PlayerSupplyState p : members)
		{
			boolean editable = isEditableMember != null && isEditableMember.test(p.getMemberId());
			JPanel row = new JPanel();
			row.setLayout(new BoxLayout(row, BoxLayout.Y_AXIS));
			row.setBackground(ColorScheme.DARK_GRAY_COLOR);
			row.setBorder(BorderFactory.createEmptyBorder(5, 6, 5, 6));
			row.setAlignmentX(LEFT_ALIGNMENT);

			// Line 1: Full RSN + [Keris] on its own line (never collides with buttons)
			String nameText = p.getDisplayName() + (p.isHasSunKeris() ? " [Keris]" : "");
			JLabel nameLbl = new JLabel(nameText);
			nameLbl.setFont(FontManager.getRunescapeBoldFont());
			nameLbl.setForeground(Color.WHITE);
			nameLbl.setAlignmentX(LEFT_ALIGNMENT);
			row.add(nameLbl);

			// Line 2: Controls + Scan status cleanly on their own line
			JPanel actionRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 2));
			actionRow.setBackground(ColorScheme.DARK_GRAY_COLOR);
			actionRow.setAlignmentX(LEFT_ALIGNMENT);

			JLabel scanLbl = smallLabel(formatScanStatus(p, spiritPass));
			scanLbl.setForeground(scanStatusColor(p, spiritPass));
			actionRow.add(scanLbl);

			AccountSharingType acctType = p.getEffectiveAccountType();
			JButton shareToggle = new JButton(acctType.getShortLabel());
			shareToggle.setFont(FontManager.getRunescapeSmallFont());
			shareToggle.setMargin(new Insets(1, 5, 1, 5));
			shareToggle.setFocusPainted(false);
			if (acctType == AccountSharingType.GIM)
			{
				shareToggle.setForeground(new Color(0x5D, 0xAD, 0xE2));
			}
			else if (acctType == AccountSharingType.IRON)
			{
				shareToggle.setForeground(BundleType.CHAOS.getColor());
			}
			String gimNote = (acctType == AccountSharingType.GIM && p.getGimGroupName() != null && !p.getGimGroupName().isEmpty())
				? " [" + p.getGimGroupName() + "]"
				: "";
			shareToggle.setToolTipText("Account type: " + acctType.getDisplayName() + gimNote
				+ " (click to cycle Main -> GIM -> IM)");
			shareToggle.addActionListener(e -> onToggleShareable.accept(p.getMemberId()));
			actionRow.add(shareToggle);

			if (editable)
			{
				JButton editBtn = new JButton("Edit");
				editBtn.setFont(FontManager.getRunescapeSmallFont());
				editBtn.setMargin(new Insets(1, 5, 1, 5));
				editBtn.setFocusPainted(false);
				editBtn.setToolTipText("Edit this teammate's supplies and Spirit rolls");
				editBtn.addActionListener(e -> openTeammateEditor(p, !lastSimActive || members.size() > 1));
				actionRow.add(editBtn);
			}
			row.add(actionRow);

			// Line 3: Held supplies wrapped cleanly
			JLabel suppliesLbl = wrappedSmallLabel("Held: " + p.getCurrentSupplies().formatShort(true));
			row.add(suppliesLbl);

			partyListCard.add(Box.createRigidArea(new Dimension(0, 4)));
			partyListCard.add(row);
		}
	}

	private void openTeammateEditor(PlayerSupplyState existing, boolean allowDelete)
	{
		openTeammateEditorForPass(existing, allowDelete, lastSpiritPass);
	}

	private void openTeammateEditorForPass(PlayerSupplyState existing, boolean allowDelete, int targetPass)
	{
		TeammateEditorDialog.DialogOutcome outcome = TeammateEditorDialog.showDialog(
			this,
			existing,
			allowDelete,
			targetPass,
			lastInvocations
		);
		if (outcome.deleted && existing != null && onRemoveTeammate != null)
		{
			onRemoveTeammate.accept(existing.getMemberId());
		}
		else if (outcome.savedState != null && onUpsertTeammate != null)
		{
			onUpsertTeammate.accept(outcome.savedState);
		}
	}

	private String formatScanStatus(PlayerSupplyState p, int spiritPass)
	{
		if (p.getSpiritPass() == spiritPass && p.getClaimedBundle() != null)
		{
			return p.getClaimedBundle().getDisplayName();
		}
		if (p.hasScannedSpirit(spiritPass))
		{
			return "Scanned";
		}
		return "Waiting";
	}

	private Color scanStatusColor(PlayerSupplyState p, int spiritPass)
	{
		if (p.getSpiritPass() == spiritPass && p.getClaimedBundle() != null)
		{
			return p.getClaimedBundle().getColor();
		}
		if (p.hasScannedSpirit(spiritPass))
		{
			return BundleType.LIFE.getColor();
		}
		return AMBER;
	}

	private void emitInvocationOverride()
	{
		if (updatingInvocationsUi)
		{
			return;
		}
		SupplyInvocation sup = (SupplyInvocation) supplyInvocationCombo.getSelectedItem();
		int rl = ((Number) raidLevelSpinner.getValue()).intValue();
		RaidInvocations updated = lastInvocations.toBuilder()
			.raidLevel(rl)
			.supplyInvocation(sup == null ? SupplyInvocation.NONE : sup)
			.dehydration(dehydrationCheck.isSelected())
			.onADiet(onADietCheck.isSelected())
			.overlyDraining(overlyDrainingCheck.isSelected())
			.build();
		onInvocationsOverride.accept(updated);
	}

	private JCheckBox createFlagCheckbox(String text)
	{
		JCheckBox cb = new JCheckBox(text);
		cb.setFont(FontManager.getRunescapeSmallFont());
		cb.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		cb.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		cb.setFocusPainted(false);
		cb.addActionListener(e -> emitInvocationOverride());
		return cb;
	}

	private JButton smallButton(String text)
	{
		JButton btn = new JButton(text);
		btn.setFont(FontManager.getRunescapeSmallFont());
		btn.setMargin(new Insets(2, 6, 2, 6));
		btn.setFocusPainted(false);
		return btn;
	}

	private void stylePassButton(JButton btn, boolean active)
	{
		btn.setFont(FontManager.getRunescapeSmallFont());
		btn.setMargin(new Insets(2, 6, 2, 6));
		btn.setFocusPainted(false);
		btn.setForeground(active ? Color.BLACK : Color.WHITE);
		btn.setBackground(active ? BundleType.POWER.getColor() : ColorScheme.DARK_GRAY_COLOR);
	}

	private JPanel createCard(String title)
	{
		JPanel card = new JPanel();
		card.setLayout(new BoxLayout(card, BoxLayout.Y_AXIS));
		card.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		card.setAlignmentX(LEFT_ALIGNMENT);
		card.setBorder(BorderFactory.createCompoundBorder(
			BorderFactory.createLineBorder(ColorScheme.MEDIUM_GRAY_COLOR),
			BorderFactory.createEmptyBorder(8, 8, 8, 8)
		));

		JLabel lbl = new JLabel(title);
		lbl.setFont(FontManager.getRunescapeBoldFont());
		lbl.setForeground(Color.WHITE);
		lbl.setAlignmentX(LEFT_ALIGNMENT);
		card.add(lbl);
		return card;
	}

	private JLabel smallLabel(String text)
	{
		JLabel lbl = new JLabel(text);
		lbl.setFont(FontManager.getRunescapeSmallFont());
		lbl.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		lbl.setAlignmentX(LEFT_ALIGNMENT);
		return lbl;
	}

	private JLabel wrappedSmallLabel(String plainText)
	{
		return wrappedHtmlLabel(escapeHtml(plainText));
	}

	private JLabel wrappedHtmlLabel(String htmlBody)
	{
		JLabel lbl = new JLabel("<html><body style='width: 170px'>" + htmlBody + "</body></html>");
		lbl.setFont(FontManager.getRunescapeSmallFont());
		lbl.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		lbl.setAlignmentX(LEFT_ALIGNMENT);
		return lbl;
	}

	private static String escapeHtml(String text)
	{
		if (text == null)
		{
			return "";
		}
		return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
	}
}
