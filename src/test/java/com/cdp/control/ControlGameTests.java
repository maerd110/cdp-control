package com.cdp.control;

import com.cdp.codpattern.app.match.GameModeRegistry;
import com.cdp.codpattern.app.match.model.ModeCapability;
import com.cdp.codpattern.app.match.persistence.MapDefinitionCodec;
import com.cdp.codpattern.app.match.runtime.tool.ModeHeldToolPreviewContributors;
import com.cdp.codpattern.app.match.service.ModeRoomInteractionService;
import com.cdp.codpattern.config.backpack.BackpackConfigRepository;
import com.cdp.codpattern.config.path.ConfigPath;
import com.cdp.codpattern.config.storage.ServerMapStorage;
import com.cdp.codpattern.config.tdm.CodTdmConfig;
import com.mojang.authlib.GameProfile;
import com.phasetranscrystal.fpsmatch.common.item.MapCreatorToolModes;
import com.phasetranscrystal.fpsmatch.common.item.tool.ToolInteractionAction;
import com.phasetranscrystal.fpsmatch.common.item.tool.ToolInteractionHit;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundCustomPayloadPacket;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import net.minecraftforge.registries.ForgeRegistries;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@GameTestHolder(CdpControl.ID)
@PrefixGameTestTemplate(false)
public final class ControlGameTests {
    @GameTest(template = "control_empty", timeoutTicks = 200)
    public static void deploymentSavesAnIndependentControlRoom(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var commands = server.getCommands().getDispatcher().getRoot().getChild("cdpcontrol");
        helper.assertTrue(commands.getChild("deploy") != null, "addon deploy command is registered");
        helper.assertTrue(GameModeRegistry.findDefinition(ControlMode.TYPE).isPresent(), "Control is registered as a mode");
        var mode = GameModeRegistry.findDefinition(ControlMode.TYPE).orElseThrow();
        helper.assertTrue(mode.hasCapability(ModeCapability.START_VOTE) && mode.hasCapability(ModeCapability.END_VOTE),
                "room UI exposes the start and end vote buttons");
        helper.assertTrue(!MapCreatorToolModes.availableTypes().contains(ControlMode.TYPE), "main creator excludes Control");
        var item = ForgeRegistries.ITEMS.getValue(new ResourceLocation(CdpControl.ID, "deployment_tool"));
        helper.assertTrue(item instanceof ControlDeploymentTool, "standalone inventory item is registered");
        var tool = (ControlDeploymentTool) item;

        var out = new ArrayList<Packet<?>>();
        ServerPlayer admin = player(helper, true, out);
        var stack = new ItemStack(tool);
        admin.setItemInHand(InteractionHand.MAIN_HAND, stack);
        tool.handleWorldInteraction(admin, stack, ToolInteractionAction.CTRL_RIGHT_CLICK, null);
        helper.assertTrue(out.stream().anyMatch(ClientboundCustomPayloadPacket.class::isInstance), "item opens the addon panel");

        String mapName = "control-test-" + UUID.randomUUID().toString().substring(0, 8);
        var origin = helper.absolutePos(new BlockPos(0, 5, 0));
        var bounds = ControlDeploymentTool.Layer.BOUNDS;
        send(admin, origin, bounds, ControlDeploymentTool.Action.SELECT, mapName);
        BlockPos end = origin.offset(15, 5, 15);
        click(admin, tool, origin, ToolInteractionAction.LEFT_CLICK_BLOCK);
        out.clear();
        ModeHeldToolPreviewContributors.route(admin, stack, true);
        helper.assertTrue(previewKeys(out).contains(ControlDeploymentPreview.PREFIX + "first"),
                "left click displays the first selected block");
        click(admin, tool, end, ToolInteractionAction.RIGHT_CLICK_BLOCK);
        out.clear();
        ModeHeldToolPreviewContributors.route(admin, stack, true);
        helper.assertTrue(previewKeys(out).containsAll(List.of(ControlDeploymentPreview.PREFIX + "second",
                ControlDeploymentPreview.PREFIX + "draft")), "right click displays second corner and complete draft");
        tool.handleWorldInteraction(admin, stack, ToolInteractionAction.CTRL_RIGHT_CLICK, null);
        var draftView = lastView(out);
        helper.assertTrue(origin.equals(draftView.first()) && end.equals(draftView.second()),
                "panel reads both clicked blocks in the correct order");
        var noOp = player(helper, false, new ArrayList<>());
        noOp.setItemInHand(InteractionHand.MAIN_HAND, stack.copy());
        send(noOp, origin, bounds, ControlDeploymentTool.Action.APPLY, mapName);
        helper.assertTrue(CdpControl.map(mapName).isEmpty(), "non-operator cannot apply a deployment");

        send(admin, origin, bounds, ControlDeploymentTool.Action.APPLY, mapName);
        ControlMap map = CdpControl.map(mapName).orElseThrow();
        helper.assertTrue(map.getMapArea().pos1().equals(origin) && map.getMapArea().pos2().equals(end),
                "saved map uses the selected blocks");
        var attack = origin.offset(1, 1, 1);
        var defense = origin.offset(14, 1, 14);
        levelSpawn(helper, attack);
        levelSpawn(helper, defense);
        send(admin, attack, ControlDeploymentTool.Layer.ATTACK, ControlDeploymentTool.Action.APPLY, mapName);
        var extra = origin.offset(2, 1, 2);
        levelSpawn(helper, extra);
        send(admin, extra, ControlDeploymentTool.Layer.ATTACK, ControlDeploymentTool.Action.APPLY, mapName);
        helper.assertTrue(lastView(out).spawns().equals(List.of(attack, extra)), "both attack coordinates appear in the panel");
        move(admin, origin);
        ControlDeploymentTool.handle(admin, new ControlDeploymentNetwork.Request(ControlDeploymentTool.Action.REMOVE,
                ControlDeploymentTool.Layer.ATTACK, mapName, extra));
        helper.assertTrue(lastView(out).spawns().equals(List.of(attack)), "selected coordinate can be deleted from elsewhere");
        send(admin, defense, ControlDeploymentTool.Layer.DEFENSE, ControlDeploymentTool.Action.APPLY, mapName);
        zone(admin, origin.offset(3, 1, 3), ControlDeploymentTool.Layer.A, mapName);
        zone(admin, origin.offset(3, 1, 3), ControlDeploymentTool.Layer.B, mapName);
        helper.assertTrue(map.layout().area(ControlMode.SITE_B) == null, "overlapping sites are rejected");
        zone(admin, origin.offset(10, 1, 10), ControlDeploymentTool.Layer.B, mapName);
        helper.assertTrue(map.layout().ready(), "two safe spawn sets and two separate sites are saved");
        helper.assertTrue(map.getMaxPlayerCapacity() == 12 && map.startError().equals("message.cdp_control.two_teams"),
                "six per side and both teams needed at start");
        send(admin, origin.offset(-4, 1, -4), ControlDeploymentTool.Layer.EXIT, ControlDeploymentTool.Action.APPLY, mapName);
        out.clear();
        ModeHeldToolPreviewContributors.route(admin, stack, true);
        helper.assertTrue(previewKeys(out).containsAll(List.of("bounds", "a", "b", "attack0", "defense0", "exit")
                .stream().map(id -> ControlDeploymentPreview.PREFIX + id).toList()), "all saved parts have world highlights");
        out.clear();
        ModeHeldToolPreviewContributors.route(admin, ItemStack.EMPTY, true);
        helper.assertTrue(previewKeys(out).equals(List.of(ControlDeploymentPreview.PREFIX)), "putting the tool away clears its highlights");

        var storedPath = ServerMapStorage.get(server).paths().map("control", mapName);
        helper.assertTrue(Files.isDirectory(storedPath), "dedicated per-world map directory exists");
        var json = ControlStorage.INSTANCE.captureDefinition(map);
        var decoded = MapDefinitionCodec.decode(ControlStorage.Definition.CODEC, json);
        helper.assertTrue(decoded.a().isPresent() && decoded.b().isPresent()
                && decoded.attackSpawns().size() == 1 && decoded.defenseSpawns().size() == 1
                && decoded.exit().isPresent(), "map definition round-trips");
        match(helper, map, attack, defense);
        FPSMCore.getInstance().unregisterMap(map);
        ControlStorage.INSTANCE.delete(mapName, FPSMCore.getInstance().getFPSMDataManager());
        ControlStorage.INSTANCE.retire(map);
        helper.succeed();
    }

    private static List<String> previewKeys(List<Packet<?>> packets) {
        return packets.stream().filter(ClientboundCustomPayloadPacket.class::isInstance)
                .map(ClientboundCustomPayloadPacket.class::cast).map(packet -> {
                    var data = new FriendlyByteBuf(packet.getData().duplicate());
                    data.readVarInt();
                    return data.readUtf();
                }).toList();
    }

    private static ControlDeploymentNetwork.View lastView(List<Packet<?>> packets) {
        var packet = (ClientboundCustomPayloadPacket) packets.get(packets.size() - 1);
        var data = new FriendlyByteBuf(packet.getData().duplicate());
        data.readVarInt();
        return ControlDeploymentNetwork.View.decode(data);
    }

    private static void click(ServerPlayer admin, ControlDeploymentTool tool, BlockPos target, ToolInteractionAction action) {
        move(admin, target.north());
        tool.handleWorldInteraction(admin, admin.getMainHandItem(), action, ToolInteractionHit.fromClicked(target, Direction.NORTH));
    }

    private static void levelSpawn(GameTestHelper helper, BlockPos pos) {
        var level = helper.getLevel();
        level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(pos.above(), Blocks.AIR.defaultBlockState());
    }

    private static void match(GameTestHelper helper, ControlMap map, BlockPos attackSpawn, BlockPos defenseSpawn) {
        var redPackets = new ArrayList<Packet<?>>();
        ServerPlayer red = player(helper, false, redPackets);
        ServerPlayer blue = player(helper, false, new ArrayList<>());
        Map<UUID, ServerPlayer> online = mockOnlinePlayers(red.server.getPlayerList());
        online.put(red.getUUID(), red);
        online.put(blue.getUUID(), blue);
        try {
            red.getInventory().setItem(8, new ItemStack(Items.DIAMOND));
            red.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
            blue.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.TORCH));
            var backpackPath = ConfigPath.SERVERBACKPACK.getPath(red.server);
            BackpackConfigRepository.loadOrCreatePlayer(red.getStringUUID(), backpackPath).setSelectedBackpack(2);
            BackpackConfigRepository.save();
            map.join("kortac", red);
            helper.assertTrue(ModeRoomInteractionService.setReadyState(red, true)
                    .equals(Component.translatable("message.codpattern.room.ready")),
                    "room ready button works with carried items even before the other team joins");
            helper.assertTrue(map.startError().equals("message.cdp_control.two_teams"),
                    "both teams are required to start independently of ready state");
            map.join("specgru", blue);
            var left = ModeRoomInteractionService.leaveRoom(blue);
            helper.assertTrue(left.success() && !map.checkGameHasPlayer(blue) && map.teamPlayerCountsSnapshot().get("blue") == 0,
                    "the room leave action removes the member and updates the team count");
            map.join("specgru", blue);
            helper.assertTrue(map.startError().isEmpty(), "both eligible players can start the match");
            var votes = map.roomHandle().votePort().orElseThrow();
            helper.assertTrue(!votes.initiateStartVote(red.getUUID()), "start vote requires ready players");
            helper.assertTrue(map.setPlayerReady(blue, true), "ready is independent of offhand items");
            map.tick();
            helper.assertTrue(!map.isStarted(), "ready players wait for the start vote");
            ModeRoomInteractionService.initiateStartVote(red);
            ModeRoomInteractionService.submitVoteResponse(red, 1, true);
            helper.assertTrue(!map.isStarted(), "one of two votes is below the threshold");
            helper.assertTrue(red.getInventory().getItem(8).is(Items.DIAMOND)
                    && red.getItemBySlot(EquipmentSlot.HEAD).is(Items.IRON_HELMET)
                    && blue.getOffhandItem().is(Items.TORCH), "personal items stay in the waiting room and during voting");
            ModeRoomInteractionService.submitVoteResponse(blue, 1, true);
            helper.assertTrue(map.phaseName().equals("COUNTDOWN") && map.getRemainingTimeTicks() == 300
                    && !map.canDealDamage(), "accepted vote starts a 15-second protected countdown");
            var movement = red.getAttribute(Attributes.MOVEMENT_SPEED);
            helper.assertTrue(movement.getValue() == 0, "the server blocks movement during the countdown");
            for (int t = 0; t < 299; t++) map.tick();
            helper.assertTrue(map.getRemainingTimeTicks() == 1 && !map.isPlayingPhase(), "all 300 countdown ticks must elapse");
            map.tick();
            helper.assertTrue(map.isPlayingPhase() && map.getRemainingTimeTicks() == 1800, "round begins at 90 seconds");
            checkObjectives(helper, map, redPackets);
            redPackets.clear();
            map.requestRosterResync(red);
            checkObjectives(helper, map, redPackets);
            helper.assertTrue(movement.getValue() > 0, "movement unlocks as the round starts");
            ItemStack primary = red.getInventory().getItem(0);
            helper.assertTrue(red.getInventory().getItem(8).isEmpty()
                    && red.getItemBySlot(EquipmentSlot.HEAD).isEmpty() && blue.getOffhandItem().isEmpty(),
                    "match entry clears carried items, armor and offhand");
            helper.assertTrue(primary.hasTag() && "tacz:ak47".equals(primary.getTag().getString("GunId")),
                    "match entry issues the selected second backpack");
            ServerPlayer attacker = red.blockPosition().equals(attackSpawn) ? red : blue;
            ServerPlayer defender = attacker == red ? blue : red;
            helper.assertTrue(attacker.blockPosition().equals(attackSpawn) && defender.blockPosition().equals(defenseSpawn),
                    "round spawn is selected by attack and defense role");
            int regenTicks = combatRegen(helper, map, attacker, defender);

            boolean virtualDeath = MinecraftForge.EVENT_BUS.post(new LivingDeathEvent(defender,
                    defender.damageSources().playerAttack(attacker)));
            helper.assertTrue(virtualDeath && defender.isSpectator(), "real Forge death event enters respawn queue");
            for (int t = 0; t < 59; t++) map.tick();
            helper.assertTrue(defender.isSpectator(), "respawn waits for three seconds");
            map.tick();
            helper.assertTrue(!defender.isSpectator() && defender.invulnerableTime == 0
                    && defender.blockPosition().equals(defenseSpawn), "respawn has no protection and uses role spawn");

            move(attacker, map.layout().area(ControlMode.SITE_A).pos1());
            for (int t = 0; t < ControlRules.FULL_CAPTURE; t++) map.tick();
            helper.assertTrue(map.getRemainingTimeTicks() == 1800 - regenTicks - 60 + 1200,
                    "first capture pauses and adds one minute");
            move(attacker, map.layout().area(ControlMode.SITE_B).pos1());
            for (int t = 0; t < ControlRules.FULL_CAPTURE; t++) map.tick();
            String firstWinner = attacker == red ? ControlMode.RED : ControlMode.BLUE;
            helper.assertTrue(map.getTeamScoresSnapshot().get(firstWinner) == 1 && !map.isPlayingPhase(),
                    "taking both sites awards a round");
            for (int t = 0; t < 100; t++) map.tick();
            helper.assertTrue(map.isPlayingPhase() && map.getRemainingTimeTicks() == 1800
                    && attacker.blockPosition().equals(defenseSpawn) && defender.blockPosition().equals(attackSpawn),
                    "next round resets its time and swaps team spawn sides");
            ModeRoomInteractionService.initiateEndVote(blue);
            ModeRoomInteractionService.submitVoteResponse(blue, 2, true);
            helper.assertTrue(map.isStarted(), "one of two end votes is below the threshold");
            ModeRoomInteractionService.submitVoteResponse(red, 2, true);
            helper.assertTrue(!map.isStarted() && map.deletionMembers().isEmpty(), "passing end vote recovers players");
            helper.assertTrue(red.gameMode.getGameModeForPlayer() == GameType.ADVENTURE
                    && red.getCamera() == red && movement.getValue() > 0,
                    "match cleanup restores movement and the personal camera");
        } finally {
            map.resetGame();
            online.remove(red.getUUID());
            online.remove(blue.getUUID());
        }
    }

    private static void checkObjectives(GameTestHelper helper, ControlMap map, List<Packet<?>> sent) {
        var channel = ResourceLocation.fromNamespaceAndPath(CdpControl.ID, "objectives");
        var packet = sent.stream().filter(ClientboundCustomPayloadPacket.class::isInstance)
                .map(ClientboundCustomPayloadPacket.class::cast)
                .filter(p -> p.getIdentifier().equals(channel))
                .reduce((first, last) -> last).orElseThrow();
        var data = new FriendlyByteBuf(packet.getData().duplicate());
        data.readVarInt();
        var legacy = new FriendlyByteBuf(data.slice(data.readerIndex(), data.readableBytes() - 2 * Long.BYTES));
        var objectives = ControlObjectives.decode(data);
        helper.assertTrue(objectives.room().equals(map.roomId().encode())
                && objectives.dimension().equals(map.getServerLevel().dimension().location())
                && objectives.mapArea().equals(map.getMapArea())
                && objectives.a().equals(map.layout().area(ControlMode.SITE_A))
                && objectives.b().equals(map.layout().area(ControlMode.SITE_B)), "objectives carry the room's full arena");
        var old = ControlObjectives.decode(legacy);
        helper.assertTrue(old.mapArea() == null && old.a().equals(objectives.a()) && old.b().equals(objectives.b()),
                "old packets still provide the world markers without guessing map bounds");
    }

    private static int combatRegen(GameTestHelper helper, ControlMap map, ServerPlayer attacker, ServerPlayer defender) {
        var config = CodTdmConfig.getConfig();
        int originalDelay = config.getCombatRegenDelayTicks();
        float originalRate = config.getCombatRegenHalfHeartsPerSecond();
        int delay = 6;
        float rate = 4.0f;
        config.setCombatRegenDelayTicks(delay);
        config.setCombatRegenHalfHeartsPerSecond(rate);
        try {
            applyCombatHit(helper, attacker, defender);
            float wounded = defender.getHealth();
            defender.heal(1);
            helper.assertTrue(defender.getHealth() == wounded, "the same room food lock blocks vanilla healing");
            for (int tick = 0; tick < delay - 1; tick++) map.tick();
            helper.assertTrue(defender.getHealth() == wounded, "health stays unchanged before the configured delay");

            applyCombatHit(helper, attacker, defender);
            wounded = defender.getHealth();
            for (int tick = 0; tick < delay - 1; tick++) map.tick();
            helper.assertTrue(defender.getHealth() == wounded, "the second hit restarts the regen delay");
            map.tick();
            helper.assertTrue(Math.abs(defender.getHealth() - (wounded + rate / ControlRules.TICKS_PER_SECOND)) < 0.001f,
                    "health starts recovering at the shared configured rate");
            return delay * 2 - 1;
        } finally {
            config.setCombatRegenDelayTicks(originalDelay);
            config.setCombatRegenHalfHeartsPerSecond(originalRate);
        }
    }

    private static void applyCombatHit(GameTestHelper helper, ServerPlayer attacker, ServerPlayer defender) {
        // The mock players never tick down the vanilla login invulnerability timer.
        var hurt = new LivingHurtEvent(defender, attacker.damageSources().playerAttack(attacker), 4);
        helper.assertTrue(!MinecraftForge.EVENT_BUS.post(hurt), "enemy damage enters the Control regen path");
        defender.setHealth(defender.getHealth() - hurt.getAmount());
    }

    @SuppressWarnings("unchecked")
    private static Map<UUID, ServerPlayer> mockOnlinePlayers(PlayerList list) {
        try {
            var field = PlayerList.class.getDeclaredField("playersByUUID");
            field.setAccessible(true);
            return (Map<UUID, ServerPlayer>) field.get(list);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError("Control GameTest must use the Forge development mappings", error);
        }
    }

    private static void zone(ServerPlayer admin, BlockPos first, ControlDeploymentTool.Layer layer, String map) {
        send(admin, first, layer, ControlDeploymentTool.Action.FIRST, map);
        send(admin, first.offset(2, 2, 2), layer, ControlDeploymentTool.Action.SECOND, map);
        send(admin, first, layer, ControlDeploymentTool.Action.APPLY, map);
    }

    private static void send(ServerPlayer player, BlockPos pos, ControlDeploymentTool.Layer layer,
                             ControlDeploymentTool.Action action, String map) {
        move(player, pos);
        ControlDeploymentTool.handle(player, new ControlDeploymentNetwork.Request(action, layer, map));
    }

    private static void move(ServerPlayer player, BlockPos pos) {
        player.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
    }

    private static ServerPlayer player(GameTestHelper helper, boolean operator, List<Packet<?>> sent) {
        var server = helper.getLevel().getServer();
        UUID id = UUID.randomUUID();
        var player = new ServerPlayer(server, helper.getLevel(), new GameProfile(id, "ct-" + id.toString().substring(0, 8))) {
            @Override public boolean hasPermissions(int level) { return operator && level <= 2; }
        };
        var connection = new Connection(PacketFlow.SERVERBOUND) {
            @Override public void send(Packet<?> packet) { sent.add(packet); }
            @Override public void send(Packet<?> packet, PacketSendListener listener) { sent.add(packet); }
        };
        player.connection = new ServerGamePacketListenerImpl(server, connection, player);
        return player;
    }
}
