package com.cdp.control;

import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

record ControlObjectives(String room, ResourceLocation dimension, AreaData a, AreaData b, AreaData mapArea) {
    private static final String PROTOCOL = "1";
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            new ResourceLocation(CdpControl.ID, "objectives"), () -> PROTOCOL, PROTOCOL::equals, PROTOCOL::equals);

    static void register() {
        CHANNEL.messageBuilder(ControlObjectives.class, 0, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(ControlObjectives::encode).decoder(ControlObjectives::decode)
                .consumerMainThread((objectives, context) ->
                        DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ControlObjectiveMarkers.update(objectives)))
                .add();
    }

    void send(ServerPlayer player) { CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), this); }

    private void encode(FriendlyByteBuf buffer) {
        buffer.writeUtf(room);
        buffer.writeResourceLocation(dimension);
        buffer.writeBlockPos(a.pos1());
        buffer.writeBlockPos(a.pos2());
        buffer.writeBlockPos(b.pos1());
        buffer.writeBlockPos(b.pos2());
        // Keep the original protocol-1 prefix for clients that only render the world markers.
        if (mapArea != null) {
            buffer.writeBlockPos(mapArea.pos1());
            buffer.writeBlockPos(mapArea.pos2());
        }
    }

    static ControlObjectives decode(FriendlyByteBuf buffer) {
        return new ControlObjectives(buffer.readUtf(), buffer.readResourceLocation(),
                new AreaData(buffer.readBlockPos(), buffer.readBlockPos()),
                new AreaData(buffer.readBlockPos(), buffer.readBlockPos()),
                buffer.isReadable() ? new AreaData(buffer.readBlockPos(), buffer.readBlockPos()) : null);
    }
}
