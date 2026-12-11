package com.toasupplyoptimizer.party;

import com.toasupplyoptimizer.model.AccountSharingType;
import com.toasupplyoptimizer.model.BundleType;
import com.toasupplyoptimizer.model.PlayerSupplyState;
import com.toasupplyoptimizer.model.RaidInvocations;
import com.toasupplyoptimizer.model.SupplyVector;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import lombok.extern.slf4j.Slf4j;
import net.runelite.client.party.PartyMember;
import net.runelite.client.party.PartyService;

/**
 * Coordinates live party supply states over RuneLite's core {@link PartyService}
 * (sharing the exact same party session as Hub Party Panel), with seamless solo fallback.
 */
@Slf4j
public class PartySupplyCoordinator
{
	public static final long SOLO_LOCAL_MEMBER_ID = -1L;

	private final PartyService partyService;
	private final Map<Long, PlayerSupplyState> members = new ConcurrentHashMap<>();
	private final Map<Long, PlayerSupplyState> manualMembers = new ConcurrentHashMap<>();
	private final Map<Long, AccountSharingType> manualAccountTypeOverrides = new ConcurrentHashMap<>();
	private long nextManualId = -1000L;

	public PartySupplyCoordinator(PartyService partyService)
	{
		this.partyService = partyService;
	}

	public long getLocalMemberId()
	{
		if (partyService != null && partyService.isInParty() && partyService.getLocalMember() != null)
		{
			return partyService.getLocalMember().getMemberId();
		}
		return SOLO_LOCAL_MEMBER_ID;
	}

	public boolean isInParty()
	{
		return partyService != null && partyService.isInParty();
	}

	public void updateLocalInventory(
		String displayName,
		AccountSharingType detectedAccountType,
		String detectedGimGroupName,
		boolean hasSunKeris,
		SupplyVector combinedSupplies,
		boolean broadcast
	)
	{
		updateLocalInventory(displayName, detectedAccountType, detectedGimGroupName, hasSunKeris, combinedSupplies, false, 0, broadcast);
	}

	public void updateLocalInventory(
		String displayName,
		AccountSharingType detectedAccountType,
		String detectedGimGroupName,
		boolean hasSunKeris,
		SupplyVector combinedSupplies,
		boolean inRaid,
		int worldId,
		boolean broadcast
	)
	{
		long localId = getLocalMemberId();
		AccountSharingType baseType = detectedAccountType == null ? AccountSharingType.MAIN : detectedAccountType;
		AccountSharingType effectiveType = manualAccountTypeOverrides.getOrDefault(localId, baseType);
		String normalizedDetectedGim = detectedGimGroupName == null ? "" : detectedGimGroupName.trim();

		members.compute(localId, (id, existing) ->
		{
			PlayerSupplyState.PlayerSupplyStateBuilder b = existing == null
				? PlayerSupplyState.builder().memberId(id)
				: existing.toBuilder();
			String effectiveGimGroup = !normalizedDetectedGim.isEmpty()
				? normalizedDetectedGim
				: (existing != null && existing.getGimGroupName() != null ? existing.getGimGroupName() : "");
			return b
				.displayName(displayName != null && !displayName.isEmpty() ? displayName : "You")
				.accountSharingType(effectiveType)
				.gimGroupName(effectiveGimGroup)
				.hasSunKeris(hasSunKeris)
				.currentSupplies(combinedSupplies == null ? SupplyVector.EMPTY : combinedSupplies)
				.inventorySynced(true)
				.inRaid(inRaid)
				.worldId(worldId)
				.lastUpdatedMs(System.currentTimeMillis())
				.build();
		});

		// Clean up solo placeholder once inside a real RuneLite party
		if (localId != SOLO_LOCAL_MEMBER_ID)
		{
			members.remove(SOLO_LOCAL_MEMBER_ID);
		}

		if (broadcast && isInParty())
		{
			PlayerSupplyState saved = members.get(localId);
			String broadcastGim = saved != null && saved.isGim() ? saved.getGimGroupName() : "";
			String wireName = (displayName != null && !"You".equals(displayName)) ? displayName : "";
			partyService.send(new ToaSupplyInventoryMessage(
				wireName,
				effectiveType.ordinal(),
				broadcastGim,
				hasSunKeris,
				(combinedSupplies == null ? SupplyVector.EMPTY : combinedSupplies).toArray(),
				inRaid,
				worldId
			));
		}
	}

	public void updateLocalSpiritOffer(
		String displayName,
		int spiritPass,
		Map<BundleType, SupplyVector> offers,
		BundleType claimedBundle,
		boolean claimedAlreadyInSupplies,
		AccountSharingType accountType,
		String gimGroupName,
		int worldId,
		boolean broadcast
	)
	{
		long localId = getLocalMemberId();
		AccountSharingType effectiveType = manualAccountTypeOverrides.getOrDefault(
			localId, accountType == null ? AccountSharingType.MAIN : accountType);
		String effectiveGim = (effectiveType == AccountSharingType.GIM && gimGroupName != null) ? gimGroupName.trim() : "";
		SupplyVector life = offers.getOrDefault(BundleType.LIFE, SupplyVector.EMPTY);
		SupplyVector chaos = offers.getOrDefault(BundleType.CHAOS, SupplyVector.EMPTY);
		SupplyVector power = offers.getOrDefault(BundleType.POWER, SupplyVector.EMPTY);

		members.compute(localId, (id, existing) ->
		{
			PlayerSupplyState.PlayerSupplyStateBuilder b = existing == null
				? PlayerSupplyState.builder().memberId(id).displayName(displayName)
				: existing.toBuilder();
			return b
				.displayName(displayName != null && !displayName.isEmpty() ? displayName : "You")
				.accountSharingType(effectiveType)
				.gimGroupName(!effectiveGim.isEmpty() ? effectiveGim : (existing != null ? existing.getGimGroupName() : ""))
				.inRaid(true)
				.worldId(worldId)
				.spiritPass(spiritPass)
				.offeredBundles(PlayerSupplyState.bundleMap(life, chaos, power))
				.claimedBundle(claimedBundle)
				.claimedAlreadyInSupplies(claimedBundle != null && claimedAlreadyInSupplies)
				.lastUpdatedMs(System.currentTimeMillis())
				.build();
		});

		if (broadcast && isInParty())
		{
			PlayerSupplyState saved = members.get(localId);
			String wireGim = saved != null && saved.isGim() ? saved.getGimGroupName() : "";
			String wireName = (displayName != null && !"You".equals(displayName)) ? displayName : "";
			partyService.send(new ToaSpiritOfferMessage(
				wireName,
				spiritPass,
				life.toArray(),
				chaos.toArray(),
				power.toArray(),
				claimedBundle == null ? -1 : claimedBundle.ordinal(),
				claimedBundle != null && claimedAlreadyInSupplies,
				effectiveType.ordinal(),
				wireGim,
				worldId
			));
		}
	}

	public void broadcastSyncRequest()
	{
		if (isInParty())
		{
			partyService.send(new ToaSyncRequestMessage());
		}
	}

	public void broadcastInvocations(RaidInvocations invocations)
	{
		if (invocations == null || !isInParty())
		{
			return;
		}
		partyService.send(new ToaInvocationsSyncMessage(
			invocations.toBitmask(),
			invocations.getRaidLevel(),
			invocations.isDetectedFromBoard()
		));
	}

	public void handleInventoryMessage(ToaSupplyInventoryMessage msg)
	{
		if (msg == null)
		{
			return;
		}
		long memberId = msg.getMemberId();
		AccountSharingType effectiveType = manualAccountTypeOverrides.getOrDefault(memberId, msg.toAccountSharingType());
		String msgGim = msg.getGimGroupName() == null ? "" : msg.getGimGroupName().trim();
		String name = resolveMemberName(memberId, msg.getDisplayName());

		members.compute(memberId, (id, existing) ->
		{
			PlayerSupplyState.PlayerSupplyStateBuilder b = existing == null
				? PlayerSupplyState.builder().memberId(id)
				: existing.toBuilder();
			String gimGroup = !msgGim.isEmpty()
				? msgGim
				: (existing != null && existing.getGimGroupName() != null ? existing.getGimGroupName() : "");
			return b
				.displayName(name)
				.accountSharingType(effectiveType)
				.gimGroupName(gimGroup)
				.hasSunKeris(msg.isHasSunKeris())
				.currentSupplies(msg.toSupplyVector())
				.inventorySynced(true)
				.inRaid(msg.isInRaid())
				.worldId(msg.getWorldId())
				.lastUpdatedMs(System.currentTimeMillis())
				.build();
		});
	}

	public void handleSpiritOfferMessage(ToaSpiritOfferMessage msg)
	{
		if (msg == null)
		{
			return;
		}
		long memberId = msg.getMemberId();
		AccountSharingType effectiveType = manualAccountTypeOverrides.getOrDefault(memberId, msg.toAccountSharingType());
		String msgGim = msg.getGimGroupName() == null ? "" : msg.getGimGroupName().trim();
		String name = resolveMemberName(memberId, msg.getDisplayName());

		members.compute(memberId, (id, existing) ->
		{
			boolean alreadySynced = existing != null && existing.isInventorySynced();
			PlayerSupplyState.PlayerSupplyStateBuilder b = existing == null
				? PlayerSupplyState.builder().memberId(id).inventorySynced(false)
				: existing.toBuilder();
			String gimGroup = !msgGim.isEmpty()
				? msgGim
				: (existing != null && existing.getGimGroupName() != null ? existing.getGimGroupName() : "");
			return b
				.displayName(name)
				.accountSharingType(effectiveType)
				.gimGroupName(gimGroup)
				.inventorySynced(alreadySynced)
				.inRaid(true)
				.worldId(msg.getWorldId() > 0 ? msg.getWorldId() : (existing != null ? existing.getWorldId() : 0))
				.spiritPass(msg.getSpiritPass())
				.offeredBundles(msg.toBundleMap())
				.claimedBundle(msg.getClaimedBundle())
				.claimedAlreadyInSupplies(msg.getClaimedBundle() != null && msg.isClaimedAlreadyInSupplies())
				.lastUpdatedMs(System.currentTimeMillis())
				.build();
		});
	}

	public void handleMemberJoined(long memberId)
	{
		String name = resolveMemberName(memberId, null);
		members.putIfAbsent(memberId, PlayerSupplyState.builder()
			.memberId(memberId)
			.displayName(name)
			.accountSharingType(AccountSharingType.MAIN)
			.gimGroupName("")
			.inventorySynced(false)
			.inRaid(false)
			.worldId(0)
			.lastUpdatedMs(System.currentTimeMillis())
			.build());
	}

	public void handleMemberLeft(long memberId)
	{
		members.remove(memberId);
		manualAccountTypeOverrides.remove(memberId);
	}

	public void handlePartyChanged()
	{
		members.clear();
		manualAccountTypeOverrides.clear();
		if (isInParty() && partyService.getMembers() != null)
		{
			for (PartyMember m : partyService.getMembers())
			{
				handleMemberJoined(m.getMemberId());
			}
		}
	}

	/**
	 * Clears stale spirit offers/claims strictly older than {@code newPass} without wiping
	 * teammates who have already scanned {@code newPass} (e.g. entered Nexus 1-2 ticks earlier).
	 */
	public void clearSpiritOffersBeforePass(int newPass)
	{
		for (Long key : members.keySet())
		{
			members.computeIfPresent(key, (id, existing) -> existing.getSpiritPass() < newPass
				? existing.toBuilder()
					.spiritPass(0)
					.offeredBundles(Collections.emptyMap())
					.claimedBundle(null)
					.claimedAlreadyInSupplies(false)
					.build()
				: existing);
		}
		for (Long key : manualMembers.keySet())
		{
			manualMembers.computeIfPresent(key, (id, existing) -> existing.getSpiritPass() < newPass
				? existing.toBuilder()
					.spiritPass(0)
					.offeredBundles(Collections.emptyMap())
					.claimedBundle(null)
					.claimedAlreadyInSupplies(false)
					.build()
				: existing);
		}
	}

	/**
	 * Clears all spirit offers/claims across both live and manual members (used on full raid exit).
	 */
	public void clearAllSpiritOffers()
	{
		clearSpiritOffersBeforePass(Integer.MAX_VALUE);
	}

	public boolean isManualMember(long memberId)
	{
		return manualMembers.containsKey(memberId);
	}

	public long allocateManualMemberId()
	{
		return nextManualId--;
	}

	public void upsertManualMember(PlayerSupplyState member)
	{
		if (member == null)
		{
			return;
		}
		boolean isExisting = member.getMemberId() <= -1000L && manualMembers.containsKey(member.getMemberId());
		// Respect OSRS ToA's 8-player raid cap when adding brand-new manual teammates
		if (!isExisting && (members.size() + manualMembers.size()) >= 8)
		{
			return;
		}
		long id = member.getMemberId() <= -1000L ? member.getMemberId() : allocateManualMemberId();
		manualMembers.put(id, member.toBuilder()
			.memberId(id)
			.lastUpdatedMs(System.currentTimeMillis())
			.build());
	}

	public void removeManualMember(long memberId)
	{
		manualMembers.remove(memberId);
		manualAccountTypeOverrides.remove(memberId);
	}

	public void syncManualMembersSpiritPass(int spiritPass)
	{
		for (Long key : manualMembers.keySet())
		{
			manualMembers.computeIfPresent(key, (id, p) -> !p.getOfferedBundles().isEmpty()
				? p.toBuilder().spiritPass(spiritPass).build()
				: p);
		}
	}

	public void cycleMemberAccountType(long memberId)
	{
		if (manualMembers.containsKey(memberId))
		{
			manualMembers.computeIfPresent(memberId, (id, cur) -> cur.toBuilder()
				.accountSharingType(cur.getEffectiveAccountType().next())
				.build());
			return;
		}
		members.computeIfPresent(memberId, (id, current) ->
		{
			AccountSharingType next = current.getEffectiveAccountType().next();
			manualAccountTypeOverrides.put(id, next);
			// Preserve gimGroupName so cycling GIM -> IM -> Main -> GIM does not lose real GIM group identity
			return current.toBuilder()
				.accountSharingType(next)
				.build();
		});
	}

	public List<PlayerSupplyState> getOrderedMembers()
	{
		return getOrderedMembers(false, 0, 1);
	}

	/**
	 * Returns party members ordered local-first for UI display.
	 * When {@code localInRaid} is true, filters out non-raid RuneLite party members (e.g. bankstanders
	 * or a second ToA raid team on a different world) so WAITING ON PARTY accurately reflects the active raid.
	 */
	public List<PlayerSupplyState> getOrderedMembers(boolean localInRaid, int localWorldId, int spiritPass)
	{
		// Ensure all active RuneLite party members appear in the table when outside a raid
		if (isInParty() && partyService.getMembers() != null)
		{
			for (PartyMember m : partyService.getMembers())
			{
				handleMemberJoined(m.getMemberId());
			}
		}

		long localId = getLocalMemberId();
		List<PlayerSupplyState> list = new ArrayList<>();
		for (PlayerSupplyState p : members.values())
		{
			if (localInRaid && p.getMemberId() != localId)
			{
				boolean sameWorld = localWorldId <= 0 || p.getWorldId() <= 0 || p.getWorldId() == localWorldId;
				boolean activeInThisRaid = (p.isInRaid() && sameWorld)
					|| (p.hasScannedSpirit(spiritPass) && sameWorld);
				if (!activeInThisRaid)
				{
					continue;
				}
			}
			list.add(p);
		}
		list.addAll(manualMembers.values());
		list.sort(Comparator
			.comparing((PlayerSupplyState p) -> p.getMemberId() != localId)
			.thenComparing(p -> isManualMember(p.getMemberId()))
			.thenComparing(p -> p.getDisplayName() == null ? "" : p.getDisplayName(), String.CASE_INSENSITIVE_ORDER));
		return list;
	}

	private String resolveMemberName(long memberId, String fallbackName)
	{
		if (fallbackName != null && !fallbackName.isEmpty() && !"You".equals(fallbackName))
		{
			return fallbackName;
		}
		if (partyService != null)
		{
			PartyMember m = partyService.getMemberById(memberId);
			if (m != null && m.getDisplayName() != null && !m.getDisplayName().isEmpty())
			{
				return m.getDisplayName();
			}
		}
		return "Player " + Math.abs(memberId % 1000);
	}
}
