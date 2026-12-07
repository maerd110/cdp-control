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
import java.util.List;
import java.util.UUID;

record ControlMatchResult(String mapName, int winner, boolean forfeit, int redWins, int blueWins,
                          List<Player> redPlayers, List<Player> bluePlayers) {
    private static final String PROTOCOL = "1";
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            new ResourceLocation(CdpControl.ID, "match_result"), () -> PROTOCOL, PROTOCOL::equals, PROTOCOL::equals);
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
        // Append streaks after both original rosters so existing clients retain the same layout.
        redPlayers.forEach(player -> buffer.writeVarInt(player.maxKillStreak()));
        bluePlayers.forEach(player -> buffer.writeVarInt(player.maxKillStreak()));
    }

    static ControlMatchResult decode(FriendlyByteBuf buffer) {
        String mapName = buffer.readUtf();
        int winner = buffer.readBoolean() ? 1 : 0;
        boolean forfeit = buffer.readBoolean();
        int redWins = buffer.readVarInt();
        int blueWins = buffer.readVarInt();
        List<Player> red = readPlayers(buffer);
        List<Player> blue = readPlayers(buffer);
        if (buffer.isReadable()) {
            red = readStreaks(buffer, red);
            blue = readStreaks(buffer, blue);
        }
        return new ControlMatchResult(mapName, winner, forfeit, redWins, blueWins,
                List.copyOf(red), List.copyOf(blue));
    }

    private static List<Player> readPlayers(FriendlyByteBuf buffer) {
        int count = buffer.readVarInt();
        if (count < 0 || count > ControlRules.TEAM_LIMIT) throw new IllegalArgumentException("Invalid Control roster size");
        List<Player> players = new ArrayList<>(count);
        for (int i = 0; i < count; i++) players.add(Player.decode(buffer));
        return players;
    }

    private static List<Player> readStreaks(FriendlyByteBuf buffer, List<Player> players) {
        return players.stream().map(player -> new Player(player.id(), player.name(), player.kills(),
                player.deaths(), buffer.readVarInt())).toList();
    }

    record Player(UUID id, String name, int kills, int deaths, int maxKillStreak) {
        static Player from(PlayerInfo player) {
            return new Player(player.uuid(), player.name(), player.kills(), player.deaths(), player.maxKillStreak());
        }

        private void encode(FriendlyByteBuf buffer) {
            buffer.writeUUID(id);
            buffer.writeUtf(name);
            buffer.writeVarInt(kills);
            buffer.writeVarInt(deaths);
        }

        private static Player decode(FriendlyByteBuf buffer) {
            return new Player(buffer.readUUID(), buffer.readUtf(), buffer.readVarInt(), buffer.readVarInt(), 0);
        }
    }
}
