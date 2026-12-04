package com.cdp.control;

import com.cdp.codpattern.app.match.extension.ModeHeldToolPreviewContributor;
import com.phasetranscrystal.fpsmatch.FPSMatch;
import com.phasetranscrystal.fpsmatch.common.packet.AddAreaDataS2CPacket;
import com.phasetranscrystal.fpsmatch.common.packet.AddPointDataS2CPacket;
import com.phasetranscrystal.fpsmatch.common.packet.RemoveDebugDataByPrefixS2CPacket;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointData;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

final class ControlDeploymentPreview implements ModeHeldToolPreviewContributor {
    static final ControlDeploymentPreview INSTANCE = new ControlDeploymentPreview();
    static final String PREFIX = "cdp_control:deployment:";
    private final Map<ServerPlayer, Preview> previews = new WeakHashMap<>();

    private record Preview(ResourceKey<Level> dimension, String name, AreaData bounds, AreaData a, AreaData b,
                           List<SpawnPointData> attack, List<SpawnPointData> defense, SpawnPointData exit,
                           BlockPos first, BlockPos second) {}

    @Override public String id() { return "cdp_control.deployment"; }
    @Override public boolean matches(ItemStack stack) {
        return stack != null && stack.getItem() instanceof ControlDeploymentTool;
    }

    @Override public void sync(ServerPlayer player, ItemStack stack) {
        CompoundTag tag = stack.getTag();
        if (tag == null) {
            clear(player);
            return;
        }
        ResourceKey<Level> dimension = player.level().dimension();
        String name = tag.getString(ControlDeploymentTool.MAP);
        ControlMap map = CdpControl.map(name).orElse(null);
        ControlLayout layout = map != null && map.getServerLevel() == player.serverLevel() ? map.layout() : null;
        SpawnPointData exit = map == null ? null : map.layout().exit()
                .filter(point -> point.getDimension().equals(dimension)).orElse(null);
        Preview preview = new Preview(dimension, name, layout == null ? null : map.getMapArea(),
                layout == null ? null : layout.area(ControlMode.SITE_A),
                layout == null ? null : layout.area(ControlMode.SITE_B),
                layout == null ? List.of() : layout.spawns(true), layout == null ? List.of() : layout.spawns(false), exit,
                ControlDeploymentTool.corner(player, tag, true), ControlDeploymentTool.corner(player, tag, false));
        if (preview.equals(previews.put(player, preview))) return;

        FPSMatch.sendToPlayer(player, new RemoveDebugDataByPrefixS2CPacket(PREFIX));
        box(player, "bounds", Component.literal(preview.name()), 0xFFD15C, preview.bounds());
        box(player, "a", ControlDeploymentTool.Layer.A.title(), 0x43E9DF, preview.a());
        box(player, "b", ControlDeploymentTool.Layer.B.title(), 0xCD7AFF, preview.b());
        spawns(player, "attack", ControlDeploymentTool.Layer.ATTACK.title(), 0xFF695D, preview.attack());
        spawns(player, "defense", ControlDeploymentTool.Layer.DEFENSE.title(), 0x62A9FF, preview.defense());
        if (preview.exit() != null) point(player, "exit", ControlDeploymentTool.Layer.EXIT.title(), 0x95F777, preview.exit());
        if (preview.first() != null && preview.second() != null
                && !preview.first().equals(preview.second())) {
            box(player, "draft", ControlDeploymentTool.message("draft_outline"), 0xF3F5FA,
                    new AreaData(preview.first(), preview.second()));
        }
        corner(player, "first", 1, 0x61FF99, preview.first());
        corner(player, "second", 2, 0xFFA263, preview.second());
    }

    @Override public void clear(ServerPlayer player) {
        if (previews.remove(player) != null) {
            FPSMatch.sendToPlayer(player, new RemoveDebugDataByPrefixS2CPacket(PREFIX));
        }
    }

    private static void corner(ServerPlayer player, String key, int number, int color, BlockPos pos) {
        if (pos != null) box(player, key, Component.translatable("deploy.cdp_control.corner_outline", number),
                color, new AreaData(pos, pos));
    }

    private static void box(ServerPlayer player, String id, Component label, int color, AreaData bounds) {
        if (bounds != null) FPSMatch.sendToPlayer(player, new AddAreaDataS2CPacket(PREFIX + id, label, color, bounds));
    }

    private static void spawns(ServerPlayer player, String prefix, Component layer, int color, List<SpawnPointData> points) {
        for (int i = 0; i < points.size(); i++) {
            point(player, prefix + i, Component.translatable("deploy.cdp_control.spawn_marker", layer, i + 1),
                    color, points.get(i));
        }
    }

    private static void point(ServerPlayer player, String id, Component label, int color, SpawnPointData point) {
        FPSMatch.sendToPlayer(player, new AddPointDataS2CPacket(PREFIX + id, label, color,
                Vec3.atBottomCenterOf(point.getPosition()), point.getYaw()));
    }
}
