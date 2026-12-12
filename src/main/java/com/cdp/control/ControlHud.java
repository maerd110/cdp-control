package com.cdp.control;

import com.cdp.codpattern.app.match.model.RoomId;
import com.cdp.codpattern.app.match.model.TeamDescriptor;
import com.cdp.codpattern.client.ClientMatchState;
import com.cdp.codpattern.client.extension.ModeHudReplacementPolicy;
import com.cdp.codpattern.client.gui.minimap.MinimapClient;
import com.cdp.codpattern.client.gui.overlay.TdmHudOverlay;
import com.cdp.codpattern.client.input.ThrowableKeyMappings;
import com.cdp.codpattern.client.runtime.ModeHudReplacementPolicies;
import com.cdp.codpattern.config.weaponfilter.WeaponFilterClientCache;
import com.cdp.codpattern.core.throwable.ThrowableInventoryService;
import com.cdp.codpattern.core.throwable.ThrowableInventoryState;
import com.cdp.codpattern.fpsmatch.room.PlayerInfo;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.client.event.MovementInputUpdateEvent;
import net.minecraftforge.client.event.RegisterGuiOverlaysEvent;
import net.minecraftforge.client.gui.overlay.ForgeGui;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.eventbus.api.IEventBus;

import java.util.List;
import java.util.Map;

final class ControlHud {
    private static final int WHITE = 0xFFF4F4F4;
    private static final int GOLD = 0xFFFFD681;

    private ControlHud() {}

    static void register(IEventBus modBus) {
        modBus.addListener(ControlHud::registerOverlay);
        MinecraftForge.EVENT_BUS.addListener(ControlHud::lockCountdownMovement);
        ModeHudReplacementPolicies.register(new ModeHudReplacementPolicy() {
            @Override public String id() { return CdpControl.ID; }
            @Override public boolean shouldReplaceVanillaPlayerHud() { return active(); }
        });
    }

    private static void registerOverlay(RegisterGuiOverlaysEvent event) {
        event.registerAboveAll("control_hud", ControlHud::render);
    }

    static boolean active() {
        if (Minecraft.getInstance().player == null) return false;
        String phase = ClientMatchState.currentPhase();
        if (!("COUNTDOWN".equals(phase) || "PLAYING".equals(phase) || "WARMUP".equals(phase))) return false;
        String room = ClientMatchState.roomContextName();
        if (room.isBlank()) return false;
        try {
            return ControlMode.TYPE.equals(RoomId.decode(room).gameType());
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }

    private static void lockCountdownMovement(MovementInputUpdateEvent event) {
        if (!active() || !"COUNTDOWN".equals(ClientMatchState.currentPhase()) || event.getEntity().isSpectator()) return;
        var input = event.getInput();
        input.forwardImpulse = 0;
        input.leftImpulse = 0;
        input.up = input.down = input.left = input.right = input.jumping = input.shiftKeyDown = false;
        event.getEntity().setSprinting(false);
    }

    private static void render(ForgeGui gui, GuiGraphics graphics, float partialTick, int width, int height) {
        Minecraft client = Minecraft.getInstance();
        LocalPlayer player = client.player;
        if (!active() || client.options.hideGui) return;
        Font font = client.font;

        renderScores(graphics, font, height);
        if (!player.isSpectator()) {
            Map<String, List<PlayerInfo>> roster = ClientMatchState.teamPlayersSnapshot();
            for (TeamDescriptor team : ControlMode.TEAMS) {
                if (roster.getOrDefault(team.teamName(), List.of()).stream().anyMatch(entry -> entry.uuid().equals(player.getUUID()))) {
                    TdmHudOverlay.INSTANCE.renderSharedPlayerScreenEffects(graphics, partialTick, width, height);
                    TdmHudOverlay.INSTANCE.renderSharedPlayerStatusHud(graphics, font, width, height,
                            Component.translatable(team.displayNameKey()).getString(), team.accentColor());
                    renderThrowables(graphics, font, player, width, height);
                    break;
                }
            }
        }

        int remaining = ClientMatchState.remainingTimeTicks();
        if ("COUNTDOWN".equals(ClientMatchState.currentPhase()) && remaining > 0) {
            int seconds = (remaining + ControlRules.TICKS_PER_SECOND - 1) / ControlRules.TICKS_PER_SECOND;
            graphics.pose().pushPose();
            graphics.pose().translate(width / 2.0f, height / 2.0f - 24, 0);
            graphics.pose().scale(4.0f, 4.0f, 1);
            graphics.drawCenteredString(font, Integer.toString(seconds), 0, 0, GOLD);
            graphics.pose().popPose();
            graphics.drawCenteredString(font, Component.translatable("hud.cdp_control.countdown"), width / 2, height / 2 + 17, WHITE);
        }
    }

    private static void renderScores(GuiGraphics graphics, Font font, int height) {
        int y = Math.max(Math.max(55, height / 5), MinimapClient.visibleBounds(height)
                .map(bounds -> bounds.bottom() + 4).orElse(0));
        for (TeamDescriptor team : ControlMode.TEAMS) {
            int score = ClientMatchState.getTeamScore(team.teamName(), 0);
            graphics.fill(8, y, 113, y + 17, 0x8414202C);
            graphics.fill(8, y, 10, y + 17, team.accentColor());
            graphics.drawString(font, Component.translatable(team.displayNameKey()), 14, y + 4, WHITE);
            String number = Integer.toString(score);
            graphics.drawString(font, number, 106 - font.width(number), y + 4, WHITE);
            y += 19;
        }
    }

    private static void renderThrowables(GuiGraphics graphics, Font font, LocalPlayer player, int width, int height) {
        var config = WeaponFilterClientCache.get();
        if (config != null && !config.isThrowablesEnabled()) return;
        int slots = ThrowableInventoryState.SLOT_COUNT;
        int activeSlot = ThrowableInventoryService.getActiveSlot(player);
        int right = width - 118;
        int iconY = height - 37;
        for (int slot = slots - 1; slot >= 0; slot--) {
            ItemStack stack = ThrowableInventoryService.getDisplayStack(player, slot);
            Component key = ThrowableKeyMappings.getBoundLabel(slot);
            int iconX = right - 16;
            if (!stack.isEmpty()) graphics.renderItem(stack, iconX, iconY);
            graphics.drawString(font, key, iconX - 4 - font.width(key), iconY + 4, activeSlot == slot ? GOLD : WHITE);
            graphics.drawCenteredString(font, Integer.toString(stack.getCount()), iconX + 8, iconY + 18,
                    stack.isEmpty() ? 0xFFA4B5C5 : WHITE);
            right = iconX - 10 - font.width(key);
        }
    }
}
