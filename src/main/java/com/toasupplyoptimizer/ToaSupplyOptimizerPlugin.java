package com.toasupplyoptimizer;

import com.google.inject.Provides;
import com.toasupplyoptimizer.dev.DevPartySimulator;
import com.toasupplyoptimizer.model.AccountSharingType;
import com.toasupplyoptimizer.model.BundleType;
import com.toasupplyoptimizer.model.OptimizerPreferences;
import com.toasupplyoptimizer.model.PlayerSupplyState;
import com.toasupplyoptimizer.model.RaidInvocations;
import com.toasupplyoptimizer.model.SupplyType;
import com.toasupplyoptimizer.model.SupplyVector;
import com.toasupplyoptimizer.party.PartySupplyCoordinator;
import com.toasupplyoptimizer.party.ToaInvocationsSyncMessage;
import com.toasupplyoptimizer.party.ToaSpiritOfferMessage;
import com.toasupplyoptimizer.party.ToaSupplyInventoryMessage;
import com.toasupplyoptimizer.party.ToaSyncRequestMessage;
import com.toasupplyoptimizer.solver.GroupSupplySolver;
import com.toasupplyoptimizer.solver.OptimizationResult;
import com.toasupplyoptimizer.tracker.GroundDropTracker;
import com.toasupplyoptimizer.tracker.HelpfulSpiritTracker;
import com.toasupplyoptimizer.tracker.InvocationTracker;
import com.toasupplyoptimizer.tracker.LocalSupplyTracker;
import com.toasupplyoptimizer.tracker.PendingDropTracker;
import com.toasupplyoptimizer.ui.GroundDropOverlay;
import com.toasupplyoptimizer.ui.HelpfulSpiritOverlay;
import com.toasupplyoptimizer.ui.InventorySupplyOverlay;
import com.toasupplyoptimizer.ui.SupplyPouchOverlay;
import com.toasupplyoptimizer.ui.ToaSupplyOptimizerPanel;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import javax.inject.Inject;
import javax.inject.Named;
import javax.swing.SwingUtilities;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.MenuAction;
import net.runelite.api.MenuEntry;
import net.runelite.api.Player;
import net.runelite.api.clan.ClanID;
import net.runelite.api.events.ChatMessage;
import net.runelite.api.events.ClanChannelChanged;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.ItemContainerChanged;
import net.runelite.api.events.ItemDespawned;
import net.runelite.api.events.ItemSpawned;
import net.runelite.api.events.MenuEntryAdded;
import net.runelite.api.events.MenuOptionClicked;
import net.runelite.api.events.VarbitChanged;
import net.runelite.api.events.WidgetLoaded;
import net.runelite.api.gameval.SoundEffectID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.events.PartyChanged;
import net.runelite.client.party.PartyService;
import net.runelite.client.party.WSClient;
import net.runelite.client.party.events.UserJoin;
import net.runelite.client.party.events.UserPart;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.NavigationButton;
import net.runelite.client.ui.overlay.OverlayManager;
import net.runelite.client.util.ImageUtil;

@Slf4j
@PluginDescriptor(
	name = "ToA Supply Optimizer",
	description = "Optimizes Tombs of Amascut Helpful Spirit (Life, Chaos, Power) selections across a party with Spirit #1 lookahead and invocation awareness",
	tags = {"toa", "tombs", "amascut", "supply", "supplies", "helpful", "spirit", "party", "raids"}
)
public class ToaSupplyOptimizerPlugin extends Plugin
{
	@Inject
	private Client client;

	@Inject
	private ClientThread clientThread;

	@Inject
	private ToaSupplyOptimizerConfig config;

	@Inject
	private PartyService partyService;

	@Inject
	private WSClient wsClient;

	@Inject
	private OverlayManager overlayManager;

	@Inject
	private ClientToolbar clientToolbar;

	@Inject
	private HelpfulSpiritOverlay spiritOverlay;

	@Inject
	private InventorySupplyOverlay inventorySupplyOverlay;

	@Inject
	private SupplyPouchOverlay supplyPouchOverlay;

	@Inject
	private GroundDropOverlay groundDropOverlay;

	@Inject
	@Named("developerMode")
	private boolean developerMode;

	private LocalSupplyTracker localSupplyTracker;
	private HelpfulSpiritTracker spiritTracker;
	private InvocationTracker invocationTracker;
	private PartySupplyCoordinator partyCoordinator;
	private PendingDropTracker pendingDropTracker;
	private GroundDropTracker groundDropTracker;
	private GroupSupplySolver solver;
	private DevPartySimulator devSimulator;

	private ToaSupplyOptimizerPanel panel;
	private NavigationButton navButton;

	private volatile OptimizerPreferences activePreferences;

	// Offline dev simulation state (strictly local, never sent over PartyService)
	private volatile boolean simulationActive = false;
	private volatile int simulatedSpiritPass = 1;
	private volatile RaidInvocations simulatedInvocations = RaidInvocations.DEFAULT;
	private volatile List<PlayerSupplyState> simulatedMembers = Collections.emptyList();

	@Getter
	private volatile OptimizationResult latestResult;

	private final AtomicLong solveGeneration = new AtomicLong(0L);
	private final Object resultLock = new Object();
	private ExecutorService solverExecutor;
	private boolean wasInRaid = false;
	private int tickCounter = 0;
	private String lastSyncedLocalName = "";

	// Thread-safe snapshots of client state so Swing EDT & executor threads never touch client.* directly
	private volatile boolean running = false;
	private volatile boolean cachedInRaid = false;
	private volatile boolean cachedInNexus = false;
	private volatile int cachedWorldId = 0;
	private volatile String cachedLocalPlayerName = "You";

	@Provides
	ToaSupplyOptimizerConfig provideConfig(ConfigManager configManager)
	{
		return configManager.getConfig(ToaSupplyOptimizerConfig.class);
	}

	@Override
	protected void startUp()
	{
		running = true;
		wasInRaid = false;
		tickCounter = 0;
		lastSyncedLocalName = "";
		simulationActive = false;
		simulatedSpiritPass = 1;
		simulatedInvocations = RaidInvocations.DEFAULT;
		simulatedMembers = Collections.emptyList();
		resetLatestResult();
		cachedInRaid = false;
		cachedInNexus = false;
		cachedWorldId = 0;
		cachedLocalPlayerName = "You";
		solverExecutor = Executors.newSingleThreadExecutor(r ->
		{
			Thread t = new Thread(r, "toa-supply-optimizer-solver");
			t.setDaemon(true);
			return t;
		});
		localSupplyTracker = new LocalSupplyTracker(client);
		spiritTracker = new HelpfulSpiritTracker(client);
		invocationTracker = new InvocationTracker(client);
		partyCoordinator = new PartySupplyCoordinator(partyService);
		pendingDropTracker = new PendingDropTracker();
		groundDropTracker = new GroundDropTracker();
		solver = new GroupSupplySolver();
		devSimulator = new DevPartySimulator();
		activePreferences = preferencesFromConfig(config);

		wsClient.registerMessage(ToaSupplyInventoryMessage.class);
		wsClient.registerMessage(ToaSpiritOfferMessage.class);
		wsClient.registerMessage(ToaInvocationsSyncMessage.class);
		wsClient.registerMessage(ToaSyncRequestMessage.class);

		panel = new ToaSupplyOptimizerPanel(
			activePreferences,
			developerMode,
			this::handlePanelPreferencesChanged,
			this::handleManualInvocationsOverride,
			this::handleManualSpiritPassOverride,
			this::handleToggleMemberShareable,
			this::handleUpsertTeammate,
			this::handleRemoveTeammate,
			this::isMemberEditable,
			this::handleSimulateCurrentParty,
			this::handleLoadSimScenario,
			this::handleBuildRandomSimGroup,
			this::handleRerollSimBundles,
			this::handleAdvanceSimToSpirit2,
			this::handleExitSimMode,
			this::handleSimMemberAction
		);

		final BufferedImage icon = ImageUtil.loadImageResource(getClass(), "panel_icon.png");

		navButton = NavigationButton.builder()
			.tooltip("ToA Supply Optimizer")
			.icon(icon)
			.priority(6)
			.panel(panel)
			.build();

		clientToolbar.addNavigation(navButton);
		overlayManager.add(spiritOverlay);
		overlayManager.add(inventorySupplyOverlay);
		overlayManager.add(supplyPouchOverlay);
		overlayManager.add(groundDropOverlay);

		clientThread.invokeLater(() ->
		{
			if (!running)
			{
				return;
			}
			if (client.getGameState() == GameState.LOGGED_IN)
			{
				refreshClientThreadCache();
				spiritTracker.syncClaimedVarbitFromClient();
				localSupplyTracker.refreshAll();
				invocationTracker.pollInvocationWidget();
				syncLocalInventory(true);
				partyCoordinator.broadcastSyncRequest();
				recomputeAndRefreshUi();
			}
		});
	}

	@Override
	protected void shutDown()
	{
		running = false;
		resetLatestResult();
		if (solverExecutor != null)
		{
			solverExecutor.shutdownNow();
			solverExecutor = null;
		}
		wasInRaid = false;
		simulationActive = false;
		simulatedMembers = Collections.emptyList();
		lastSyncedLocalName = "";
		wsClient.unregisterMessage(ToaSupplyInventoryMessage.class);
		wsClient.unregisterMessage(ToaSpiritOfferMessage.class);
		wsClient.unregisterMessage(ToaInvocationsSyncMessage.class);
		wsClient.unregisterMessage(ToaSyncRequestMessage.class);

		overlayManager.remove(spiritOverlay);
		overlayManager.remove(inventorySupplyOverlay);
		overlayManager.remove(supplyPouchOverlay);
		overlayManager.remove(groundDropOverlay);
		if (navButton != null)
		{
			clientToolbar.removeNavigation(navButton);
		}
		if (pendingDropTracker != null)
		{
			pendingDropTracker.clear();
		}
		if (groundDropTracker != null)
		{
			groundDropTracker.clear();
		}
		latestResult = null;
	}

	public List<GroundDropTracker.GroundDropMarker> getActiveGroundDropMarkers()
	{
		return groundDropTracker == null ? Collections.emptyList() : groundDropTracker.getActiveMarkers();
	}

	public boolean needsPouchOpenToSync()
	{
		return localSupplyTracker != null && localSupplyTracker.needsPouchOpenToSync();
	}

	public boolean hasPendingPouchWithdraws()
	{
		return pendingDropTracker != null && pendingDropTracker.hasPouchWithdraws();
	}

	public Map<SupplyType, PendingDropTracker.HighlightTask> getPendingInventoryDrops()
	{
		return pendingDropTracker == null ? Collections.emptyMap() : pendingDropTracker.getInventoryDrops();
	}

	public Map<SupplyType, PendingDropTracker.HighlightTask> getPendingPouchWithdraws()
	{
		return pendingDropTracker == null ? Collections.emptyMap() : pendingDropTracker.getPouchWithdraws();
	}

	public long getOverlayFrameTick()
	{
		return client == null ? 0L : client.getGameCycle();
	}

	public long getLocalMemberId()
	{
		if (simulationActive)
		{
			List<PlayerSupplyState> simSnap = simulatedMembers;
			if (simSnap != null && !simSnap.isEmpty())
			{
				return simSnap.get(0).getMemberId();
			}
		}
		return partyCoordinator == null ? PartySupplyCoordinator.SOLO_LOCAL_MEMBER_ID : partyCoordinator.getLocalMemberId();
	}

	public int getActiveSpiritPass()
	{
		if (simulationActive && !cachedInRaid)
		{
			return simulatedSpiritPass;
		}
		return spiritTracker == null ? 1 : spiritTracker.getSpiritPass();
	}

	public RaidInvocations getActiveInvocations()
	{
		if (simulationActive)
		{
			return simulatedInvocations;
		}
		return invocationTracker == null ? RaidInvocations.DEFAULT : invocationTracker.getInvocations();
	}

	@Subscribe
	public void onGameStateChanged(GameStateChanged event)
	{
		if (event.getGameState() == GameState.LOADING)
		{
			groundDropTracker.clear();
		}
		else if (event.getGameState() == GameState.LOGGED_IN)
		{
			refreshClientThreadCache();
			spiritTracker.syncClaimedVarbitFromClient();
			localSupplyTracker.refreshAll();
			syncLocalInventory(true);
			recomputeAndRefreshUi();
		}
	}

	@Subscribe
	public void onItemSpawned(ItemSpawned event)
	{
		if (groundDropTracker.onItemSpawned(event, !simulationActive && spiritTracker.isInNexus()))
		{
			refreshGroundDrops(latestResult);
		}
	}

	@Subscribe
	public void onItemDespawned(ItemDespawned event)
	{
		if (groundDropTracker.onItemDespawned(event))
		{
			refreshGroundDrops(latestResult);
			refreshPendingDrops(latestResult);
		}
	}

	@Subscribe
	public void onGameTick(GameTick event)
	{
		tickCounter++;
		refreshClientThreadCache();

		boolean inRaid = cachedInRaid;
		if (!wasInRaid && inRaid)
		{
			// Entering a real ToA raid clears any sticky lobby Spirit pass override and exits dev sim mode
			spiritTracker.clearManualPassOverride();
			if (simulationActive)
			{
				simulationActive = false;
				simulatedMembers = Collections.emptyList();
			}
			syncLocalInventory(true);
			recomputeAndRefreshUi();
		}
		if (wasInRaid && !inRaid && client.getGameState() == GameState.LOGGED_IN)
		{
			// Left ToA raid (to Lobby, POH, GE, etc.) — reset raid-scoped trackers cleanly
			localSupplyTracker.resetRaid();
			spiritTracker.resetRaid();
			invocationTracker.resetForNewRaid();
			partyCoordinator.clearAllSpiritOffers();
			pendingDropTracker.clear();
			groundDropTracker.clear();
			resetLatestResult();
			syncLocalInventory(true);
			recomputeAndRefreshUi();
		}
		wasInRaid = inRaid;

		boolean changed = false;
		if (inRaid)
		{
			if (spiritTracker.updateRegionProgress())
			{
				spiritTracker.consumePassAdvancedFlag();
				resetLatestResult();
				partyCoordinator.clearSpiritOffersBeforePass(spiritTracker.getSpiritPass());
				pendingDropTracker.clear();
				changed = true;
			}
			if (!cachedInNexus)
			{
				pendingDropTracker.clear();
				groundDropTracker.clear();
			}
			else if (pendingDropTracker.onGameTick())
			{
				refreshPendingDrops(latestResult);
			}
		}

		changed |= localSupplyTracker.onGameTick(event);
		String currentLocalName = cachedLocalPlayerName;
		if (!"You".equals(currentLocalName) && !currentLocalName.equals(lastSyncedLocalName))
		{
			localSupplyTracker.refreshAll();
			changed = true;
		}
		if (changed)
		{
			syncLocalInventory(true);
		}

		// Poll ToA Party Board / Active Invocations widget every 2 ticks
		if (tickCounter % 2 == 0 && invocationTracker.pollInvocationWidget())
		{
			partyCoordinator.broadcastInvocations(invocationTracker.getInvocations());
			changed = true;
		}

		if (changed)
		{
			recomputeAndRefreshUi();
		}
	}

	@Subscribe
	public void onWidgetLoaded(WidgetLoaded event)
	{
		boolean changed = false;
		if (localSupplyTracker.onWidgetLoaded(event))
		{
			syncLocalInventory(true);
			changed = true;
		}
		if (spiritTracker.onWidgetLoaded(event))
		{
			if (spiritTracker.consumePassAdvancedFlag())
			{
				resetLatestResult();
				partyCoordinator.clearSpiritOffersBeforePass(spiritTracker.getSpiritPass());
				pendingDropTracker.clear();
			}
			if (spiritTracker.hasAllThreeOffers())
			{
				if (invocationTracker.inferFromBundlesIfUnknown(spiritTracker.getCurrentOffers()))
				{
					partyCoordinator.broadcastInvocations(invocationTracker.getInvocations());
				}
				syncLocalSpiritOffer(true);
			}
			changed = true;
		}
		if (changed)
		{
			recomputeAndRefreshUi();
		}
	}

	@Subscribe
	public void onItemContainerChanged(ItemContainerChanged event)
	{
		boolean changed = false;
		if (localSupplyTracker.onItemContainerChanged(event))
		{
			// Reconcile drop confirmations & pickups strictly on the client thread from the atomic snapshot
			LocalSupplyTracker.SupplySnapshot snap = localSupplyTracker.getSnapshot();
			if (!simulationActive && cachedInNexus)
			{
				pendingDropTracker.reconcileLocalSupplies(snap.combined());
				refreshPendingDrops(latestResult);
			}
			syncLocalInventory(true);
			changed = true;
		}
		if (spiritTracker.onItemContainerChanged(event))
		{
			if (spiritTracker.hasAllThreeOffers())
			{
				if (invocationTracker.inferFromBundlesIfUnknown(spiritTracker.getCurrentOffers()))
				{
					partyCoordinator.broadcastInvocations(invocationTracker.getInvocations());
				}
				syncLocalSpiritOffer(true);
			}
			changed = true;
		}
		if (changed)
		{
			recomputeAndRefreshUi();
		}
	}

	@Subscribe
	public void onMenuOptionClicked(MenuOptionClicked event)
	{
		boolean changed = localSupplyTracker.onMenuOptionClicked(event);
		if (changed)
		{
			syncLocalInventory(true);
		}
		if (spiritTracker.onMenuOptionClicked(event))
		{
			changed = true;
		}
		// Track drops in Nexus so inventory drop highlights clear immediately once dropped
		if (event.getWidget() != null
			&& "Drop".equalsIgnoreCase(event.getMenuOption())
			&& spiritTracker.isInNexus())
		{
			pendingDropTracker.recordDroppedItem(event.getWidget().getItemId());
			refreshPendingDrops(latestResult);
		}
		if (changed)
		{
			recomputeAndRefreshUi();
		}
	}

	@Subscribe
	public void onMenuEntryAdded(MenuEntryAdded event)
	{
		if (!config.deprioritizeOtherBundles())
		{
			return;
		}
		MenuEntry entry = event.getMenuEntry();
		if (entry.getType() != MenuAction.CC_OP || !"Choose".equalsIgnoreCase(entry.getOption()))
		{
			return;
		}
		Widget widget = entry.getWidget();
		if (widget == null)
		{
			return;
		}
		BundleType actual = BundleType.bySelectWidgetId(widget.getId());
		if (actual == null)
		{
			return;
		}

		OptimizationResult res = latestResult;
		if (res == null || res.isEmpty()
			|| res.getSpiritPass() != getActiveSpiritPass()
			|| res.getScannedCount() < res.getTotalPartyCount())
		{
			return;
		}
		BundleType recommended = res.getRecommendedBundle(getLocalMemberId());
		if (recommended == null || actual == recommended)
		{
			return;
		}

		entry.setDeprioritized(true);
		client.getMenu()
			.createMenuEntry(-1)
			.setType(MenuAction.RUNELITE_WIDGET)
			.setOption("Supply Optimizer Info")
			.setTarget(entry.getTarget())
			.onClick(e ->
			{
				client.playSoundEffect(SoundEffectID.PILLORY_WRONG);
				client.addChatMessage(
					ChatMessageType.GAMEMESSAGE,
					"",
					"ToA Supply Optimizer recommends " + recommended.getDisplayName()
						+ ". Right-click to choose another bundle anyway.",
					null
				);
			});
	}

	@Subscribe
	public void onVarbitChanged(VarbitChanged event)
	{
		if (spiritTracker.onVarbitChanged(event))
		{
			BundleType claimed = spiritTracker.getClaimedBundleThisPass();
			if (claimed != null)
			{
				// Server confirmed Helpful Spirit claim (TOA_MIDRAIDLOOT_CLAIMED 0 -> >0):
				// seed claimed bundle into pouch cache (container 810 is not pushed until pouch is opened) and broadcast.
				SupplyVector offer = spiritTracker.getCurrentOffers().get(claimed);
				if (offer != null && !offer.isEmpty())
				{
					localSupplyTracker.seedClaimedBundleIntoPouch(offer);
				}
				syncLocalInventory(true);
				syncLocalSpiritOffer(true);
			}
			else if (!spiritTracker.hasAllThreeOffers())
			{
				// New Spirit pass started (Spirit #2) — clear stale Spirit #1 result & offers strictly < newPass
				spiritTracker.consumePassAdvancedFlag();
				resetLatestResult();
				partyCoordinator.clearSpiritOffersBeforePass(spiritTracker.getSpiritPass());
				pendingDropTracker.clear();
			}
			recomputeAndRefreshUi();
		}
	}

	@Subscribe
	public void onChatMessage(ChatMessage event)
	{
		if (localSupplyTracker.onChatMessage(event))
		{
			syncLocalInventory(true);
			recomputeAndRefreshUi();
		}
	}

	@Subscribe
	public void onConfigChanged(ConfigChanged event)
	{
		if (!ToaSupplyOptimizerConfig.GROUP.equals(event.getGroup()))
		{
			return;
		}
		String key = event.getKey();
		if ("preset".equals(key))
		{
			activePreferences = OptimizerPreferences.forPreset(config.preset());
			SwingUtilities.invokeLater(() -> panel.syncPreferences(activePreferences));
			recomputeAndRefreshUi();
		}
		else if ("spirit1RiskStyle".equals(key) || "midRaidBurn".equals(key))
		{
			activePreferences = preferencesFromConfig(config);
			SwingUtilities.invokeLater(() -> panel.syncPreferences(activePreferences));
			recomputeAndRefreshUi();
		}
	}

	private static OptimizerPreferences preferencesFromConfig(ToaSupplyOptimizerConfig cfg)
	{
		return OptimizerPreferences.forPreset(
			cfg.preset(),
			cfg.spirit1RiskStyle(),
			cfg.midRaidBurn()
		);
	}

	@Subscribe
	public void onClanChannelChanged(ClanChannelChanged event)
	{
		if (event.getClanId() == ClanID.GROUP_IRONMAN && client.getGameState() == GameState.LOGGED_IN)
		{
			syncLocalInventory(true);
			recomputeAndRefreshUi();
		}
	}

	@Subscribe
	public void onPartyChanged(PartyChanged event)
	{
		partyCoordinator.handlePartyChanged();
		clientThread.invokeLater(() ->
		{
			if (!running)
			{
				return;
			}
			localSupplyTracker.refreshAll();
			syncLocalInventory(true);
			if (spiritTracker.hasAllThreeOffers())
			{
				syncLocalSpiritOffer(true);
			}
			if (invocationTracker.hasKnownInvocations())
			{
				partyCoordinator.broadcastInvocations(invocationTracker.getInvocations());
			}
			recomputeAndRefreshUi();
		});
	}

	@Subscribe
	public void onUserJoin(UserJoin event)
	{
		partyCoordinator.handleMemberJoined(event.getMemberId());
		// Re-broadcast local state so newly joined teammates immediately see our supplies & offers
		clientThread.invokeLater(() ->
		{
			if (!running)
			{
				return;
			}
			syncLocalInventory(true);
			if (spiritTracker.hasAllThreeOffers())
			{
				syncLocalSpiritOffer(true);
			}
			if (invocationTracker.hasKnownInvocations())
			{
				partyCoordinator.broadcastInvocations(invocationTracker.getInvocations());
			}
			recomputeAndRefreshUi();
		});
	}

	@Subscribe
	public void onUserPart(UserPart event)
	{
		partyCoordinator.handleMemberLeft(event.getMemberId());
		recomputeAndRefreshUi();
	}

	@Subscribe
	public void onToaSupplyInventoryMessage(ToaSupplyInventoryMessage msg)
	{
		if (msg == null || msg.getMemberId() == partyCoordinator.getLocalMemberId())
		{
			return;
		}
		partyCoordinator.handleInventoryMessage(msg);
		recomputeAndRefreshUi();
	}

	@Subscribe
	public void onToaSpiritOfferMessage(ToaSpiritOfferMessage msg)
	{
		if (msg == null || msg.getMemberId() == partyCoordinator.getLocalMemberId())
		{
			return;
		}
		partyCoordinator.handleSpiritOfferMessage(msg);
		recomputeAndRefreshUi();
	}

	@Subscribe
	public void onToaInvocationsSyncMessage(ToaInvocationsSyncMessage msg)
	{
		if (msg == null || msg.getMemberId() == partyCoordinator.getLocalMemberId())
		{
			return;
		}
		if (invocationTracker.applyPartySync(msg.toRaidInvocations()))
		{
			recomputeAndRefreshUi();
		}
	}

	@Subscribe
	public void onToaSyncRequestMessage(ToaSyncRequestMessage msg)
	{
		if (msg == null || msg.getMemberId() == partyCoordinator.getLocalMemberId())
		{
			return;
		}
		clientThread.invokeLater(() ->
		{
			if (!running || client.getGameState() != GameState.LOGGED_IN)
			{
				return;
			}
			refreshClientThreadCache();
			syncLocalInventory(true);
			if (spiritTracker.hasAllThreeOffers())
			{
				syncLocalSpiritOffer(true);
			}
			if (invocationTracker.hasKnownInvocations())
			{
				partyCoordinator.broadcastInvocations(invocationTracker.getInvocations());
			}
		});
	}

	private void handlePanelPreferencesChanged(OptimizerPreferences updated)
	{
		this.activePreferences = updated;
		recomputeAndRefreshUi();
	}

	private void handleManualInvocationsOverride(RaidInvocations manual)
	{
		if (simulationActive)
		{
			simulatedInvocations = manual;
			recomputeAndRefreshUi();
			return;
		}
		invocationTracker.applyManualOverride(manual);
		partyCoordinator.broadcastInvocations(manual);
		recomputeAndRefreshUi();
	}

	private void handleManualSpiritPassOverride(int pass)
	{
		if (simulationActive)
		{
			simulatedSpiritPass = pass == 2 ? 2 : 1;
			List<PlayerSupplyState> updated = new ArrayList<>(simulatedMembers.size());
			for (PlayerSupplyState p : simulatedMembers)
			{
				updated.add(p.getOfferedBundles().isEmpty() ? p : p.toBuilder().spiritPass(simulatedSpiritPass).build());
			}
			simulatedMembers = updated;
			recomputeAndRefreshUi();
			return;
		}
		spiritTracker.setManualSpiritPass(pass);
		partyCoordinator.syncManualMembersSpiritPass(spiritTracker.getSpiritPass());
		clientThread.invokeLater(() ->
		{
			if (!running)
			{
				return;
			}
			if (spiritTracker.hasAllThreeOffers())
			{
				syncLocalSpiritOffer(true);
			}
			recomputeAndRefreshUi();
		});
	}

	private boolean isMemberEditable(long memberId)
	{
		if (simulationActive)
		{
			return true;
		}
		return partyCoordinator != null && partyCoordinator.isManualMember(memberId);
	}

	private void handleUpsertTeammate(PlayerSupplyState edited)
	{
		if (edited == null)
		{
			return;
		}
		if (simulationActive)
		{
			List<PlayerSupplyState> updated = new ArrayList<>();
			boolean replaced = false;
			for (PlayerSupplyState p : simulatedMembers)
			{
				if (p.getMemberId() == edited.getMemberId())
				{
					updated.add(edited);
					replaced = true;
				}
				else
				{
					updated.add(p);
				}
			}
			if (!replaced)
			{
				long newId = -200L - simulatedMembers.size() - System.currentTimeMillis() % 10000L;
				updated.add(edited.toBuilder().memberId(newId).build());
			}
			simulatedMembers = updated;
			recomputeAndRefreshUi();
			return;
		}

		// Live / solo mode: add or edit a manual teammate (e.g., teammate without plugin)
		partyCoordinator.upsertManualMember(edited);
		recomputeAndRefreshUi();
	}

	private void handleRemoveTeammate(long memberId)
	{
		if (simulationActive)
		{
			List<PlayerSupplyState> updated = new ArrayList<>();
			for (PlayerSupplyState p : simulatedMembers)
			{
				if (p.getMemberId() != memberId)
				{
					updated.add(p);
				}
			}
			simulatedMembers = updated;
			recomputeAndRefreshUi();
			return;
		}
		partyCoordinator.removeManualMember(memberId);
		recomputeAndRefreshUi();
	}

	private void handleToggleMemberShareable(long memberId)
	{
		if (simulationActive)
		{
			List<PlayerSupplyState> updated = new ArrayList<>(simulatedMembers.size());
			for (PlayerSupplyState p : simulatedMembers)
			{
				if (p.getMemberId() == memberId)
				{
					AccountSharingType nextType = p.getEffectiveAccountType().next();
					updated.add(p.toBuilder()
						.accountSharingType(nextType)
						.build());
				}
				else
				{
					updated.add(p);
				}
			}
			simulatedMembers = updated;
			recomputeAndRefreshUi();
			return;
		}
		partyCoordinator.cycleMemberAccountType(memberId);
		recomputeAndRefreshUi();
	}

	private void handleSimulateCurrentParty()
	{
		if (!developerMode || cachedInRaid)
		{
			return;
		}
		RaidInvocations invocs = invocationTracker.getInvocations();
		List<PlayerSupplyState> liveParty = partyCoordinator.getOrderedMembers();
		DevPartySimulator.SimulatedRaid sim = devSimulator.buildFromCurrentParty(liveParty, invocs);
		simulationActive = true;
		simulatedSpiritPass = sim.getSpiritPass();
		simulatedInvocations = sim.getInvocations();
		simulatedMembers = new ArrayList<>(sim.getMembers());
		recomputeAndRefreshUi();
	}

	private void handleLoadSimScenario(DevPartySimulator.ScenarioPreset preset)
	{
		if (!developerMode)
		{
			return;
		}
		DevPartySimulator.SimulatedRaid sim = devSimulator.buildScenario(preset);
		simulationActive = true;
		simulatedSpiritPass = sim.getSpiritPass();
		simulatedInvocations = sim.getInvocations();
		simulatedMembers = new ArrayList<>(sim.getMembers());
		recomputeAndRefreshUi();
	}

	private void handleBuildRandomSimGroup(int playerCount)
	{
		if (!developerMode)
		{
			return;
		}
		RaidInvocations invocs = simulationActive ? simulatedInvocations : invocationTracker.getInvocations();
		int pass = simulationActive ? simulatedSpiritPass : 1;
		DevPartySimulator.SimulatedRaid sim = devSimulator.buildRandomGroup(playerCount, pass, invocs);
		simulationActive = true;
		simulatedSpiritPass = sim.getSpiritPass();
		simulatedInvocations = sim.getInvocations();
		simulatedMembers = new ArrayList<>(sim.getMembers());
		recomputeAndRefreshUi();
	}

	private void handleRerollSimBundles()
	{
		if (!simulationActive || simulatedMembers.isEmpty())
		{
			handleSimulateCurrentParty();
			return;
		}
		DevPartySimulator.SimulatedRaid sim = devSimulator.rerollBundles(
			simulatedMembers,
			simulatedSpiritPass,
			simulatedInvocations
		);
		simulatedMembers = new ArrayList<>(sim.getMembers());
		recomputeAndRefreshUi();
	}

	private void handleAdvanceSimToSpirit2()
	{
		if (!simulationActive || simulatedMembers.isEmpty())
		{
			return;
		}
		OptimizationResult cur = latestResult;
		Map<Long, BundleType> picks = (cur != null && !cur.isEmpty())
			? cur.getBestPlan().getPicksByMemberId()
			: Collections.emptyMap();
		DevPartySimulator.SimulatedRaid next = devSimulator.advanceToSpirit2(
			simulatedMembers,
			picks,
			simulatedInvocations,
			activePreferences
		);
		simulatedSpiritPass = next.getSpiritPass();
		simulatedMembers = new ArrayList<>(next.getMembers());
		recomputeAndRefreshUi();
	}

	private void handleSimMemberAction(long memberId, DevPartySimulator.SimMemberAction action)
	{
		if (!simulationActive)
		{
			return;
		}
		simulatedMembers = devSimulator.applyMemberAction(
			simulatedMembers,
			memberId,
			action,
			simulatedSpiritPass,
			simulatedInvocations
		);
		recomputeAndRefreshUi();
	}

	private void handleExitSimMode()
	{
		simulationActive = false;
		simulatedMembers = new ArrayList<>();
		recomputeAndRefreshUi();
	}

	private void syncLocalInventory(boolean broadcast)
	{
		String name = getLocalPlayerName();
		lastSyncedLocalName = name;
		partyCoordinator.updateLocalInventory(
			name,
			localSupplyTracker.detectAccountSharingType(),
			localSupplyTracker.detectGimGroupName(),
			localSupplyTracker.isHasSunKeris(),
			localSupplyTracker.getCombinedSupplies(),
			cachedInRaid,
			cachedWorldId,
			broadcast
		);
	}

	private void syncLocalSpiritOffer(boolean broadcast)
	{
		BundleType claimed = spiritTracker.getClaimedBundleThisPass();
		partyCoordinator.updateLocalSpiritOffer(
			getLocalPlayerName(),
			spiritTracker.getSpiritPass(),
			spiritTracker.getCurrentOffers(),
			claimed,
			claimed != null,
			localSupplyTracker.detectAccountSharingType(),
			localSupplyTracker.detectGimGroupName(),
			cachedWorldId,
			broadcast
		);
	}

	private void refreshClientThreadCache()
	{
		if (spiritTracker != null)
		{
			cachedInRaid = spiritTracker.isInToaRaid();
			cachedInNexus = spiritTracker.isInNexus();
		}
		cachedWorldId = client.getWorld();
		cachedLocalPlayerName = readLocalPlayerNameOnClientThread();
	}

	private void resetLatestResult()
	{
		synchronized (resultLock)
		{
			solveGeneration.incrementAndGet();
			latestResult = null;
		}
	}

	private String readLocalPlayerNameOnClientThread()
	{
		Player lp = client.getLocalPlayer();
		if (lp != null && lp.getName() != null && !lp.getName().isEmpty())
		{
			return lp.getName();
		}
		if (partyService.isInParty() && partyService.getLocalMember() != null)
		{
			String name = partyService.getLocalMember().getDisplayName();
			if (name != null && !name.isEmpty())
			{
				return name;
			}
		}
		return "You";
	}

	private String getLocalPlayerName()
	{
		return cachedLocalPlayerName;
	}

	private void recomputeAndRefreshUi()
	{
		ExecutorService exec = solverExecutor;
		if (!running || exec == null || exec.isShutdown())
		{
			return;
		}
		final boolean inRaid = cachedInRaid;
		final int worldId = cachedWorldId;
		final boolean isSim = developerMode && simulationActive && !inRaid;
		final int pass = isSim ? simulatedSpiritPass : spiritTracker.getSpiritPass();
		final RaidInvocations invocs = isSim ? simulatedInvocations : invocationTracker.getInvocations();
		final OptimizerPreferences prefs = activePreferences;
		final List<PlayerSupplyState> uiMembers = isSim
			? new ArrayList<>(simulatedMembers)
			: partyCoordinator.getOrderedMembers(inRaid, worldId, pass);
		final boolean inParty = !isSim && partyCoordinator.isInParty();

		final long localMemberId = getLocalMemberId();
		final String localName = cachedLocalPlayerName;
		final LocalSupplyTracker.SupplySnapshot supplySnap = localSupplyTracker.getSnapshot();
		final boolean inNexus = !isSim && cachedInNexus;

		// Credit in-flight Nexus floor supplies to their assigned recipient before solving
		// so a second donor is not asked to drop a duplicate while the first donor's drop sits on the floor.
		final Map<Long, SupplyVector> floorCredit = inNexus
			? groundDropTracker.getInFlightSuppliesByRecipientId()
			: Collections.emptyMap();
		final List<PlayerSupplyState> solverMembers;
		if (floorCredit.isEmpty())
		{
			solverMembers = uiMembers;
		}
		else
		{
			solverMembers = new ArrayList<>(uiMembers.size());
			for (PlayerSupplyState m : uiMembers)
			{
				SupplyVector inFlight = floorCredit.get(m.getMemberId());
				solverMembers.add(inFlight == null
					? m
					: m.toBuilder().currentSupplies(m.getCurrentSupplies().add(inFlight)).build());
			}
		}

		final long gen = solveGeneration.incrementAndGet();
		exec.execute(() ->
		{
			if (!running || solveGeneration.get() != gen)
			{
				return;
			}
			OptimizationResult solved = solver.solve(
				solverMembers,
				pass,
				invocs,
				prefs,
				() -> !running || solveGeneration.get() != gen
			);
			synchronized (resultLock)
			{
				// Discard stale async completions so resets or newer solves are never overwritten
				if (!running || solveGeneration.get() != gen)
				{
					return;
				}
				latestResult = solved;
			}
			List<com.toasupplyoptimizer.solver.DropPlanGenerator.DropTransfer> drops =
				(solved == null || solved.isEmpty()) ? Collections.emptyList() : solved.getBestPlan().getDropPlan();
			// Background thread publishes the new drop plan WITHOUT reconciling local inventory/pouch deltas
			pendingDropTracker.recompute(
				localMemberId,
				localName,
				drops,
				supplySnap.getInventory(),
				supplySnap.getPouch(),
				inNexus,
				groundDropTracker.getActiveSupplyTypes(),
				false
			);
			groundDropTracker.recompute(localMemberId, localName, drops, inNexus);
			SwingUtilities.invokeLater(() ->
			{
				if (running && solveGeneration.get() == gen)
				{
					panel.updateState(inParty, inRaid, isSim, pass, invocs, uiMembers, solved);
				}
			});
		});
	}

	private void refreshGroundDrops(OptimizationResult solved)
	{
		if (groundDropTracker == null || spiritTracker == null)
		{
			return;
		}
		groundDropTracker.recompute(
			getLocalMemberId(),
			cachedLocalPlayerName,
			(solved == null || solved.isEmpty()) ? Collections.emptyList() : solved.getBestPlan().getDropPlan(),
			!simulationActive && cachedInNexus
		);
	}

	private void refreshPendingDrops(OptimizationResult solved)
	{
		if (pendingDropTracker == null || localSupplyTracker == null || spiritTracker == null)
		{
			return;
		}
		LocalSupplyTracker.SupplySnapshot snap = localSupplyTracker.getSnapshot();
		pendingDropTracker.recompute(
			getLocalMemberId(),
			cachedLocalPlayerName,
			(solved == null || solved.isEmpty()) ? Collections.emptyList() : solved.getBestPlan().getDropPlan(),
			snap.getInventory(),
			snap.getPouch(),
			!simulationActive && cachedInNexus,
			groundDropTracker == null ? Collections.emptySet() : groundDropTracker.getActiveSupplyTypes(),
			false
		);
	}
}
