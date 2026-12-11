package com.toasupplyoptimizer.ui;

import com.toasupplyoptimizer.model.AccountSharingType;
import com.toasupplyoptimizer.model.BundleType;
import com.toasupplyoptimizer.model.PlayerSupplyState;
import com.toasupplyoptimizer.model.RaidInvocations;
import com.toasupplyoptimizer.model.SupplyType;
import com.toasupplyoptimizer.model.SupplyVector;
import com.toasupplyoptimizer.solver.Spirit2DistributionModel;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Window;
import java.util.Collections;
import java.util.Map;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JTextField;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingUtilities;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.FontManager;

/**
 * Clean modal dialog for manually adding or editing a teammate's held supplies and
 * Helpful Spirit rolls (Life, Chaos, Power). Used both when running live raids with
 * teammates who don't have the plugin installed and when building custom Dev Sim scenarios.
 */
public class TeammateEditorDialog extends JDialog
{
	private enum PickStatus
	{
		AUTO("Auto (Optimize)"),
		LOCK_LIFE("Locked: Life"),
		LOCK_CHAOS("Locked: Chaos"),
		LOCK_POWER("Locked: Power"),
		WAITING("Waiting (Not Opened)");

		private final String label;

		PickStatus(String label)
		{
			this.label = label;
		}

		@Override
		public String toString()
		{
			return label;
		}
	}

	private final long memberId;
	private final int spiritPass;
	private final RaidInvocations invocations;

	private final JTextField nameField;
	private final JComboBox<AccountSharingType> accountTypeCombo;
	private final JTextField gimGroupField;
	private final JCheckBox sunKerisCheck;
	private final JComboBox<PickStatus> statusCombo;

	// Held supplies (potions — brought-in Brew/Restore kept separate from droppable ToA Nectar/Tears)
	private final JSpinner heldSalt;
	private final JSpinner heldAmbrosia;
	private final JSpinner heldAdren;
	private final JSpinner heldNectar;
	private final JSpinner heldTears;
	private final JSpinner heldBrew;
	private final JSpinner heldRestore;
	private final JSpinner heldScarab;
	private final int preservedSilkDoses;
	private final int preservedPrayerRegenDoses;

	// Life offer (doses)
	private final JSpinner lifeAmbrosia;
	private final JSpinner lifeNectar;
	private final JSpinner lifeTears;
	private final JSpinner lifeScarab;
	private final JSpinner lifeSilk;

	// Chaos offer (doses)
	private final JSpinner chaosSalt;
	private final JSpinner chaosAmbrosia;
	private final JSpinner chaosAdren;
	private final JSpinner chaosNectar;
	private final JSpinner chaosTears;

	// Power offer (doses)
	private final JSpinner powerSalt;
	private final JSpinner powerAdren;

	private PlayerSupplyState savedResult = null;
	private boolean deleteRequested = false;

	private TeammateEditorDialog(
		Window owner,
		PlayerSupplyState initial,
		boolean allowDelete,
		int spiritPass,
		RaidInvocations invocations
	)
	{
		super(owner, initial == null ? "Add Teammate Supplies" : "Edit " + initial.getDisplayName(), ModalityType.APPLICATION_MODAL);
		this.memberId = initial == null ? -1L : initial.getMemberId();
		this.spiritPass = spiritPass == 2 ? 2 : 1;
		this.invocations = invocations == null ? RaidInvocations.DEFAULT : invocations;

		setDefaultCloseOperation(DISPOSE_ON_CLOSE);
		getContentPane().setBackground(ColorScheme.DARK_GRAY_COLOR);
		setLayout(new BorderLayout(0, 8));

		JPanel content = new JPanel();
		content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));
		content.setBackground(ColorScheme.DARK_GRAY_COLOR);
		content.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));

		// 1. Player Details
		JPanel infoCard = createSectionCard("Teammate Details", Color.WHITE);
		JPanel infoGrid = createGrid();

		nameField = new JTextField(initial == null ? "Teammate" : initial.getDisplayName(), 14);
		nameField.setFont(FontManager.getRunescapeSmallFont());

		AccountSharingType initialType = initial == null ? AccountSharingType.MAIN : initial.getEffectiveAccountType();
		accountTypeCombo = new JComboBox<>(AccountSharingType.values());
		accountTypeCombo.setFont(FontManager.getRunescapeSmallFont());
		accountTypeCombo.setSelectedItem(initialType);

		gimGroupField = new JTextField(initial == null || initial.getGimGroupName() == null ? "" : initial.getGimGroupName(), 14);
		gimGroupField.setFont(FontManager.getRunescapeSmallFont());
		gimGroupField.setToolTipText("Optional GIM group name (leave blank to share with your GIM group)");
		gimGroupField.setEnabled(initialType == AccountSharingType.GIM);
		accountTypeCombo.addActionListener(e ->
			gimGroupField.setEnabled(accountTypeCombo.getSelectedItem() == AccountSharingType.GIM));

		sunKerisCheck = createCheck("Has Sun Keris (Yellow)",
			initial != null && initial.isHasSunKeris());

		statusCombo = new JComboBox<>(PickStatus.values());
		statusCombo.setFont(FontManager.getRunescapeSmallFont());
		statusCombo.setSelectedItem(initialStatus(initial, this.spiritPass));

		addRow(infoGrid, 0, "Name:", nameField);
		addRow(infoGrid, 1, "Account:", accountTypeCombo);
		addRow(infoGrid, 2, "GIM Group:", gimGroupField);
		addRow(infoGrid, 3, "Pick Status:", statusCombo);
		infoCard.add(infoGrid);
		infoCard.add(sunKerisCheck);
		content.add(infoCard);
		content.add(Box.createRigidArea(new Dimension(0, 6)));

		// 2. Currently Held Supplies (Full / Fractional Potions)
		SupplyVector held = initial == null
			? SupplyVector.builder().add(SupplyType.BREW, 8).add(SupplyType.RESTORE, 8).build()
			: initial.getCurrentSupplies();
		this.preservedSilkDoses = held.get(SupplyType.SILK);
		this.preservedPrayerRegenDoses = held.get(SupplyType.PRAYER_REGEN);

		JPanel heldCard = createSectionCard("Currently Held Supplies (Potions)", Color.WHITE);
		JPanel heldGrid = createGrid();
		heldSalt = potionSpinner(held.get(SupplyType.SALT), SupplyType.SALT, 12.0);
		heldAmbrosia = potionSpinner(held.get(SupplyType.AMBROSIA), SupplyType.AMBROSIA, 12.0);
		heldAdren = potionSpinner(held.get(SupplyType.ADRENALINE), SupplyType.ADRENALINE, 12.0);
		heldScarab = potionSpinner(held.get(SupplyType.SCARAB), SupplyType.SCARAB, 12.0);
		heldNectar = potionSpinner(held.get(SupplyType.NECTAR), SupplyType.NECTAR, 28.0);
		heldTears = potionSpinner(held.get(SupplyType.TEARS), SupplyType.TEARS, 28.0);
		heldBrew = potionSpinner(held.get(SupplyType.BREW), SupplyType.BREW, 28.0);
		heldRestore = potionSpinner(held.get(SupplyType.RESTORE), SupplyType.RESTORE, 28.0);

		addTwoColumnRow(heldGrid, 0, "Salts:", heldSalt, "Ambrosia:", heldAmbrosia);
		addTwoColumnRow(heldGrid, 1, "Adrenaline:", heldAdren, "Scarabs:", heldScarab);
		addTwoColumnRow(heldGrid, 2, "ToA Nectar:", heldNectar, "ToA Tears:", heldTears);
		addTwoColumnRow(heldGrid, 3, "Brews:", heldBrew, "Restores:", heldRestore);
		heldCard.add(heldGrid);
		content.add(heldCard);
		content.add(Box.createRigidArea(new Dimension(0, 6)));

		// 3. Helpful Spirit Offers
		Spirit2DistributionModel model = new Spirit2DistributionModel();
		Map<BundleType, SupplyVector> defaults = model.typicalOffer(this.invocations);
		boolean hasInitialOffers = initial != null && !initial.getOfferedBundles().isEmpty();

		SupplyVector initLife = hasInitialOffers ? initial.getOffer(BundleType.LIFE) : defaults.get(BundleType.LIFE);
		SupplyVector initChaos = hasInitialOffers ? initial.getOffer(BundleType.CHAOS) : defaults.get(BundleType.CHAOS);
		SupplyVector initPower = hasInitialOffers ? initial.getOffer(BundleType.POWER) : defaults.get(BundleType.POWER);

		JButton fillStdBtn = new JButton("Auto-Fill Typical Life & Power for Current Invos");
		fillStdBtn.setFont(FontManager.getRunescapeSmallFont());
		fillStdBtn.setFocusPainted(false);
		fillStdBtn.setAlignmentX(LEFT_ALIGNMENT);
		fillStdBtn.setMaximumSize(new Dimension(Integer.MAX_VALUE, 24));
		content.add(fillStdBtn);
		content.add(Box.createRigidArea(new Dimension(0, 6)));

		// Life (Green)
		JPanel lifeCard = createSectionCard("Life Bundle (Potions)", BundleType.LIFE.getColor());
		JPanel lifeGrid = createGrid();
		lifeAmbrosia = potionSpinner(initLife.get(SupplyType.AMBROSIA), SupplyType.AMBROSIA, 4.0);
		lifeNectar = potionSpinner(initLife.get(SupplyType.NECTAR), SupplyType.NECTAR, 8.0);
		lifeTears = potionSpinner(initLife.get(SupplyType.TEARS), SupplyType.TEARS, 8.0);
		lifeScarab = potionSpinner(initLife.get(SupplyType.SCARAB), SupplyType.SCARAB, 6.0);
		lifeSilk = potionSpinner(initLife.get(SupplyType.SILK), SupplyType.SILK, 6.0);
		addTwoColumnRow(lifeGrid, 0, "Ambrosia:", lifeAmbrosia, "Scarabs:", lifeScarab);
		addTwoColumnRow(lifeGrid, 1, "Nectar:", lifeNectar, "Tears:", lifeTears);
		addRow(lifeGrid, 2, "Silk:", lifeSilk);
		lifeCard.add(lifeGrid);
		content.add(lifeCard);
		content.add(Box.createRigidArea(new Dimension(0, 6)));

		// Chaos (Orange)
		JPanel chaosCard = createSectionCard("Chaos Bundle (Potions)", BundleType.CHAOS.getColor());
		JPanel chaosGrid = createGrid();
		chaosSalt = potionSpinner(initChaos.get(SupplyType.SALT), SupplyType.SALT, 4.0);
		chaosAmbrosia = potionSpinner(initChaos.get(SupplyType.AMBROSIA), SupplyType.AMBROSIA, 2.0);
		chaosAdren = potionSpinner(initChaos.get(SupplyType.ADRENALINE), SupplyType.ADRENALINE, 2.0);
		chaosNectar = potionSpinner(initChaos.get(SupplyType.NECTAR), SupplyType.NECTAR, 9.0);
		chaosTears = potionSpinner(initChaos.get(SupplyType.TEARS), SupplyType.TEARS, 7.0);
		addTwoColumnRow(chaosGrid, 0, "Salts:", chaosSalt, "Ambrosia:", chaosAmbrosia);
		addTwoColumnRow(chaosGrid, 1, "Adrenaline:", chaosAdren, "Nectar:", chaosNectar);
		addRow(chaosGrid, 2, "Tears:", chaosTears);
		chaosCard.add(chaosGrid);
		content.add(chaosCard);
		content.add(Box.createRigidArea(new Dimension(0, 6)));

		// Power (Cyan)
		JPanel powerCard = createSectionCard("Power Bundle (Potions)", BundleType.POWER.getColor());
		JPanel powerGrid = createGrid();
		powerSalt = potionSpinner(initPower.get(SupplyType.SALT), SupplyType.SALT, 4.0);
		powerAdren = potionSpinner(initPower.get(SupplyType.ADRENALINE), SupplyType.ADRENALINE, 3.0);
		addTwoColumnRow(powerGrid, 0, "Salts:", powerSalt, "Adrenaline:", powerAdren);
		powerCard.add(powerGrid);
		content.add(powerCard);

		fillStdBtn.addActionListener(e ->
		{
			Map<BundleType, SupplyVector> typical = model.typicalOffer(this.invocations);
			SupplyVector l = typical.get(BundleType.LIFE);
			SupplyVector p = typical.get(BundleType.POWER);
			lifeAmbrosia.setValue(toPotions(l.get(SupplyType.AMBROSIA), SupplyType.AMBROSIA));
			lifeNectar.setValue(toPotions(l.get(SupplyType.NECTAR), SupplyType.NECTAR));
			lifeTears.setValue(toPotions(l.get(SupplyType.TEARS), SupplyType.TEARS));
			lifeScarab.setValue(toPotions(l.get(SupplyType.SCARAB), SupplyType.SCARAB));
			lifeSilk.setValue(toPotions(l.get(SupplyType.SILK), SupplyType.SILK));
			powerSalt.setValue(toPotions(p.get(SupplyType.SALT), SupplyType.SALT));
			powerAdren.setValue(toPotions(p.get(SupplyType.ADRENALINE), SupplyType.ADRENALINE));
		});

		JScrollPane scroll = new JScrollPane(content);
		scroll.setBorder(null);
		scroll.getVerticalScrollBar().setUnitIncrement(16);
		add(scroll, BorderLayout.CENTER);

		// Bottom buttons
		JPanel footer = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 6));
		footer.setBackground(ColorScheme.DARKER_GRAY_COLOR);

		if (allowDelete)
		{
			JButton deleteBtn = new JButton("Remove");
			deleteBtn.setFont(FontManager.getRunescapeSmallFont());
			deleteBtn.setForeground(new Color(0xE7, 0x4C, 0x3C));
			deleteBtn.setFocusPainted(false);
			deleteBtn.addActionListener(e ->
			{
				deleteRequested = true;
				dispose();
			});
			footer.add(deleteBtn);
		}

		JButton cancelBtn = new JButton("Cancel");
		cancelBtn.setFont(FontManager.getRunescapeSmallFont());
		cancelBtn.setFocusPainted(false);
		cancelBtn.addActionListener(e -> dispose());

		JButton saveBtn = new JButton("Save");
		saveBtn.setFont(FontManager.getRunescapeBoldFont());
		saveBtn.setBackground(BundleType.LIFE.getColor());
		saveBtn.setForeground(Color.BLACK);
		saveBtn.setFocusPainted(false);
		saveBtn.addActionListener(e ->
		{
			savedResult = buildStateFromFields();
			dispose();
		});

		footer.add(cancelBtn);
		footer.add(saveBtn);
		add(footer, BorderLayout.SOUTH);

		setPreferredSize(new Dimension(370, 560));
		pack();
		setLocationRelativeTo(owner);
	}

	public static final class DialogOutcome
	{
		public final PlayerSupplyState savedState;
		public final boolean deleted;

		private DialogOutcome(PlayerSupplyState savedState, boolean deleted)
		{
			this.savedState = savedState;
			this.deleted = deleted;
		}
	}

	public static DialogOutcome showDialog(
		Component parent,
		PlayerSupplyState initial,
		boolean allowDelete,
		int spiritPass,
		RaidInvocations invocations
	)
	{
		Window owner = parent == null ? null : SwingUtilities.getWindowAncestor(parent);
		TeammateEditorDialog dialog = new TeammateEditorDialog(owner, initial, allowDelete, spiritPass, invocations);
		dialog.setVisible(true);
		return new DialogOutcome(dialog.savedResult, dialog.deleteRequested);
	}

	private PlayerSupplyState buildStateFromFields()
	{
		String name = nameField.getText() == null ? "" : nameField.getText().trim();
		if (name.isEmpty())
		{
			name = "Teammate";
		}

		SupplyVector held = SupplyVector.builder()
			.add(SupplyType.SALT, toDoses(heldSalt, SupplyType.SALT))
			.add(SupplyType.AMBROSIA, toDoses(heldAmbrosia, SupplyType.AMBROSIA))
			.add(SupplyType.ADRENALINE, toDoses(heldAdren, SupplyType.ADRENALINE))
			.add(SupplyType.NECTAR, toDoses(heldNectar, SupplyType.NECTAR))
			.add(SupplyType.TEARS, toDoses(heldTears, SupplyType.TEARS))
			.add(SupplyType.BREW, toDoses(heldBrew, SupplyType.BREW))
			.add(SupplyType.RESTORE, toDoses(heldRestore, SupplyType.RESTORE))
			.add(SupplyType.SCARAB, toDoses(heldScarab, SupplyType.SCARAB))
			.add(SupplyType.SILK, preservedSilkDoses)
			.add(SupplyType.PRAYER_REGEN, preservedPrayerRegenDoses)
			.build();

		AccountSharingType acctType = (AccountSharingType) accountTypeCombo.getSelectedItem();
		if (acctType == null)
		{
			acctType = AccountSharingType.MAIN;
		}
		String gimGroup = acctType == AccountSharingType.GIM ? gimGroupField.getText().trim() : "";

		PickStatus status = (PickStatus) statusCombo.getSelectedItem();
		if (status == PickStatus.WAITING)
		{
			return PlayerSupplyState.builder()
				.memberId(memberId)
				.displayName(name)
				.accountSharingType(acctType)
				.gimGroupName(gimGroup)
				.hasSunKeris(sunKerisCheck.isSelected())
				.currentSupplies(held)
				.spiritPass(0)
				.offeredBundles(Collections.emptyMap())
				.claimedBundle(null)
				.lastUpdatedMs(System.currentTimeMillis())
				.build();
		}

		SupplyVector life = SupplyVector.builder()
			.add(SupplyType.AMBROSIA, toDoses(lifeAmbrosia, SupplyType.AMBROSIA))
			.add(SupplyType.NECTAR, toDoses(lifeNectar, SupplyType.NECTAR))
			.add(SupplyType.TEARS, toDoses(lifeTears, SupplyType.TEARS))
			.add(SupplyType.SCARAB, toDoses(lifeScarab, SupplyType.SCARAB))
			.add(SupplyType.SILK, toDoses(lifeSilk, SupplyType.SILK))
			.build();

		SupplyVector chaos = SupplyVector.builder()
			.add(SupplyType.SALT, toDoses(chaosSalt, SupplyType.SALT))
			.add(SupplyType.AMBROSIA, toDoses(chaosAmbrosia, SupplyType.AMBROSIA))
			.add(SupplyType.ADRENALINE, toDoses(chaosAdren, SupplyType.ADRENALINE))
			.add(SupplyType.NECTAR, toDoses(chaosNectar, SupplyType.NECTAR))
			.add(SupplyType.TEARS, toDoses(chaosTears, SupplyType.TEARS))
			.build();

		SupplyVector power = SupplyVector.builder()
			.add(SupplyType.SALT, toDoses(powerSalt, SupplyType.SALT))
			.add(SupplyType.ADRENALINE, toDoses(powerAdren, SupplyType.ADRENALINE))
			.build();

		BundleType claimed = null;
		if (status == PickStatus.LOCK_LIFE)
		{
			claimed = BundleType.LIFE;
		}
		else if (status == PickStatus.LOCK_CHAOS)
		{
			claimed = BundleType.CHAOS;
		}
		else if (status == PickStatus.LOCK_POWER)
		{
			claimed = BundleType.POWER;
		}

		return PlayerSupplyState.builder()
			.memberId(memberId)
			.displayName(name)
			.accountSharingType(acctType)
			.gimGroupName(gimGroup)
			.hasSunKeris(sunKerisCheck.isSelected())
			.currentSupplies(held)
			.spiritPass(spiritPass)
			.offeredBundles(PlayerSupplyState.bundleMap(life, chaos, power))
			.claimedBundle(claimed)
			.lastUpdatedMs(System.currentTimeMillis())
			.build();
	}

	private static PickStatus initialStatus(PlayerSupplyState p, int expectedPass)
	{
		if (p == null)
		{
			return PickStatus.AUTO;
		}
		if (p.getSpiritPass() == expectedPass && p.getClaimedBundle() != null)
		{
			if (p.getClaimedBundle() == BundleType.LIFE)
			{
				return PickStatus.LOCK_LIFE;
			}
			if (p.getClaimedBundle() == BundleType.CHAOS)
			{
				return PickStatus.LOCK_CHAOS;
			}
			if (p.getClaimedBundle() == BundleType.POWER)
			{
				return PickStatus.LOCK_POWER;
			}
		}
		if (!p.hasScannedSpirit(expectedPass))
		{
			return PickStatus.WAITING;
		}
		return PickStatus.AUTO;
	}

	private JPanel createSectionCard(String title, Color accent)
	{
		JPanel card = new JPanel();
		card.setLayout(new BoxLayout(card, BoxLayout.Y_AXIS));
		card.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		card.setAlignmentX(LEFT_ALIGNMENT);
		card.setBorder(BorderFactory.createCompoundBorder(
			BorderFactory.createLineBorder(accent.equals(Color.WHITE) ? ColorScheme.MEDIUM_GRAY_COLOR : accent),
			BorderFactory.createEmptyBorder(6, 8, 6, 8)
		));
		JLabel lbl = new JLabel(title);
		lbl.setFont(FontManager.getRunescapeBoldFont());
		lbl.setForeground(accent);
		lbl.setAlignmentX(LEFT_ALIGNMENT);
		card.add(lbl);
		card.add(Box.createRigidArea(new Dimension(0, 4)));
		return card;
	}

	private JPanel createGrid()
	{
		JPanel grid = new JPanel(new GridBagLayout());
		grid.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		grid.setAlignmentX(LEFT_ALIGNMENT);
		return grid;
	}

	private JSpinner potionSpinner(int initialDoses, SupplyType type, double maxPotions)
	{
		double step = 1.0 / type.getDosesPerFullItem();
		double initial = Math.max(0.0, Math.min(maxPotions, toPotions(initialDoses, type)));
		JSpinner sp = new JSpinner(new SpinnerNumberModel(initial, 0.0, maxPotions, step));
		sp.setFont(FontManager.getRunescapeSmallFont());
		sp.setPreferredSize(new Dimension(58, 22));
		return sp;
	}

	private static double toPotions(int doses, SupplyType type)
	{
		return (double) doses / type.getDosesPerFullItem();
	}

	private static int toDoses(JSpinner spinner, SupplyType type)
	{
		double potions = ((Number) spinner.getValue()).doubleValue();
		return Math.max(0, (int) Math.round(potions * type.getDosesPerFullItem()));
	}

	private JCheckBox createCheck(String label, boolean selected)
	{
		JCheckBox cb = new JCheckBox(label, selected);
		cb.setFont(FontManager.getRunescapeSmallFont());
		cb.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		cb.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		cb.setFocusPainted(false);
		cb.setAlignmentX(LEFT_ALIGNMENT);
		return cb;
	}

	private void addRow(JPanel grid, int row, String label, Component field)
	{
		GridBagConstraints gbc = new GridBagConstraints();
		gbc.insets = new Insets(2, 2, 2, 4);
		gbc.gridy = row;
		gbc.gridx = 0;
		gbc.anchor = GridBagConstraints.WEST;
		grid.add(smallLabel(label), gbc);

		gbc.gridx = 1;
		gbc.gridwidth = 3;
		gbc.weightx = 1.0;
		gbc.fill = GridBagConstraints.HORIZONTAL;
		grid.add(field, gbc);
	}

	private void addTwoColumnRow(JPanel grid, int row, String l1, Component f1, String l2, Component f2)
	{
		GridBagConstraints gbc = new GridBagConstraints();
		gbc.insets = new Insets(2, 2, 2, 4);
		gbc.gridy = row;

		gbc.gridx = 0;
		gbc.anchor = GridBagConstraints.WEST;
		grid.add(smallLabel(l1), gbc);

		gbc.gridx = 1;
		gbc.anchor = GridBagConstraints.EAST;
		grid.add(f1, gbc);

		gbc.gridx = 2;
		gbc.insets = new Insets(2, 10, 2, 4);
		gbc.anchor = GridBagConstraints.WEST;
		grid.add(smallLabel(l2), gbc);

		gbc.gridx = 3;
		gbc.insets = new Insets(2, 2, 2, 2);
		gbc.anchor = GridBagConstraints.EAST;
		grid.add(f2, gbc);
	}

	private JLabel smallLabel(String text)
	{
		JLabel lbl = new JLabel(text);
		lbl.setFont(FontManager.getRunescapeSmallFont());
		lbl.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		return lbl;
	}
}
