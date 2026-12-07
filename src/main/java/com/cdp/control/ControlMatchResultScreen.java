package com.cdp.control;

import com.cdp.codpattern.app.tdm.model.TdmTeamNames;
import com.cdp.codpattern.app.tdm.service.TdmSettlementTiming;
import com.cdp.codpattern.client.gui.overlay.TdmSettlementRenderer;
import com.cdp.codpattern.fpsmatch.room.PlayerInfo;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.ReceivingLevelScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@Mod.EventBusSubscriber(modid = CdpControl.ID, value = Dist.CLIENT)
public final class ControlMatchResultScreen extends Screen {
    private static final double STANDINGS_START = (TdmSettlementTiming.BACKDROP_TICKS
            + TdmSettlementTiming.RESULT_TICKS) / 20.0;
    private static ControlMatchResult pending;

    private final ControlMatchResult result;
    private final UUID viewer;
    private final String viewerTeam;
    private final Map<String, List<PlayerInfo>> rosters;
    private final String heading;
    private final long shownAt = Util.getMillis();

    private ControlMatchResultScreen(ControlMatchResult result, UUID viewer) {
        super(Component.translatable("screen.cdp_control.result.title"));
        this.result = result;
        this.viewer = viewer;
        viewerTeam = switch (result.teamOf(viewer)) {
            case 0 -> TdmTeamNames.KORTAC;
            case 1 -> TdmTeamNames.SPECGRU;
            default -> "";
        };
        rosters = Map.of(TdmTeamNames.KORTAC, toRoster(result.redPlayers()),
                TdmTeamNames.SPECGRU, toRoster(result.bluePlayers()));
        String mode = Component.translatable(ControlMode.TITLE).getString();
        heading = result.mapName().isBlank() ? mode : mode + " · " + result.mapName();
    }

    static void show(ControlMatchResult result) {
        pending = result;
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || pending == null) return;
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || client.level == null || client.screen instanceof ReceivingLevelScreen) return;
        ControlMatchResult result = pending;
        pending = null;
        client.setScreen(new ControlMatchResultScreen(result, client.player.getUUID()));
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        pending = null;
    }

    @SubscribeEvent
    public static void hideGameplayOverlays(RenderGuiOverlayEvent.Pre event) {
        if (Minecraft.getInstance().screen instanceof ControlMatchResultScreen) event.setCanceled(true);
    }

    @Override public void tick() {
        if (Util.getMillis() - shownAt >= 50L * TdmSettlementTiming.TOTAL_TICKS) onClose();
    }

    @Override public boolean isPauseScreen() {
        return false;
    }

    @Override public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        double elapsed = (Util.getMillis() - shownAt) / 1000.0;
        // The intro does not display scores. A forfeit can be awarded to the team that trails.
        boolean showForfeitVerdict = result.forfeit() && elapsed < STANDINGS_START;
        int red = showForfeitVerdict ? (result.winner() == 0 ? 1 : 0) : result.redWins();
        int blue = showForfeitVerdict ? (result.winner() == 1 ? 1 : 0) : result.blueWins();
        TdmSettlementRenderer.render(graphics, font, width, height, elapsed, red, blue,
                viewerTeam, viewer, rosters, heading);
        if (result.forfeit() && elapsed >= STANDINGS_START) {
            var team = Component.translatable(ControlMode.TEAMS.get(result.winner()).displayNameKey());
            var reason = Component.translatable("screen.cdp_control.result.forfeit", team);
            graphics.drawCenteredString(font, reason, width / 2, height - font.lineHeight - 8, 0xffd5dfdd);
        }
    }

    private static List<PlayerInfo> toRoster(List<ControlMatchResult.Player> players) {
        return players.stream().map(p -> new PlayerInfo(p.id(), p.name(), false, p.kills(), p.deaths(),
                p.maxKillStreak(), false, false, -1)).toList();
    }
}
