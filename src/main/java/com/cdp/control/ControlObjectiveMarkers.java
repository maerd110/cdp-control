package com.cdp.control;

import com.cdp.codpattern.client.ClientMatchState;
import com.cdp.codpattern.client.gui.minimap.MinimapClient;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.FogRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.lwjgl.opengl.GL11;

@Mod.EventBusSubscriber(modid = CdpControl.ID, value = Dist.CLIENT)
public final class ControlObjectiveMarkers {
    private static final double HIDE_DISTANCE = 5.0;
    private static final double FULL_DISTANCE = 8.0;
    private static final float HALF_SIZE = 16;
    private static final float SCREEN_HEIGHT = .055f;
    private static final Component A = Component.literal(ControlMode.SITE_A).withStyle(ChatFormatting.BOLD);
    private static final Component B = Component.literal(ControlMode.SITE_B).withStyle(ChatFormatting.BOLD);
    private static final MultiBufferSource.BufferSource MARKERS = MultiBufferSource.immediate(new BufferBuilder(1024));
    private static ControlObjectives objectives;
    private static MinimapClient.Session session;
    private static boolean minimapShown;

    private ControlObjectiveMarkers() {}

    static void update(ControlObjectives value) {
        var current = MinimapClient.currentSession().orElse(null);
        if (current == null || !value.room().equals(current.room()) || !value.dimension().equals(current.dimension())) return;
        if (current == session && value.equals(objectives)) return;
        clear();
        session = current;
        objectives = value;
    }

    @SubscribeEvent
    public static void onTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || session == null) return;
        // A new match can reuse the same room name and dimension.
        if (session != MinimapClient.currentSession().orElse(null) || !ControlHud.active()) {
            clear();
            return;
        }
        boolean playing = "PLAYING".equals(ClientMatchState.currentPhase()) && objectives.mapArea() != null;
        if (playing == minimapShown) return;
        if (playing) ControlMinimap.show(session, objectives);
        else ControlMinimap.hide(session);
        minimapShown = playing;
    }

    private static void clear() {
        if (minimapShown) ControlMinimap.hide(session);
        minimapShown = false;
        session = null;
        objectives = null;
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) { clear(); }

    @SubscribeEvent
    public static void onRenderLevel(RenderLevelStageEvent event) {
        boolean wallHint = event.getStage() == RenderLevelStageEvent.Stage.AFTER_CUTOUT_BLOCKS;
        if (!wallHint && event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES) return;
        Minecraft client = Minecraft.getInstance();
        if (objectives == null || !ControlHud.active() || client.options.hideGui || client.level == null
                || !event.getCamera().isInitialized() || !objectives.room().equals(ClientMatchState.roomContextName())
                || !objectives.dimension().equals(client.level.dimension().location())) return;

        Vec3 playerPos = client.player.getPosition(event.getPartialTick());
        float fogStart = RenderSystem.getShaderFogStart();
        FogRenderer.setupNoFog();
        try {
            if (wallHint) {
                // Test against the terrain first. The hint writes only color, so players can cover it afterwards.
                RenderSystem.enableDepthTest();
                RenderSystem.depthFunc(GL11.GL_GREATER);
            }
            drawSite(event, playerPos, objectives.a().getBlockInclusiveAABB(), A, 0x7DFFEA, wallHint);
            drawSite(event, playerPos, objectives.b().getBlockInclusiveAABB(), B, 0xE4B8FF, wallHint);
            MARKERS.endBatch();
        } finally {
            if (wallHint) RenderSystem.depthFunc(GL11.GL_LEQUAL);
            RenderSystem.setShaderFogStart(fogStart);
        }
    }

    private static void drawSite(RenderLevelStageEvent event, Vec3 playerPos, AABB bounds, Component label,
                                 int color, boolean wallHint) {
        double distance = Math.sqrt(bounds.distanceToSqr(playerPos));
        if (distance <= HIDE_DISTANCE) return;
        double distanceOpacity = Mth.clampedMap(distance, HIDE_DISTANCE, FULL_DISTANCE, 0, 1);

        var offset = bounds.getCenter().subtract(event.getCamera().getPosition());
        var look = event.getCamera().getLookVector();
        double depth = offset.x * look.x() + offset.y * look.y() + offset.z * look.z();
        float focalScale = Math.abs(event.getProjectionMatrix().m11());
        if (depth <= .05 || focalScale == 0) return;
        var client = Minecraft.getInstance();
        // Keep real depth throughout the visible world and project more distant objectives just inside the far plane.
        double projection = Math.min(1, client.gameRenderer.getDepthFar() * .99 / depth);
        var matrix = new Matrix4f(event.getPoseStack().last().pose())
                .translate((float)(offset.x * projection), (float)(offset.y * projection), (float)(offset.z * projection));
        var clip = new Vector4f(matrix.m30(), matrix.m31(), matrix.m32(), 1).mul(event.getProjectionMatrix());
        if (clip.w <= 0 || Math.abs(clip.x) > clip.w || Math.abs(clip.y) > clip.w) return;

        double aspect = (double)client.getWindow().getWidth() / client.getWindow().getHeight();
        double screenRadius = Math.hypot(clip.x * aspect, clip.y) / clip.w;
        float opacity = (float)(distanceOpacity * Mth.clampedMap(screenRadius, .05, .20, .25, 1));
        if (opacity <= .035f) return;
        float scale = (float)(depth * projection * SCREEN_HEIGHT / (HALF_SIZE * focalScale));
        matrix.rotate(client.getEntityRenderDispatcher().cameraOrientation()).scale(-scale, -scale, scale);
        drawBadge(matrix, client.font, label, color, opacity, wallHint);
    }

    private static void drawBadge(Matrix4f matrix, Font font, Component label, int color, float opacity, boolean wallHint) {
        var plate = wallHint ? RenderType.textBackgroundSeeThrough() : RenderType.textBackground();
        var quad = MARKERS.getBuffer(plate);
        float textScale = wallHint ? 1.5f : 2.25f;
        int width = font.width(label);
        int fill = fade(wallHint ? 0x80121B25 : 0x70121B25, opacity);
        if (wallHint) {
            float halfWidth = width * textScale / 2 + 2;
            rect(quad, matrix, -halfWidth, -7.5f, halfWidth, 7.5f, fill);
        } else {
            float edge = HALF_SIZE - 1;
            int border = fade(0xCE000000 | color, opacity);
            rect(quad, matrix, -edge, -edge, edge, edge, fill);
            rect(quad, matrix, -HALF_SIZE, -HALF_SIZE, HALF_SIZE, -edge, border);
            rect(quad, matrix, -HALF_SIZE, edge, HALF_SIZE, HALF_SIZE, border);
            rect(quad, matrix, -HALF_SIZE, -edge, -edge, edge, border);
            rect(quad, matrix, edge, -edge, HALF_SIZE, edge, border);
        }
        MARKERS.endBatch(plate);
        var glyphs = new Matrix4f(matrix).scale(textScale);
        font.drawInBatch(label, -width / 2f, -(font.lineHeight - 1) / 2f, fade(0xEE000000 | color, opacity),
                false, glyphs, MARKERS, wallHint ? Font.DisplayMode.SEE_THROUGH : Font.DisplayMode.POLYGON_OFFSET,
                0, LightTexture.FULL_BRIGHT);
    }

    private static int fade(int color, float opacity) {
        return Math.round((color >>> 24) * opacity) << 24 | (color & 0xFFFFFF);
    }

    private static void rect(VertexConsumer quad, Matrix4f matrix, float left, float top, float right, float bottom,
                             int color) {
        quad.vertex(matrix, left, top, 0).color(color).uv2(LightTexture.FULL_BRIGHT).endVertex();
        quad.vertex(matrix, left, bottom, 0).color(color).uv2(LightTexture.FULL_BRIGHT).endVertex();
        quad.vertex(matrix, right, bottom, 0).color(color).uv2(LightTexture.FULL_BRIGHT).endVertex();
        quad.vertex(matrix, right, top, 0).color(color).uv2(LightTexture.FULL_BRIGHT).endVertex();
    }
}
