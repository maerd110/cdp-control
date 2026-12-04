package com.cdp.control;

import com.cdp.codpattern.adapter.forge.network.ModNetworkChannel;
import com.cdp.codpattern.app.match.port.VoteControlPort;
import com.cdp.codpattern.app.match.runtime.vote.RoomVoteEngine;
import com.cdp.codpattern.app.match.runtime.vote.RoomVoteEngine.FailureReason;
import com.cdp.codpattern.app.match.runtime.vote.RoomVoteEngine.StartDecision;
import com.cdp.codpattern.network.match.VoteDialogPacket;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;

final class ControlVotes implements VoteControlPort {
    private enum Kind { START, END }
    private final ControlMap map;
    private final RoomVoteEngine<Kind> engine;

    ControlVotes(ControlMap map) {
        this.map = map;
        engine = new RoomVoteEngine<>(new Policy(), new Listener());
    }

    @Override public boolean initiateStartVote(UUID initiator) { return engine.initiate(Kind.START, initiator); }
    @Override public boolean initiateEndVote(UUID initiator) { return engine.initiate(Kind.END, initiator); }
    @Override public boolean submitVoteResponse(UUID playerId, long voteId, boolean accepted) {
        return engine.submit(playerId, voteId, accepted);
    }
    void tick() { engine.tick(); }
    void clear() { engine.clear(); }
    void memberLeft(UUID id) { engine.memberDeparted(id); }
    boolean active() { return engine.activeSnapshot().isPresent(); }

    private final class Policy implements RoomVoteEngine.Policy<Kind> {
        @Override public StartDecision prepareStart(Kind kind, UUID initiator, boolean voteActive) {
            ServerPlayer player = map.online(initiator);
            if (player == null) return StartDecision.rejected(FailureReason.INITIATOR_MISSING);
            var members = map.getMapTeams().getJoinedUUID();
            if (!members.contains(initiator)) return StartDecision.rejected(FailureReason.INITIATOR_NOT_MEMBER);
            if (voteActive) return StartDecision.rejected(FailureReason.VOTE_IN_PROGRESS);
            if (map.recoveryBlocked()) return StartDecision.rejected(FailureReason.NOT_WAITING);
            if (kind == Kind.START) {
                String error = map.startError();
                if (!error.isEmpty()) {
                    player.sendSystemMessage(Component.translatable(error));
                    return StartDecision.rejected(FailureReason.NOT_WAITING);
                }
                if (!map.everyoneReady()) return StartDecision.rejected(FailureReason.PLAYERS_NOT_READY);
            } else if (!map.isStarted()) {
                return StartDecision.rejected(FailureReason.NOT_PLAYING);
            }
            return StartDecision.accepted(members);
        }

        @Override public int requiredVotes(Kind kind, int memberCount) {
            return RoomVoteEngine.ceilClampedThreshold(memberCount, kind == Kind.START ? 60 : 75);
        }
        @Override public int timeoutTicks(Kind kind) { return 15 * ControlRules.TICKS_PER_SECOND; }
        @Override public RoomVoteEngine.MemberDeparturePolicy memberDeparturePolicy(Kind kind) {
            return RoomVoteEngine.MemberDeparturePolicy.FAIL_ACTIVE_VOTE;
        }
        @Override public Optional<FailureReason> activeFailure(Kind kind, Set<UUID> currentMembers) {
            if (map.recoveryBlocked() || kind == Kind.START && !map.isWaitingPhase()) {
                return Optional.of(FailureReason.NOT_WAITING);
            }
            if (kind == Kind.END && !map.isStarted()) return Optional.of(FailureReason.NOT_PLAYING);
            return Optional.empty();
        }
    }

    private final class Listener implements RoomVoteEngine.Listener<Kind> {
        @Override public void onStartRejected(Kind kind, UUID initiator, FailureReason reason) {
            if (reason == FailureReason.VOTE_IN_PROGRESS) notify(initiator, "message.codpattern.game.vote_in_progress");
            if (reason == FailureReason.PLAYERS_NOT_READY) notify(initiator, "message.codpattern.vote.players_not_ready");
            if (reason == FailureReason.NOT_PLAYING) notify(initiator, "message.codpattern.game.not_started");
        }

        @Override public void onStarted(RoomVoteEngine.Snapshot<Kind> vote) {
            String initiator = map.online(vote.initiator()).getGameProfile().getName();
            var packet = new VoteDialogPacket(map.mapName(), vote.voteId(), vote.kind().name(), initiator,
                    vote.requiredVotes(), vote.totalMembers());
            map.broadcast(Component.translatable(vote.kind() == Kind.START
                    ? "message.codpattern.game.vote_initiated_start" : "message.codpattern.game.vote_initiated_end", initiator));
            for (UUID id : vote.members()) {
                ServerPlayer player = map.online(id);
                if (player != null) ModNetworkChannel.sendToPlayer(packet, player);
            }
        }

        @Override public void onPassed(RoomVoteEngine.Snapshot<Kind> vote) {
            if (vote.kind() == Kind.START) {
                map.startGame();
                if (map.isStarted()) map.broadcast(Component.translatable("message.codpattern.game.vote_passed"));
            } else {
                map.broadcast(Component.translatable("message.codpattern.game.vote_passed_end"));
                map.resetGame();
            }
        }

        @Override public void onFailed(RoomVoteEngine.Snapshot<Kind> vote, FailureReason reason) {
            String key = switch (reason) {
                case MEMBER_LEFT -> "message.cdp_control.vote_member_left";
                case TIMEOUT -> vote.kind() == Kind.START
                        ? "message.codpattern.game.vote_timeout_start" : "message.codpattern.game.vote_timeout_end";
                default -> vote.kind() == Kind.START
                        ? "message.codpattern.game.vote_failed" : "message.codpattern.game.vote_failed_end";
            };
            map.broadcast(Component.translatable(key));
        }

        @Override public void onResponseRejected(UUID id, long voteId, FailureReason reason) {
            if (reason == FailureReason.STALE_VOTE) notify(id, "message.codpattern.game.vote_expired");
            if (reason == FailureReason.ALREADY_VOTED) notify(id, "message.codpattern.game.already_voted");
        }

        private void notify(UUID id, String key) {
            ServerPlayer player = map.online(id);
            if (player != null) player.sendSystemMessage(Component.translatable(key));
        }
    }
}
