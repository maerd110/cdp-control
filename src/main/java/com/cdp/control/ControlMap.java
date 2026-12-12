package com.cdp.control;

import com.cdp.codpattern.adapter.forge.network.ModNetworkChannel;
import com.cdp.codpattern.app.backpack.service.BackpackDistributor;
import com.cdp.codpattern.app.match.ModeRoomBackedMap;
import com.cdp.codpattern.app.match.ModeRoomHandle;
import com.cdp.codpattern.app.match.model.DamageContext;
import com.cdp.codpattern.app.match.model.DamageDecision;
import com.cdp.codpattern.app.match.model.DeathContext;
import com.cdp.codpattern.app.match.model.DeathDecision;
import com.cdp.codpattern.app.match.model.JoinRoomRequest;
import com.cdp.codpattern.app.match.model.JoinRoomResult;
import com.cdp.codpattern.app.match.model.LeaveRoomResult;
import com.cdp.codpattern.app.match.model.PlayerRespawnContext;
import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.model.TeamDescriptor;
import com.cdp.codpattern.app.match.model.result.ModeOperationResult;
import com.cdp.codpattern.app.match.port.ModeCombatEventPort;
import com.cdp.codpattern.app.match.port.ModeRespawnPolicyPort;
import com.cdp.codpattern.app.match.port.ModeRoomEvictionPort;
import com.cdp.codpattern.app.match.port.ModeRoomLifecyclePort;
import com.cdp.codpattern.app.match.port.ModeRoomReadPort;
import com.cdp.codpattern.app.match.port.ModeRosterPort;
import com.cdp.codpattern.app.match.port.ReadyStatePort;
import com.cdp.codpattern.app.match.port.TeamRoomPort;
import com.cdp.codpattern.app.match.runtime.termination.ForceEndContext;
import com.cdp.codpattern.app.match.runtime.termination.ModeForceEndHandler;
import com.cdp.codpattern.app.match.runtime.termination.RoomTerminationService;
import com.cdp.codpattern.app.tdm.service.CombatRegenService;
import com.cdp.codpattern.app.tdm.service.WarmupMovementLockService;
import com.cdp.codpattern.config.tdm.CodTdmConfig;
import com.cdp.codpattern.fpsmatch.room.CodTdmRoomManager;
import com.cdp.codpattern.fpsmatch.room.PlayerInfo;
import com.cdp.codpattern.network.match.LeaveRoomResultPacket;
import com.cdp.codpattern.network.match.RoomPreviewRosterPacket;
import com.cdp.codpattern.network.match.GamePhasePacket;
import com.cdp.codpattern.network.match.ScoreUpdatePacket;
import com.cdp.codpattern.network.match.TeamPlayerListPacket;
import com.mojang.logging.LogUtils;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointData;
import com.phasetranscrystal.fpsmatch.core.map.BaseMap;
import com.phasetranscrystal.fpsmatch.core.map.BaseTeam;
import com.phasetranscrystal.fpsmatch.core.map.SpawnSafetyValidator;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetCarriedItemPacket;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.BossEvent;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.AABB;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

final class ControlMap extends BaseMap implements ModeRoomBackedMap, ModeRoomReadPort, ModeRoomEvictionPort,
        TeamRoomPort, ReadyStatePort, ModeCombatEventPort, ModeRespawnPolicyPort, ModeRosterPort {
    private static final int RESPAWN_DELAY = 3 * ControlRules.TICKS_PER_SECOND;
    static final int START_COUNTDOWN = 15 * ControlRules.TICKS_PER_SECOND;
    private static final int ROUND_BREAK = 5 * ControlRules.TICKS_PER_SECOND;
    private final RoomId id;
    private final ControlLayout layout;
    private final ControlVotes votes = new ControlVotes(this);
    private final List<BaseTeam> teams;
    private final ModeRoomHandle handle;
    private final Set<UUID> ready = new HashSet<>();
    private final Set<UUID> alive = new HashSet<>();
    private final Map<UUID, Long> respawning = new LinkedHashMap<>();
    private final Map<UUID, Integer> regenCooldowns = new HashMap<>();
    private final Map<UUID, Integer> lastSpawn = new HashMap<>();
    private final Map<UUID, Integer> kills = new HashMap<>();
    private final Map<UUID, Integer> deaths = new HashMap<>();
    private final Map<UUID, Integer> streaks = new HashMap<>();
    private final Map<UUID, Integer> maxStreaks = new HashMap<>();
    private final int[] wins = new int[2];
    private final int[] spawnCursor = new int[2];
    private final ServerBossEvent clock = new ServerBossEvent(Component.empty(), BossEvent.BossBarColor.WHITE,
            BossEvent.BossBarOverlay.PROGRESS);
    private final ServerBossEvent siteA = new ServerBossEvent(Component.literal("A"), BossEvent.BossBarColor.YELLOW,
            BossEvent.BossBarOverlay.NOTCHED_6);
    private final ServerBossEvent siteB = new ServerBossEvent(Component.literal("B"), BossEvent.BossBarColor.YELLOW,
            BossEvent.BossBarOverlay.NOTCHED_6);
    private final List<ServerBossEvent> bars = List.of(clock, siteA, siteB);
    private ControlRules.Round round;
    private int attackTeam;
    private int roundNumber;
    private int countdownTicks;
    private int breakTicks;
    private long ticks;
    private int rosterVersion;

    private final ModeForceEndHandler forceEnd = new ModeForceEndHandler() {
        @Override public ModeOperationResult<Void> stop(ForceEndContext context) {
            stopMatch();
            return ModeOperationResult.success(null);
        }

        @Override public ModeOperationResult<Void> cleanup(ForceEndContext context) {
            for (UUID member : deletionMembers()) {
                evictRecoveredMember(member);
                ServerPlayer player = online(member);
                if (player != null) notifyLeft(player);
            }
            ready.clear();
            clearStats();
            CodTdmRoomManager.getInstance().markRoomListDirty();
            return ModeOperationResult.success(null);
        }
    };

    ControlMap(ServerLevel level, String name, AreaData area) {
        super(level, name, area, ControlMode.TYPE);
        id = RoomId.of(ControlMode.TYPE, name);
        layout = new ControlLayout(this);
        teams = List.of(addTeam(ControlMode.RED, ControlRules.TEAM_LIMIT), addTeam(ControlMode.BLUE, ControlRules.TEAM_LIMIT));
        teams.forEach(team -> {
            team.getPlayerTeam().setAllowFriendlyFire(false);
            team.getPlayerTeam().setCollisionRule(net.minecraft.world.scores.Team.CollisionRule.NEVER);
        });
        handle = ModeRoomHandle.builder(id, this, new Lifecycle())
                .withTeam(this).withReady(this).withVote(votes).withCombatEvents(this).withRoster(this)
                .withMapEdit(layout.endEditor()).withRespawnPolicy(this).build();
    }

    private final class Lifecycle implements ModeRoomLifecyclePort {
        @Override public RoomId roomId() { return id; }
        @Override public String gameType() { return getGameType(); }
        @Override public String mapName() { return getMapName(); }
        @Override public String modeDisplayNameKey() { return ControlMode.TITLE; }
        @Override public void syncToClient() { ControlMap.this.syncToClient(); }
        @Override public ModeForceEndHandler forceEndHandler() { return forceEnd; }
        @Override public JoinRoomResult checkTransferAdmission(ServerPlayer player, JoinRoomRequest request) {
            return checkAdmission(player, request, requestedTeam(request));
        }
        @Override public JoinRoomResult join(ServerPlayer player, JoinRoomRequest request) {
            return joinRoom(player, request);
        }
        @Override public LeaveRoomResult leave(ServerPlayer player) {
            // The codPattern room packet sends the acknowledgment for this path.
            leaveMember(player);
            return LeaveRoomResult.success(id, "OK");
        }
    }

    ControlLayout layout() { return layout; }
    @Override public ModeRoomHandle roomHandle() { return handle; }
    @Override public ModeForceEndHandler forceEndHandler() { return forceEnd; }
    @Override public RoomId roomId() { return id; }
    @Override public String getGameType() { return ControlMode.TYPE; }
    @Override public String gameType() { return getGameType(); }
    @Override public String mapName() { return getMapName(); }
    @Override public String modeDisplayNameKey() { return ControlMode.TITLE; }
    @Override public String phaseName() {
        if (!isStart) return "WAITING";
        if (countdownTicks > 0) return "COUNTDOWN";
        return breakTicks > 0 ? "WARMUP" : "PLAYING";
    }
    @Override public AreaData mapArea() { return getMapArea(); }
    @Override public String dimensionId() { return getServerLevel().dimension().location().toString(); }
    @Override public boolean containsJoinedPlayer(UUID player) { return checkGameHasPlayer(player); }
    @Override public boolean containsSpectator(ServerPlayer player) { return checkSpecHasPlayer(player); }
    @Override public boolean isStarted() { return isStart; }
    @Override public boolean isWaitingPhase() { return !isStart && !recoveryBlocked(); }
    @Override public boolean isPlayingPhase() { return isStart && round != null && countdownTicks == 0 && breakTicks == 0; }
    @Override public boolean canDealDamage() { return isPlayingPhase() && !recoveryBlocked(); }
    @Override public boolean isPlayerInvincible(UUID player) { return false; }
    @Override public boolean hasMatchEndTeleportPoint() { return layout.exit().isPresent(); }
    @Override public Optional<SpawnPointData> matchEndTeleportPoint() { return layout.exit(); }
    @Override public int getRemainingTimeTicks() {
        if (countdownTicks > 0) return countdownTicks;
        return isPlayingPhase() ? round.ticks() : breakTicks;
    }
    @Override public int getMaxPlayerCapacity() { return 2 * ControlRules.TEAM_LIMIT; }
    @Override public List<TeamDescriptor> teamDescriptors() { return ControlMode.TEAMS; }
    @Override public Map<String, Integer> getTeamScoresSnapshot() {
        return Map.of(ControlMode.RED, wins[0], ControlMode.BLUE, wins[1]);
    }
    @Override public Map<String, Integer> getTeamPlayerCountsSnapshot() {
        return Map.of(ControlMode.RED, teams.get(0).getPlayerCount(),
                ControlMode.BLUE, teams.get(1).getPlayerCount());
    }
    @Override public Map<String, Integer> teamPlayerCountsSnapshot() { return getTeamPlayerCountsSnapshot(); }
    private static String canonicalTeam(String name) {
        return switch (name == null ? "" : name) {
            case "kortac" -> ControlMode.RED;
            case "specgru" -> ControlMode.BLUE;
            default -> name == null ? "" : name;
        };
    }

    @Override public boolean hasTeam(String name) { return ControlMode.TEAM_NAMES.contains(canonicalTeam(name)); }
    @Override public boolean isTeamFull(String name) { return getMapTeams().testTeamIsFull(canonicalTeam(name)); }
    @Override public Optional<String> findTeamNameByPlayer(ServerPlayer player) {
        return getMapTeams().getTeamByPlayer(player).map(team -> team.name).filter(this::hasTeam);
    }
    @Override public boolean canJoinWithBalance(String name, int maxTeamDiff) { return hasTeam(name) && !isTeamFull(name); }
    @Override public Optional<String> chooseAutoJoinTeam(int maxTeamDiff) {
        return teams.stream().filter(team -> !isTeamFull(team.name))
                .min(java.util.Comparator.comparingInt(BaseTeam::getPlayerCount)).map(team -> team.name);
    }

    @Override public void join(ServerPlayer player) { joinRoom(player, JoinRoomRequest.autoTeam()); }
    @Override public void join(String team, ServerPlayer player) { joinRoom(player, JoinRoomRequest.team(team)); }
    @Override public void joinSpec(ServerPlayer player) { joinRoom(player, JoinRoomRequest.spectatorOnly()); }

    private String requestedTeam(JoinRoomRequest request) {
        if (request != null && request.spectator()) return "";
        return (request == null ? Optional.<String>empty() : request.preferredTeamName())
                .map(ControlMap::canonicalTeam).or(() -> chooseAutoJoinTeam(0)).orElse("");
    }

    private JoinRoomResult checkAdmission(ServerPlayer player, JoinRoomRequest request, String target) {
        if (player == null) return JoinRoomResult.failure(id, "PLAYER_MISSING", "");
        if (checkGameHasPlayer(player) || checkSpecHasPlayer(player)) return JoinRoomResult.success(id, "ALREADY_JOINED");
        if (!termination().canJoin(id, player.getUUID())) {
            return JoinRoomResult.failure(id, "RECOVERY_PENDING", "message.codpattern.force_end.pending");
        }
        if (!isWaitingPhase() || votes.active()) return JoinRoomResult.failure(id, "PHASE_LOCKED", "message.cdp_control.locked");
        if (!layout.ready()) return JoinRoomResult.failure(id, "MAP_INCOMPLETE", "message.cdp_control.incomplete");
        if (!com.cdp.codpattern.config.storage.ServerMapStorage.canUse(gameType())) {
            return JoinRoomResult.failure(id, "STORAGE_LOCKED", "message.codpattern.storage.locked");
        }
        if ((request == null || !request.spectator()) && (!hasTeam(target) || isTeamFull(target))) {
            return JoinRoomResult.failure(id, "TEAM_FULL", "message.cdp_control.team_full");
        }
        return JoinRoomResult.success(id, "OK");
    }

    private JoinRoomResult joinRoom(ServerPlayer player, JoinRoomRequest request) {
        String target = requestedTeam(request);
        JoinRoomResult admission = checkAdmission(player, request, target);
        if (!admission.success() || "ALREADY_JOINED".equals(admission.code())) return admission;
        if (request != null && request.spectator()) {
            super.joinSpec(player);
            if (!checkSpecHasPlayer(player)) return JoinRoomResult.failure(id, "JOIN_FAILED", "message.cdp_control.locked");
        } else {
            super.join(target, player);
            if (!checkGameHasPlayer(player)) return JoinRoomResult.failure(id, "JOIN_FAILED", "message.cdp_control.locked");
        }
        rosterChanged();
        return admission;
    }

    @Override public void switchTeam(ServerPlayer player, String name) {
        String team = canonicalTeam(name);
        if (!isWaitingPhase() || votes.active() || !hasTeam(team) || isTeamFull(team)
                || !(checkGameHasPlayer(player) || checkSpecHasPlayer(player))
                || team.equals(findTeamNameByPlayer(player).orElse(""))) return;
        player.setGameMode(GameType.ADVENTURE);
        getMapTeams().joinTeam(team, player);
        initializeReadyState(player);
        rosterChanged();
    }

    @Override public void leave(ServerPlayer player) {
        leaveMember(player);
        notifyLeft(player);
    }

    @Override public void onPlayerLoggedOut(ServerPlayer player) {
        leaveMember(player);
    }

    private void leaveMember(ServerPlayer player) {
        super.leave(player);
        removePlayerState(player.getUUID());
        bars.forEach(bar -> bar.removePlayer(player));
        sendWaitingPhase(player);
        rosterChanged();
    }

    private void notifyLeft(ServerPlayer player) {
        ModNetworkChannel.sendToPlayer(new LeaveRoomResultPacket(true, id.encode(), "OK", ""), player);
    }

    private void sendWaitingPhase(ServerPlayer player) {
        ModNetworkChannel.sendToPlayer(new GamePhasePacket("WAITING", 0), player);
    }

    @Override public Set<UUID> deletionMembers() { return Set.copyOf(getMapTeams().getJoinedPlayersWithSpec()); }

    @Override public void evictRecoveredMember(UUID player) {
        getMapTeams().removePlayer(player);
        removePlayerState(player);
        ServerPlayer online = online(player);
        if (online != null) bars.forEach(bar -> bar.removePlayer(online));
    }

    private void removePlayerState(UUID player) {
        votes.memberLeft(player);
        alive.remove(player);
        respawning.remove(player);
        regenCooldowns.remove(player);
        ready.remove(player);
        lastSpawn.remove(player);
        kills.remove(player);
        deaths.remove(player);
        streaks.remove(player);
        maxStreaks.remove(player);
    }

    private void clearStats() {
        kills.clear();
        deaths.clear();
        streaks.clear();
        maxStreaks.clear();
    }

    @Override public void initializeReadyState(ServerPlayer player) { ready.remove(player.getUUID()); }
    @Override public boolean setPlayerReady(ServerPlayer player, boolean value) {
        if (!isWaitingPhase() || votes.active() || !checkGameHasPlayer(player)) return false;
        if (value) ready.add(player.getUUID());
        else ready.remove(player.getUUID());
        rosterChanged();
        return true;
    }

    boolean everyoneReady() { return !ready.isEmpty() && ready.containsAll(getMapTeams().getJoinedUUID()); }

    String startError() {
        if (!isWaitingPhase()) return "message.cdp_control.locked";
        if (!layout.ready()) return "message.cdp_control.incomplete";
        if (teams.stream().anyMatch(team -> team.getPlayerCount() == 0)) return "message.cdp_control.two_teams";
        for (UUID id : getMapTeams().getJoinedUUID()) {
            ServerPlayer player = online(id);
            if (player == null || !player.isAlive()) return "message.cdp_control.unavailable_player";
            if (!hasSafeSpawn(player, true) || !hasSafeSpawn(player, false)) return "message.cdp_control.spawn_blocked";
        }
        return "";
    }

    @Override public void startGame() {
        String error = startError();
        if (!error.isEmpty()) {
            broadcast(Component.translatable(error));
            return;
        }
        try {
            votes.clear();
            termination().begin(id, getMapTeams().getJoinedPlayersWithSpec(), layout.exit().orElse(null));
            clearStats();
            wins[0] = 0;
            wins[1] = 0;
            roundNumber = 0;
            attackTeam = getServerLevel().random.nextInt(2);
            isStart = true;
            countdownTicks = START_COUNTDOWN;
            startRound();
        } catch (RuntimeException failure) {
            LogUtils.getLogger().error("Cannot start Control room {}", id, failure);
            broadcast(Component.translatable("message.cdp_control.start_failed"));
            termination().finishNormally(this);
            stopMatch();
        }
    }

    private void startRound() {
        roundNumber++;
        round = new ControlRules.Round();
        streaks.clear();
        breakTicks = 0;
        respawning.clear();
        regenCooldowns.clear();
        alive.clear();
        lastSpawn.clear();
        spawnCursor[0] = 0;
        spawnCursor[1] = 0;
        for (int team = 0; team < 2; team++) {
            for (UUID id : teams.get(team).getPlayerList()) {
                ServerPlayer player = online(id);
                if (player == null) continue;
                if (spawn(player, team)) {
                    alive.add(id);
                    if (countdownTicks > 0) WarmupMovementLockService.lock(player);
                } else player.setGameMode(GameType.SPECTATOR);
                player.sendSystemMessage(Component.translatable(team == attackTeam
                        ? "message.cdp_control.attack" : "message.cdp_control.defend", roundNumber));
            }
        }
        for (UUID member : getMapTeams().getJoinedPlayersWithSpec()) {
            ServerPlayer player = online(member);
            if (player != null) bars.forEach(bar -> bar.addPlayer(player));
        }
        rosterChanged();
    }

    private boolean hasSafeSpawn(ServerPlayer player, boolean attack) {
        return layout.spawns(attack).stream().anyMatch(point -> SpawnSafetyValidator.isSafe(getServerLevel(), player, point));
    }

    private boolean spawn(ServerPlayer player, int team) {
        List<SpawnPointData> points = layout.spawns(team == attackTeam);
        for (int attempt = 0; attempt < points.size(); attempt++) {
            int index = (spawnCursor[team] + attempt) % points.size();
            if (!teleportToPoint(player, points.get(index))) continue;
            spawnCursor[team] = (index + 1) % points.size();
            lastSpawn.put(player.getUUID(), index);
            player.setGameMode(GameType.ADVENTURE);
            player.removeAllEffects();
            player.clearFire();
            player.setHealth(player.getMaxHealth());
            player.getFoodData().setFoodLevel(20);
            player.getFoodData().setSaturation(5);
            player.invulnerableTime = 0;
            player.hurtTime = 0;
            termination().registerRoundInventory(player);
            clearPlayerInventory(player);
            BackpackDistributor.forceDistributeBackpackItemsSilently(player);
            player.getInventory().selected = 0;
            player.connection.send(new ClientboundSetCarriedItemPacket(0));
            return true;
        }
        return false;
    }

    private void processRespawns() {
        for (UUID id : List.copyOf(respawning.keySet())) {
            if (ticks < respawning.get(id)) continue;
            respawning.remove(id);
            int team = teamOf(id);
            ServerPlayer player = online(id);
            if (player == null || team < 0 || round.respawns(team) <= 0) continue;
            if (spawn(player, team) && round.claimRespawn(team)) alive.add(id);
            else player.sendSystemMessage(Component.translatable("message.cdp_control.spawn_blocked"));
            rosterChanged();
        }
    }

    @Override public DamageDecision onPlayerHurt(ServerPlayer victim, DamageContext context) {
        if (!canDealDamage() || !alive.contains(victim.getUUID())) return DamageDecision.cancel();
        if (context.attacker().filter(other -> other != victim &&
                (!alive.contains(other.getUUID()) || teamOf(other.getUUID()) == teamOf(victim.getUUID()))).isPresent()) {
            return DamageDecision.cancel();
        }
        if (context.amount() > 0) CombatRegenService.onPlayerDamaged(regenCooldowns, victim, CodTdmConfig.getConfig());
        return DamageDecision.passThrough();
    }

    @Override public DeathDecision onPlayerDeath(ServerPlayer victim, DeathContext context) {
        UUID id = victim.getUUID();
        if (!canDealDamage() || !alive.remove(id)) return DeathDecision.cancelAndRestoreHealth();
        regenCooldowns.remove(id);
        int team = teamOf(id);
        victim.setGameMode(GameType.SPECTATOR);
        deaths.merge(id, 1, Integer::sum);
        streaks.remove(id);
        context.killer().filter(killer -> alive.contains(killer.getUUID()) && teamOf(killer.getUUID()) == 1 - team)
                .ifPresent(killer -> {
                    UUID killerId = killer.getUUID();
                    kills.merge(killerId, 1, Integer::sum);
                    maxStreaks.merge(killerId, streaks.merge(killerId, 1, Integer::sum), Math::max);
                });
        long reserved = respawning.keySet().stream().filter(player -> teamOf(player) == team).count();
        if (team >= 0 && round.respawns(team) > reserved) {
            respawning.put(id, ticks + RESPAWN_DELAY);
            victim.sendSystemMessage(Component.translatable("message.cdp_control.respawn", RESPAWN_DELAY / 20));
        } else {
            victim.sendSystemMessage(Component.translatable("message.cdp_control.eliminated"));
        }
        rosterChanged();
        return DeathDecision.cancelAndRestoreHealth();
    }

    @Override public void onPlayerRespawn(ServerPlayer player, PlayerRespawnContext context) {
        if (!isStart || context.endConquered()) return;
        if (!alive.contains(player.getUUID())) player.setGameMode(GameType.SPECTATOR);
        else if (countdownTicks > 0) WarmupMovementLockService.lock(player);
    }

    @Override public void tick() {
        votes.tick();
        if (!isStart) return;
        ticks++;
        if (teams.stream().anyMatch(team -> team.getPlayerList().stream().noneMatch(id -> online(id) != null))) {
            if (hasMatchWinner()) {
                victory();
                return;
            }
            int remaining = teams.get(0).getPlayerList().stream().anyMatch(id -> online(id) != null) ? 0 : 1;
            if (teams.get(remaining).getPlayerList().stream().anyMatch(id -> online(id) != null)) {
                broadcast(Component.translatable("message.cdp_control.forfeit", teamName(remaining)));
                finishWithResult(remaining, true);
            } else {
                termination().finishNormally(this);
            }
            return;
        }
        if (countdownTicks > 0) {
            if (--countdownTicks == 0) {
                unlockMovement();
                syncRoomState();
            }
            return;
        }
        if (breakTicks > 0) {
            if (--breakTicks == 0) {
                if (hasMatchWinner()) victory();
                else {
                    attackTeam = 1 - attackTeam;
                    startRound();
                }
            }
            return;
        }
        enforceBoundary();
        processRespawns();
        if (!regenCooldowns.isEmpty()) {
            CombatRegenService.tick(regenCooldowns, alive.stream().map(this::online).toList(),
                    respawning.keySet(), true, CodTdmConfig.getConfig());
        }
        ControlRules.Outcome result = round.tick(occupancy(layout.area(ControlMode.SITE_A)),
                occupancy(layout.area(ControlMode.SITE_B)), teamRemains(attackTeam), teamRemains(1 - attackTeam));
        if (result != ControlRules.Outcome.PLAYING) endRound(result);
        if (ticks % 20 == 0) {
            markSite(layout.area(ControlMode.SITE_A), round.a());
            markSite(layout.area(ControlMode.SITE_B), round.b());
        }
    }

    private boolean teamRemains(int team) {
        return teams.get(team).getPlayerList().stream().anyMatch(id -> online(id) != null
                && (alive.contains(id) || respawning.containsKey(id)));
    }

    private int teamOf(UUID id) {
        if (teams.get(0).hasPlayer(id)) return 0;
        return teams.get(1).hasPlayer(id) ? 1 : -1;
    }

    private void enforceBoundary() {
        AABB bounds = getMapArea().getBlockInclusiveAABB();
        for (UUID id : List.copyOf(alive)) {
            ServerPlayer player = online(id);
            if (player == null || !player.isAlive() || player.isSpectator()) {
                alive.remove(id);
                continue;
            }
            if (player.serverLevel() != getServerLevel() || !bounds.contains(player.position())) {
                int team = teamOf(id);
                List<SpawnPointData> points = layout.spawns(team == attackTeam);
                int index = lastSpawn.getOrDefault(id, 0);
                if (points.isEmpty() || !teleportToPoint(player, points.get(index))) {
                    onPlayerDeath(player, new DeathContext(player.damageSources().fellOutOfWorld(), null, Optional.empty()));
                }
            }
        }
    }

    private ControlRules.Occupancy occupancy(AreaData site) {
        int attack = 0;
        int defense = 0;
        AABB bounds = site.getBlockInclusiveAABB();
        for (UUID id : alive) {
            ServerPlayer player = online(id);
            if (player == null || player.serverLevel() != getServerLevel() || !bounds.contains(player.position())) continue;
            if (teamOf(id) == attackTeam) attack++;
            else defense++;
        }
        return new ControlRules.Occupancy(attack, defense);
    }

    private void endRound(ControlRules.Outcome outcome) {
        int winner = switch (outcome) {
            case ATTACK_CAPTURE, ATTACK_ELIMINATION -> attackTeam;
            case DEFEND_ELIMINATION, DEFEND_TIME -> 1 - attackTeam;
            default -> -1;
        };
        if (winner >= 0) wins[winner]++;
        Component reason = Component.translatable("result.cdp_control." + outcome.name().toLowerCase(java.util.Locale.ROOT));
        broadcast(winner < 0 ? reason : Component.translatable("message.cdp_control.round_winner",
                teamName(winner), reason, wins[0], wins[1]));
        breakTicks = ROUND_BREAK;
        respawning.clear();
        alive.clear();
        for (UUID id : getMapTeams().getJoinedUUID()) {
            ServerPlayer player = online(id);
            if (player != null) player.setGameMode(GameType.SPECTATOR);
        }
        rosterChanged();
    }

    private boolean hasMatchWinner() {
        return wins[0] == ControlRules.ROUNDS_TO_WIN || wins[1] == ControlRules.ROUNDS_TO_WIN;
    }

    @Override public void victory() {
        int winner = wins[0] == ControlRules.ROUNDS_TO_WIN ? 0 : 1;
        broadcast(Component.translatable("message.cdp_control.match_winner", teamName(winner), wins[0], wins[1]));
        finishWithResult(winner, false);
    }

    private void finishWithResult(int winner, boolean forfeit) {
        List<UUID> members = List.copyOf(getMapTeams().getJoinedPlayersWithSpec());
        Map<String, List<PlayerInfo>> finalRoster = roster();
        ControlMatchResult result = new ControlMatchResult(getMapName(), winner, forfeit, wins[0], wins[1],
                finalRoster.get(ControlMode.RED).stream().map(ControlMatchResult.Player::from).toList(),
                finalRoster.get(ControlMode.BLUE).stream().map(ControlMatchResult.Player::from).toList());
        termination().finishNormally(this);
        for (UUID member : members) {
            ServerPlayer player = online(member);
            if (player != null) result.send(player);
        }
    }

    @Override public boolean victoryGoal() { return false; } // Round and match outcomes are committed in tick().
    @Override public void resetGame() {
        if (isStart) termination().finishNormally(this);
        else stopMatch();
    }

    private void stopMatch() {
        votes.clear();
        unlockMovement();
        for (UUID member : getMapTeams().getJoinedPlayersWithSpec()) {
            ServerPlayer player = online(member);
            if (player != null) sendWaitingPhase(player);
        }
        isStart = false;
        round = null;
        countdownTicks = 0;
        breakTicks = 0;
        alive.clear();
        respawning.clear();
        regenCooldowns.clear();
        lastSpawn.clear();
        bars.forEach(ServerBossEvent::removeAllPlayers);
    }

    private void unlockMovement() {
        for (UUID member : getMapTeams().getJoinedUUID()) WarmupMovementLockService.unlock(online(member));
    }

    @Override public void syncToClient() {
        if (recoveryBlocked()) return;
        if (getServerLevel().getGameTime() % ControlRules.TICKS_PER_SECOND == 0) syncRoomState();
        if (!isStart || round == null) return;
        int remaining = (round.ticks() + 19) / 20;
        String time = String.format(java.util.Locale.ROOT, "%d:%02d", remaining / 60, remaining % 60);
        Component state = countdownTicks > 0 ? Component.translatable("hud.cdp_control.preparing")
                : breakTicks > 0 ? Component.translatable("hud.cdp_control.intermission", (breakTicks + 19) / 20)
                : round.paused() ? Component.translatable("hud.cdp_control.paused", time) : Component.literal(time);
        clock.setName(Component.translatable("hud.cdp_control.clock", roundNumber, state,
                teamName(attackTeam), round.respawns(attackTeam), teamName(1 - attackTeam),
                round.respawns(1 - attackTeam)));
        clock.setProgress((float) round.ticks() / (ControlRules.ROUND_TICKS + ControlRules.BONUS_TICKS));
        showSite(siteA, "A", round.a());
        showSite(siteB, "B", round.b());
    }

    private void showSite(ServerBossEvent bar, String name, ControlRules.Site site) {
        Component state = Component.translatable("hud.cdp_control." + site.status().name().toLowerCase(java.util.Locale.ROOT));
        bar.setName(Component.translatable("hud.cdp_control.site", name, state, site.segments(), 3));
        bar.setProgress((float) site.progress() / ControlRules.FULL_CAPTURE);
        bar.setColor(switch (site.status()) {
            case CAPTURED, CAPTURING -> attackTeam == 0 ? BossEvent.BossBarColor.RED : BossEvent.BossBarColor.BLUE;
            case DEFENDING -> attackTeam == 0 ? BossEvent.BossBarColor.BLUE : BossEvent.BossBarColor.RED;
            default -> BossEvent.BossBarColor.YELLOW;
        });
    }

    private void markSite(AreaData area, ControlRules.Site site) {
        if (site.captured()) return;
        AABB box = area.getBlockInclusiveAABB();
        for (int i = 0; i <= 8; i++) {
            double x = box.minX + (box.maxX - box.minX) * i / 8;
            double z = box.minZ + (box.maxZ - box.minZ) * i / 8;
            double y = box.minY + 0.15;
            getServerLevel().sendParticles(ParticleTypes.END_ROD, x, y, box.minZ, 1, 0, 0, 0, 0);
            getServerLevel().sendParticles(ParticleTypes.END_ROD, x, y, box.maxZ, 1, 0, 0, 0, 0);
            getServerLevel().sendParticles(ParticleTypes.END_ROD, box.minX, y, z, 1, 0, 0, 0, 0);
            getServerLevel().sendParticles(ParticleTypes.END_ROD, box.maxX, y, z, 1, 0, 0, 0, 0);
        }
    }

    @Override public void requestRosterResync(ServerPlayer player) {
        if (checkGameHasPlayer(player) || checkSpecHasPlayer(player)) {
            ModNetworkChannel.sendToPlayer(new TeamPlayerListPacket(id.encode(), rosterVersion, roster()), player);
            if (isStart) objectives().send(player);
        }
    }

    private ControlObjectives objectives() {
        return new ControlObjectives(id.encode(), getServerLevel().dimension().location(),
                layout.area(ControlMode.SITE_A), layout.area(ControlMode.SITE_B), getMapArea());
    }

    @Override public void requestRosterPreview(ServerPlayer player) {
        ModNetworkChannel.sendToPlayer(new RoomPreviewRosterPacket(id.encode(), rosterVersion, roster()), player);
    }

    private void rosterChanged() {
        rosterVersion++;
        CodTdmRoomManager.getInstance().markRoomListDirty();
        Map<String, List<PlayerInfo>> data = roster();
        TeamPlayerListPacket packet = new TeamPlayerListPacket(id.encode(), rosterVersion, data);
        for (UUID member : getMapTeams().getJoinedPlayersWithSpec()) {
            ServerPlayer player = online(member);
            if (player != null) ModNetworkChannel.sendToPlayer(packet, player);
        }
        syncRoomState();
    }

    private void syncRoomState() {
        List<UUID> members = getMapTeams().getJoinedPlayersWithSpec();
        if (members.isEmpty()) return;
        var phase = new GamePhasePacket(phaseName(), getRemainingTimeTicks());
        var score = new ScoreUpdatePacket(getTeamScoresSnapshot(), getRemainingTimeTicks());
        // Re-send after the phase so a delayed room or dimension change can recover on the next sync.
        ControlObjectives objectives = isStart && round != null ? objectives() : null;
        for (UUID member : members) {
            ServerPlayer player = online(member);
            if (player != null) {
                ModNetworkChannel.sendToPlayer(phase, player);
                ModNetworkChannel.sendToPlayer(score, player);
                if (objectives != null) objectives.send(player);
            }
        }
    }

    private Map<String, List<PlayerInfo>> roster() {
        Map<String, List<PlayerInfo>> result = new LinkedHashMap<>();
        for (BaseTeam team : teams) {
            result.put(team.name, team.getPlayerList().stream().map(this::online).filter(java.util.Objects::nonNull)
                    .map(player -> new PlayerInfo(player.getUUID(), player.getGameProfile().getName(),
                            ready.contains(player.getUUID()), kills.getOrDefault(player.getUUID(), 0),
                            deaths.getOrDefault(player.getUUID(), 0), maxStreaks.getOrDefault(player.getUUID(), 0),
                            !isStart || alive.contains(player.getUUID()), false, player.latency)).toList());
        }
        return result;
    }

    private Component teamName(int team) { return Component.translatable(ControlMode.TEAMS.get(team).displayNameKey()); }
    private RoomTerminationService termination() { return RoomTerminationService.get(getServerLevel().getServer()); }
    ServerPlayer online(UUID id) { return getServerLevel().getServer().getPlayerList().getPlayer(id); }
    void broadcast(Component message) {
        for (UUID member : getMapTeams().getJoinedPlayersWithSpec()) {
            ServerPlayer player = online(member);
            if (player != null) player.sendSystemMessage(message);
        }
    }
}
