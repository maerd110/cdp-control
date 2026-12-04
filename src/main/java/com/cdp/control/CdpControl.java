package com.cdp.control;

import com.cdp.codpattern.app.match.ModeModules;
import com.cdp.codpattern.app.match.model.JoinRoomRequest;
import com.cdp.codpattern.compat.fpsmatch.map.FpsMatchMapRegistry;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.phasetranscrystal.fpsmatch.common.item.FPSMCreativeModeTabRegister;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

import java.util.Optional;

@Mod(CdpControl.ID)
public final class CdpControl {
    public static final String ID = "cdp_control";
    private static final DeferredRegister<Item> ITEMS = DeferredRegister.create(ForgeRegistries.ITEMS, ID);
    private static final RegistryObject<Item> TOOL =
            ITEMS.register("deployment_tool", ControlDeploymentTool::new);

    public CdpControl() {
        ModeModules.contribute(ControlMode.INSTANCE);
        ControlDeploymentNetwork.register();
        ControlMatchResult.register();
        ControlObjectives.register();
        IEventBus modBus = FMLJavaModLoadingContext.get().getModEventBus();
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ControlHud.register(modBus));
        ITEMS.register(modBus);
        modBus.<net.minecraftforge.event.BuildCreativeModeTabContentsEvent>addListener(event -> {
            if (FPSMCreativeModeTabRegister.CODPATTERN_TOOLS_AND_ITEMS_KEY.equals(event.getTabKey())) {
                event.accept(TOOL.get());
            }
        });
        MinecraftForge.EVENT_BUS.addListener(ControlStorage::register);
        MinecraftForge.EVENT_BUS.addListener(CdpControl::commands);
    }

    private static void commands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("cdpcontrol")
                .then(Commands.literal("deploy").requires(source -> source.hasPermission(2)).executes(context -> {
                    ServerPlayer player = context.getSource().getPlayerOrException();
                    ItemStack stack = new ItemStack(TOOL.get());
                    if (!player.getInventory().add(stack)) player.drop(stack, false);
                    return 1;
                }))
                .then(Commands.literal("join").then(Commands.argument("map", StringArgumentType.string())
                        .executes(context -> join(context.getSource(), StringArgumentType.getString(context, "map"),
                                JoinRoomRequest.autoTeam()))
                        .then(Commands.literal("red").executes(context -> join(context.getSource(),
                                StringArgumentType.getString(context, "map"), JoinRoomRequest.team(ControlMode.RED))))
                        .then(Commands.literal("blue").executes(context -> join(context.getSource(),
                                StringArgumentType.getString(context, "map"), JoinRoomRequest.team(ControlMode.BLUE))))))
                .then(Commands.literal("ready").executes(context -> {
                    ServerPlayer player = context.getSource().getPlayerOrException();
                    return roomOf(player).filter(room -> room.setPlayerReady(player, true)).isPresent() ? 1
                            : failed(context.getSource(), "message.cdp_control.not_in_waiting_room");
                }))
                .then(Commands.literal("leave").executes(context -> {
                    ServerPlayer player = context.getSource().getPlayerOrException();
                    Optional<ControlMap> room = roomOf(player);
                    if (room.isEmpty()) return failed(context.getSource(), "message.cdp_control.room_missing");
                    room.get().leave(player);
                    return 1;
                }))
                .then(Commands.literal("start").requires(source -> source.hasPermission(2))
                        .then(Commands.argument("map", StringArgumentType.greedyString()).executes(context -> {
                            CommandSourceStack source = context.getSource();
                            Optional<ControlMap> map = map(StringArgumentType.getString(context, "map"));
                            if (map.isEmpty()) return failed(source, "message.cdp_control.room_missing");
                            String error = map.get().startError();
                            if (!error.isEmpty()) return failed(source, error);
                            map.get().startGame();
                            return map.get().isStarted() ? 1 : 0;
                        }))));
    }

    private static int join(CommandSourceStack source, String name, JoinRoomRequest request)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        Optional<ControlMap> room = map(name);
        if (room.isEmpty()) return failed(source, "message.cdp_control.room_missing");
        var result = room.get().roomHandle().lifecyclePort().join(source.getPlayerOrException(), request);
        if (!result.success()) return failed(source, result.message());
        source.sendSuccess(() -> Component.translatable("message.cdp_control.joined", name), false);
        return 1;
    }

    static Optional<ControlMap> map(String name) {
        return FpsMatchMapRegistry.findByName(ControlMode.TYPE, name)
                .filter(ControlMap.class::isInstance).map(ControlMap.class::cast);
    }

    private static Optional<ControlMap> roomOf(ServerPlayer player) {
        return FPSMCore.getInstance().getMapByPlayerWithSpec(player)
                .filter(ControlMap.class::isInstance).map(ControlMap.class::cast);
    }

    private static int failed(CommandSourceStack source, String key) {
        source.sendFailure(Component.translatable(key));
        return 0;
    }
}
