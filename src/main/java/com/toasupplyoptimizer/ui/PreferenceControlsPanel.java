package com.toasupplyoptimizer.ui;

import com.toasupplyoptimizer.model.BundleType;
import com.toasupplyoptimizer.model.OptimizerPreferences;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.GridLayout;
import java.awt.Insets;
import java.util.EnumMap;
import java.util.Map;
import java.util.function.Consumer;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.FontManager;

/**
 * Clean, uncluttered strategy preference controls for the RuneLite side panel.
 * Exposes high-level strategy preset, Spirit #1 lookahead style, and Paths 3-4 burn level
 * without overwhelming users with raw item weight sliders.
 */
public class PreferenceControlsPanel extends JPanel
{
	private final Consumer<OptimizerPreferences> onPreferencesChanged;
	private boolean updatingProgrammatically = false;

	private final JComboBox<OptimizerPreferences.Preset> presetCombo;
	private final JLabel presetDescLabel;
	private final Map<OptimizerPreferences.Spirit1RiskStyle, JButton> riskButtons =
		new EnumMap<>(OptimizerPreferences.Spirit1RiskStyle.class);
	private final Map<OptimizerPreferences.MidRaidBurnLevel, JButton> burnButtons =
		new EnumMap<>(OptimizerPreferences.MidRaidBurnLevel.class);

	private OptimizerPreferences currentPrefs;

	public PreferenceControlsPanel(
		OptimizerPreferences initial,
		Consumer<OptimizerPreferences> onPreferencesChanged
	)
	{
		this.onPreferencesChanged = onPreferencesChanged;
		this.currentPrefs = initial == null
			? OptimizerPreferences.forPreset(OptimizerPreferences.Preset.BALANCED)
			: initial;

		setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
		setBackground(ColorScheme.DARKER_GRAY_COLOR);
		setBorder(BorderFactory.createCompoundBorder(
			BorderFactory.createLineBorder(ColorScheme.MEDIUM_GRAY_COLOR),
			BorderFactory.createEmptyBorder(8, 8, 8, 8)
		));

		JLabel title = new JLabel("Strategy Preferences");
		title.setFont(FontManager.getRunescapeBoldFont());
		title.setForeground(Color.WHITE);
		title.setAlignmentX(LEFT_ALIGNMENT);
		add(title);
		add(Box.createRigidArea(new Dimension(0, 4)));

		presetCombo = new JComboBox<>(OptimizerPreferences.Preset.values());
		presetCombo.setFont(FontManager.getRunescapeSmallFont());
		presetCombo.setAlignmentX(LEFT_ALIGNMENT);
		presetCombo.setMaximumSize(new Dimension(Integer.MAX_VALUE, 24));
		presetCombo.addActionListener(e ->
		{
			if (updatingProgrammatically)
			{
				return;
			}
			OptimizerPreferences.Preset selected = (OptimizerPreferences.Preset) presetCombo.getSelectedItem();
			if (selected != null)
			{
				OptimizerPreferences next = OptimizerPreferences.forPreset(selected);
				applyPreferencesToControls(next);
				emit(next);
			}
		});
		add(presetCombo);

		presetDescLabel = new JLabel();
		presetDescLabel.setFont(FontManager.getRunescapeSmallFont());
		presetDescLabel.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		presetDescLabel.setAlignmentX(LEFT_ALIGNMENT);
		presetDescLabel.setBorder(BorderFactory.createEmptyBorder(3, 0, 6, 0));
		add(presetDescLabel);

		// Spirit #1 Lookahead Style
		JLabel riskLbl = smallLabel("Spirit #1 Lookahead Style:");
		add(riskLbl);
		JPanel riskRow = new JPanel(new GridLayout(1, 3, 4, 0));
		riskRow.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		riskRow.setAlignmentX(LEFT_ALIGNMENT);
		riskRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, 24));
		for (OptimizerPreferences.Spirit1RiskStyle style : OptimizerPreferences.Spirit1RiskStyle.values())
		{
			JButton btn = createSegmentButton(style.getDisplayName(), style.getTooltip());
			btn.addActionListener(e ->
			{
				if (updatingProgrammatically)
				{
					return;
				}
				OptimizerPreferences next = OptimizerPreferences.forPreset(
					currentPrefs.getPreset(),
					style,
					currentPrefs.getMidRaidBurn()
				);
				applyPreferencesToControls(next);
				emit(next);
			});
			riskButtons.put(style, btn);
			riskRow.add(btn);
		}
		add(Box.createRigidArea(new Dimension(0, 2)));
		add(riskRow);
		add(Box.createRigidArea(new Dimension(0, 6)));

		// Paths 3-4 Supply Burn
		JLabel burnLbl = smallLabel("Paths 3-4 Supply Usage:");
		add(burnLbl);
		JPanel burnRow = new JPanel(new GridLayout(1, 3, 4, 0));
		burnRow.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		burnRow.setAlignmentX(LEFT_ALIGNMENT);
		burnRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, 24));
		for (OptimizerPreferences.MidRaidBurnLevel burn : OptimizerPreferences.MidRaidBurnLevel.values())
		{
			JButton btn = createSegmentButton(burn.getDisplayName(), "Expected supply burn during Paths 3 & 4");
			btn.addActionListener(e ->
			{
				if (updatingProgrammatically)
				{
					return;
				}
				OptimizerPreferences next = OptimizerPreferences.forPreset(
					currentPrefs.getPreset(),
					currentPrefs.getRiskStyle(),
					burn
				);
				applyPreferencesToControls(next);
				emit(next);
			});
			burnButtons.put(burn, btn);
			burnRow.add(btn);
		}
		add(Box.createRigidArea(new Dimension(0, 2)));
		add(burnRow);

		applyPreferencesToControls(this.currentPrefs);
	}

	public void applyPreferencesToControls(OptimizerPreferences prefs)
	{
		if (prefs == null)
		{
			return;
		}
		this.currentPrefs = prefs;
		updatingProgrammatically = true;
		try
		{
			presetCombo.setSelectedItem(prefs.getPreset());
			String safeDesc = prefs.getPreset().getDescription()
				.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
			presetDescLabel.setText("<html><body style='width: 170px'>" + safeDesc + "</body></html>");

			for (Map.Entry<OptimizerPreferences.Spirit1RiskStyle, JButton> e : riskButtons.entrySet())
			{
				styleSegmentButton(e.getValue(), e.getKey() == prefs.getRiskStyle());
			}
			for (Map.Entry<OptimizerPreferences.MidRaidBurnLevel, JButton> e : burnButtons.entrySet())
			{
				styleSegmentButton(e.getValue(), e.getKey() == prefs.getMidRaidBurn());
			}
		}
		finally
		{
			updatingProgrammatically = false;
		}
	}

	private void emit(OptimizerPreferences next)
	{
		if (onPreferencesChanged != null)
		{
			onPreferencesChanged.accept(next);
		}
	}

	private JButton createSegmentButton(String text, String tooltip)
	{
		JButton btn = new JButton(text);
		btn.setFont(FontManager.getRunescapeSmallFont());
		btn.setMargin(new Insets(2, 4, 2, 4));
		btn.setFocusPainted(false);
		btn.setToolTipText(tooltip);
		return btn;
	}

	private void styleSegmentButton(JButton btn, boolean active)
	{
		btn.setForeground(active ? Color.BLACK : Color.WHITE);
		btn.setBackground(active ? BundleType.POWER.getColor() : ColorScheme.DARK_GRAY_COLOR);
	}

	private JLabel smallLabel(String text)
	{
		JLabel lbl = new JLabel(text);
		lbl.setFont(FontManager.getRunescapeSmallFont());
		lbl.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		lbl.setAlignmentX(LEFT_ALIGNMENT);
		return lbl;
	}
}
