package com.cdp.control;

import com.cdp.codpattern.client.ClientMatchState;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix4f;
import org.joml.Vector4f;

@Mod.EventBusSubscriber(modid = CdpControl.ID, value = Dist.CLIENT)
public final class ControlObjectiveMarkers {
    private static final double HIDE_DISTANCE = 5.0;
    private static final double FULL_DISTANCE = 8.0;
    private static final int BADGE_RADIUS = 12;
    private static final Component A = Component.literal(ControlMode.SITE_A).withStyle(ChatFormatting.BOLD);
    private static final Component B = Component.literal(ControlMode.SITE_B).withStyle(ChatFormatting.BOLD);
    private static ControlObjectives objectives;
    private static Projection projectedA;
    private static Projection projectedB;

    private record Projection(float x, float y, float opacity) {}

    private ControlObjectiveMarkers() {}

    static void update(ControlObjectives value) {
        objectives = value;
        projectedA = null;
        projectedB = null;
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) { update(null); }

    @SubscribeEvent
    public static void onRenderLevel(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES) return;
        projectedA = null;
        projectedB = null;
        if (objectives == null) return;
        Minecraft client = Minecraft.getInstance();
        if (!ControlHud.active() || client.options.hideGui || client.level == null || !event.getCamera().isInitialized()
                || !objectives.room().equals(ClientMatchState.roomContextName())
                || !objectives.dimension().equals(client.level.dimension().location())) return;

        Vec3 playerPos = client.player.getPosition(event.getPartialTick());
        Vec3 cameraPos = event.getCamera().getPosition();
        Matrix4f projection = new Matrix4f(event.getProjectionMatrix()).mul(event.getPoseStack().last().pose());
        projectedA = project(projection, cameraPos, playerPos, objectives.a().getBlockInclusiveAABB());
        projectedB = project(projection, cameraPos, playerPos, objectives.b().getBlockInclusiveAABB());
    }

    private static Projection project(Matrix4f projection, Vec3 cameraPos, Vec3 playerPos, AABB bounds) {
        double distance = Math.sqrt(bounds.distanceToSqr(playerPos));
        float opacity = (float) Mth.clamp((distance - HIDE_DISTANCE) / (FULL_DISTANCE - HIDE_DISTANCE), 0.0, 1.0);
        if (opacity <= 0.035f) return null;

        Vec3 offset = bounds.getCenter().subtract(cameraPos);
        var clip = projection.transform(new Vector4f((float) offset.x, (float) offset.y, (float) offset.z, 1));
        if (clip.w <= 0.05f) return null;
        float x = clip.x / clip.w;
        float y = clip.y / clip.w;
        if (!Float.isFinite(x) || !Float.isFinite(y) || Math.abs(x) > 1 || Math.abs(y) > 1) return null;
        return new Projection((x + 1) / 2, (1 - y) / 2, opacity);
    }

    static void draw(GuiGraphics graphics, Font font, int width, int height) {
        // Draw the projected centers with the HUD so world blocks and shaders cannot write over them.
        drawBadge(graphics, font, width, height, projectedA, A, 0x7DFFEA);
        drawBadge(graphics, font, width, height, projectedB, B, 0xE4B8FF);
        projectedA = null;
        projectedB = null;
    }

    private static void drawBadge(GuiGraphics graphics, Font font, int width, int height, Projection marker,
                                  Component label, int color) {
        if (marker == null) return;
        int x = Math.round(marker.x() * width);
        int y = Math.round(marker.y() * height);
        int border = ((int) (228 * marker.opacity()) << 24) | color;
        int fill = ((int) (205 * marker.opacity()) << 24) | 0x121B25;
        graphics.fill(x - BADGE_RADIUS, y - BADGE_RADIUS, x + BADGE_RADIUS, y + BADGE_RADIUS, fill);
        graphics.renderOutline(x - BADGE_RADIUS, y - BADGE_RADIUS, BADGE_RADIUS * 2, BADGE_RADIUS * 2, border);
        var pose = graphics.pose();
        pose.pushPose();
        pose.translate(x, y, 0);
        pose.scale(1.75f, 1.75f, 1);
        graphics.drawCenteredString(font, label, 0, -font.lineHeight / 2, border);
        pose.popPose();
    }
}
