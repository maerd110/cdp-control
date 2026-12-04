package com.cdp.control;

import com.cdp.codpattern.app.match.management.EndTeleportService;
import com.cdp.codpattern.app.match.management.MapNameValidation;
import com.cdp.codpattern.compat.fpsmatch.data.CodMapPersistence;
import com.mojang.logging.LogUtils;
import com.phasetranscrystal.fpsmatch.common.service.MapCreationService;
import com.phasetranscrystal.fpsmatch.common.item.tool.CreatorToolItem;
import com.phasetranscrystal.fpsmatch.common.item.tool.ToolAccessHelper;
import com.phasetranscrystal.fpsmatch.common.item.tool.ToolInteractionAction;
import com.phasetranscrystal.fpsmatch.common.item.tool.ToolInteractionHit;
import com.phasetranscrystal.fpsmatch.common.item.tool.WorldToolItem;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointData;
import com.phasetranscrystal.fpsmatch.core.map.SpawnSafetyValidator;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;

import java.util.List;
import java.util.Locale;

final class ControlDeploymentTool extends CreatorToolItem implements WorldToolItem {
    enum Layer {
        BOUNDS, ATTACK, DEFENSE, A, B, EXIT;

        Component title() {
            return Component.translatable("deploy.cdp_control.layer." + name().toLowerCase(Locale.ROOT));
        }

        boolean box() { return this == BOUNDS || this == A || this == B; }
        boolean spawn() { return this == ATTACK || this == DEFENSE; }
    }

    enum Action { SELECT, FIRST, SECOND, CLEAR_DRAFT, APPLY, REMOVE }
    static final String MAP = "ControlMap";
    private static final String LAYER = "ControlLayer";
    private static final String DIMENSION = "SelectionDimension";
    private static final String FIRST = "FirstCorner";
    private static final String SECOND = "SecondCorner";

    ControlDeploymentTool() { super(new Item.Properties().stacksTo(1)); }

    @Override
    public void appendHoverText(ItemStack stack, Level level, List<Component> tooltip, TooltipFlag flags) {
        tooltip.add(Component.translatable("deploy.cdp_control.tooltip").withStyle(net.minecraft.ChatFormatting.GOLD));
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (hand != InteractionHand.MAIN_HAND) return InteractionResultHolder.pass(stack);
        if (player instanceof ServerPlayer sender) {
            if (sender.hasPermissions(2)) open(sender, stack, Component.empty());
            else sender.sendSystemMessage(Component.translatable("deploy.cdp_control.permission"));
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
    }

    @Override
    public InteractionResult onItemUseFirst(ItemStack held, UseOnContext context) {
        if (context.getHand() != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        Player user = context.getPlayer();
        if (user instanceof ServerPlayer player) {
            ItemStack stack = context.getItemInHand();
            handleWorldInteraction(player, stack, ToolInteractionAction.RIGHT_CLICK_BLOCK,
                    ToolInteractionHit.fromClicked(context.getClickedPos(), context.getClickedFace()));
        }
        return InteractionResult.sidedSuccess(context.getLevel().isClientSide);
    }

    @Override
    public void handleWorldInteraction(ServerPlayer player, ItemStack stack, ToolInteractionAction action,
                                       ToolInteractionHit hit) {
        if (!ToolAccessHelper.ensureAdminAccess(player)) return;
        if (action == ToolInteractionAction.CTRL_RIGHT_CLICK
                || action == ToolInteractionAction.RIGHT_CLICK_BLOCK && !layer(stack).box()) {
            open(player, stack, Component.empty());
            return;
        }
        if (hit == null || !layer(stack).box()) return;
        BlockPos position = hit.clickedBlockPos();
        if (!player.canReach(position, 1.0) || player.serverLevel().isOutsideBuildHeight(position)
                || !player.serverLevel().getWorldBorder().isWithinBounds(position)) return;
        boolean first = action == ToolInteractionAction.LEFT_CLICK_BLOCK;
        setCorner(player, stack.getOrCreateTag(), first ? FIRST : SECOND, position);
        player.displayClientMessage(Component.translatable("deploy.cdp_control.marked", first ? 1 : 2,
                position.toShortString()), true);
    }

    static void handle(ServerPlayer player, ControlDeploymentNetwork.Request request) {
        if (player == null || !player.hasPermissions(2)) return;
        ItemStack stack = player.getMainHandItem();
        if (!(stack.getItem() instanceof ControlDeploymentTool)) return;
        CompoundTag tag = stack.getOrCreateTag();
        Layer layer = request.layer();
        String mapName = request.mapName().trim();
        String previousMap = tag.getString(MAP);
        if (request.action() == Action.REMOVE && layer.spawn()
                && (layer != layer(stack) || !mapName.equals(previousMap))) {
            open(player, stack, message("spawn_missing"));
            return;
        }
        if (layer != layer(stack) || !previousMap.isBlank() && !mapName.equals(previousMap)) clearDraft(tag);
        tag.putString(MAP, mapName);
        tag.putString(LAYER, layer.name());
        Component status = switch (request.action()) {
            case SELECT -> Component.empty();
            case FIRST, SECOND -> {
                if (layer.box()) setCorner(player, tag, request.action() == Action.FIRST ? FIRST : SECOND, player.blockPosition());
                yield Component.empty();
            }
            case CLEAR_DRAFT -> {
                clearDraft(tag);
                yield Component.empty();
            }
            case APPLY, REMOVE -> save(player, tag, layer, request.action() == Action.REMOVE, request.point());
        };
        open(player, stack, status);
    }

    private static Component save(ServerPlayer player, CompoundTag tag, Layer layer, boolean remove, BlockPos pointToRemove) {
        MapNameValidation.Result name = MapNameValidation.validate(tag.getString(MAP));
        if (!name.valid()) return message("invalid_name");
        AreaData box = layer.box() && !remove ? selection(player, tag) : null;
        if (layer.box() && !remove && box == null) return message("need_corners");
        try {
            if (layer == Layer.BOUNDS) {
                if (remove || CdpControl.map(name.normalized()).isPresent()) return message("bounds_exists");
                if (player.serverLevel().isOutsideBuildHeight(box.pos1()) || player.serverLevel().isOutsideBuildHeight(box.pos2())
                        || !player.serverLevel().getWorldBorder().isWithinBounds(box.pos1())
                        || !player.serverLevel().getWorldBorder().isWithinBounds(box.pos2())) return message("invalid_area");
                MapCreationService.Result result = MapCreationService.instance().createMap(player, ControlMode.TYPE,
                        name.normalized(), box.pos1(), box.pos2());
                if (result.success()) clearDraft(tag);
                return result.success() ? message("saved") : Component.translatable(result.messageKey(), result.arguments().toArray());
            }
            ControlMap map = CdpControl.map(name.normalized()).orElse(null);
            if (map == null) return message("missing");
            if (!map.isWaitingPhase() || !map.deletionMembers().isEmpty()) return message("in_use");
            if (layer != Layer.EXIT && map.getServerLevel() != player.serverLevel()) return message("dimension");

            ControlLayout layout = map.layout();
            ControlStorage.Definition before = layout.definition();
            if (layer.spawn()) {
                if (remove) {
                    if (pointToRemove == null || !layout.removeSpawn(layer == Layer.ATTACK, pointToRemove)) {
                        return message("spawn_missing");
                    }
                } else {
                    SpawnPointData point = EndTeleportService.currentPosition(player);
                    if (!SpawnSafetyValidator.isSafe(map.getServerLevel(), player, point)
                            || !layout.addSpawn(layer == Layer.ATTACK, point)) return message("invalid_spawn");
                }
            } else if (layer == Layer.EXIT) {
                var point = remove ? null : EndTeleportService.currentPosition(player);
                if (!remove) EndTeleportService.validate(player.server, point);
                layout.setExit(point);
            } else if (!layout.setArea(layer.name(), box)) {
                return message("invalid_area");
            }
            CodMapPersistence.saveMapOrRollback(map, () -> layout.load(before));
            clearDraft(tag);
            return message("saved");
        } catch (RuntimeException error) {
            LogUtils.getLogger().error("Control deployment save failed for {}", name.normalized(), error);
            return message("save_failed");
        }
    }

    private static AreaData selection(ServerPlayer player, CompoundTag tag) {
        BlockPos first = corner(player, tag, true);
        BlockPos second = corner(player, tag, false);
        return first == null || second == null ? null : new AreaData(first, second);
    }

    private static void open(ServerPlayer player, ItemStack stack, Component status) {
        CompoundTag tag = stack.getOrCreateTag();
        String name = tag.getString(MAP);
        ControlMap existing = CdpControl.map(name).orElse(null);
        Component summary = existing == null ? message("new_map") : Component.translatable("deploy.cdp_control.summary",
                existing.layout().spawns(true).size(), existing.layout().spawns(false).size(),
                message(existing.layout().area(ControlMode.SITE_A) == null ? "unset" : "set"),
                message(existing.layout().area(ControlMode.SITE_B) == null ? "unset" : "set"),
                message(existing.layout().exit().isEmpty() ? "unset" : "set"));
        Layer activeLayer = layer(stack);
        List<BlockPos> spawns = existing != null && activeLayer.spawn()
                ? existing.layout().spawns(activeLayer == Layer.ATTACK).stream().map(SpawnPointData::getPosition).toList()
                : List.of();
        Component exit = existing == null ? Component.empty() : existing.layout().exit()
                .map(point -> Component.translatable("deploy.cdp_control.saved_exit",
                        point.getPosition().toShortString(), point.getDimension().location().toString()))
                .orElse(Component.empty());
        ControlDeploymentNetwork.send(player, new ControlDeploymentNetwork.View(name, activeLayer,
                corner(player, tag, true), corner(player, tag, false), spawns, exit, summary, status));
    }

    static BlockPos corner(ServerPlayer player, CompoundTag tag, boolean first) {
        String key = first ? FIRST : SECOND;
        return sameDimension(player, tag) && tag.contains(key, Tag.TAG_LONG) ? BlockPos.of(tag.getLong(key)) : null;
    }

    private static Layer layer(ItemStack stack) {
        try {
            return Layer.valueOf(stack.getOrCreateTag().getString(LAYER));
        } catch (IllegalArgumentException ignored) {
            return Layer.BOUNDS;
        }
    }

    private static void setCorner(ServerPlayer player, CompoundTag tag, String key, BlockPos position) {
        if (!sameDimension(player, tag)) clearDraft(tag);
        tag.putString(DIMENSION, player.level().dimension().location().toString());
        tag.putLong(key, position.asLong());
    }

    private static boolean sameDimension(ServerPlayer player, CompoundTag tag) {
        return player.level().dimension().location().toString().equals(tag.getString(DIMENSION));
    }

    private static void clearDraft(CompoundTag tag) {
        tag.remove(FIRST);
        tag.remove(SECOND);
        tag.remove(DIMENSION);
    }

    static Component message(String key) { return Component.translatable("deploy.cdp_control." + key); }
}
