package com.cdp.control;

import com.cdp.codpattern.fpsmatch.room.PlayerInfo;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

record ControlMatchResult(String mapName, int winner, boolean forfeit, int redWins, int blueWins,
                          List<Player> redPlayers, List<Player> bluePlayers) {
    private static final String PROTOCOL = "1";
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            new ResourceLocation(CdpControl.ID, "match_result"), () -> PROTOCOL, PROTOCOL::equals, PROTOCOL::equals);
    private static final Comparator<Player> RANKING = Comparator.comparingDouble(Player::ratio).reversed()
            .thenComparing(Comparator.comparingInt(Player::kills).reversed())
            .thenComparingInt(Player::deaths)
            .thenComparing(Player::name, String.CASE_INSENSITIVE_ORDER)
            .thenComparing(Player::id);

    ControlMatchResult {
        redPlayers = redPlayers.stream().sorted(RANKING).toList();
        bluePlayers = bluePlayers.stream().sorted(RANKING).toList();
    }

    static void register() {
        CHANNEL.messageBuilder(ControlMatchResult.class, 0, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(ControlMatchResult::encode).decoder(ControlMatchResult::decode)
                .consumerMainThread((result, context) ->
                        DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ControlMatchResultScreen.show(result)))
                .add();
    }

    void send(ServerPlayer player) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), this);
    }

    List<Player> players(int team) { return team == 0 ? redPlayers : bluePlayers; }

    int wins(int team) { return team == 0 ? redWins : blueWins; }

    int teamOf(UUID playerId) {
        if (redPlayers.stream().anyMatch(player -> player.id().equals(playerId))) return 0;
        if (bluePlayers.stream().anyMatch(player -> player.id().equals(playerId))) return 1;
        return -1;
    }

    void encode(FriendlyByteBuf buffer) {
        buffer.writeUtf(mapName);
        buffer.writeBoolean(winner == 1);
        buffer.writeBoolean(forfeit);
        buffer.writeVarInt(redWins);
        buffer.writeVarInt(blueWins);
        buffer.writeCollection(redPlayers, (buf, player) -> player.encode(buf));
        buffer.writeCollection(bluePlayers, (buf, player) -> player.encode(buf));
    }

    static ControlMatchResult decode(FriendlyByteBuf buffer) {
        return new ControlMatchResult(buffer.readUtf(), buffer.readBoolean() ? 1 : 0, buffer.readBoolean(),
                buffer.readVarInt(), buffer.readVarInt(), readPlayers(buffer), readPlayers(buffer));
    }

    private static List<Player> readPlayers(FriendlyByteBuf buffer) {
        int count = buffer.readVarInt();
        if (count < 0 || count > ControlRules.TEAM_LIMIT) throw new IllegalArgumentException("Invalid Control roster size");
        List<Player> players = new ArrayList<>(count);
        for (int i = 0; i < count; i++) players.add(Player.decode(buffer));
        return players;
    }

    record Player(UUID id, String name, int kills, int deaths) {
        static Player from(PlayerInfo player) {
            return new Player(player.uuid(), player.name(), player.kills(), player.deaths());
        }

        double ratio() { return (double) kills / Math.max(1, deaths); }

        private void encode(FriendlyByteBuf buffer) {
            buffer.writeUUID(id);
            buffer.writeUtf(name);
            buffer.writeVarInt(kills);
            buffer.writeVarInt(deaths);
        }

        private static Player decode(FriendlyByteBuf buffer) {
            return new Player(buffer.readUUID(), buffer.readUtf(), buffer.readVarInt(), buffer.readVarInt());
        }
    }
}
