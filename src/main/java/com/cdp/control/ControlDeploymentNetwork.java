package com.cdp.control;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;
import java.util.List;

final class ControlDeploymentNetwork {
    private static final String PROTOCOL = "2";
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            new ResourceLocation(CdpControl.ID, "deployment"), () -> PROTOCOL, PROTOCOL::equals, PROTOCOL::equals);

    private ControlDeploymentNetwork() {}

    static void register() {
        CHANNEL.messageBuilder(Request.class, 0, NetworkDirection.PLAY_TO_SERVER)
                .encoder(Request::encode).decoder(Request::decode)
                .consumerMainThread((request, context) -> ControlDeploymentTool.handle(context.get().getSender(), request))
                .add();
        CHANNEL.messageBuilder(View.class, 1, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(View::encode).decoder(View::decode)
                .consumerMainThread((view, context) ->
                        DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ControlDeploymentScreen.open(view)))
                .add();
    }

    static void send(ServerPlayer player, View view) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), view);
    }

    static void submit(Request request) { CHANNEL.sendToServer(request); }

    record Request(ControlDeploymentTool.Action action, ControlDeploymentTool.Layer layer, String mapName, BlockPos point) {
        Request(ControlDeploymentTool.Action action, ControlDeploymentTool.Layer layer, String mapName) {
            this(action, layer, mapName, null);
        }

        void encode(FriendlyByteBuf buffer) {
            buffer.writeEnum(action);
            buffer.writeEnum(layer);
            buffer.writeUtf(mapName, 100);
            writePosition(buffer, point);
        }

        static Request decode(FriendlyByteBuf buffer) {
            return new Request(buffer.readEnum(ControlDeploymentTool.Action.class),
                    buffer.readEnum(ControlDeploymentTool.Layer.class), buffer.readUtf(100), readPosition(buffer));
        }
    }

    record View(String mapName, ControlDeploymentTool.Layer layer, BlockPos first, BlockPos second,
                List<BlockPos> spawns, Component exit, Component summary, Component status) {
        void encode(FriendlyByteBuf buffer) {
            buffer.writeUtf(mapName, 100);
            buffer.writeEnum(layer);
            writePosition(buffer, first);
            writePosition(buffer, second);
            buffer.writeCollection(spawns, FriendlyByteBuf::writeBlockPos);
            buffer.writeComponent(exit);
            buffer.writeComponent(summary);
            buffer.writeComponent(status);
        }

        static View decode(FriendlyByteBuf buffer) {
            return new View(buffer.readUtf(100), buffer.readEnum(ControlDeploymentTool.Layer.class),
                    readPosition(buffer), readPosition(buffer), buffer.readList(FriendlyByteBuf::readBlockPos),
                    buffer.readComponent(), buffer.readComponent(), buffer.readComponent());
        }
    }

    private static void writePosition(FriendlyByteBuf buffer, BlockPos pos) {
        buffer.writeBoolean(pos != null);
        if (pos != null) buffer.writeBlockPos(pos);
    }

    private static BlockPos readPosition(FriendlyByteBuf buffer) {
        return buffer.readBoolean() ? buffer.readBlockPos() : null;
    }
}
