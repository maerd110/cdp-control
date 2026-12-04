package com.cdp.control;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.PlayerFaceRenderer;
import net.minecraft.client.gui.screens.ReceivingLevelScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Mod.EventBusSubscriber(modid = CdpControl.ID, value = Dist.CLIENT)
public final class ControlMatchResultScreen extends Screen {
    private static final int SURFACE = 0xFF131E29;
    private static final int MUTED = 0xFFA4B5C5;
    private static final int TEXT = 0xFFF4F7FB;
    private static final int GOLD = 0xFFFFC470;
    private static ControlMatchResult pending;

    private enum Page { OVERVIEW, SPOTLIGHT, ROSTER }

    private final ControlMatchResult result;
    private final UUID viewer;
    private final int viewerTeam;
    private Page page = Page.OVERVIEW;
    private int panelWidth;
    private int panelHeight;
    private int left;
    private int top;

    private ControlMatchResultScreen(ControlMatchResult result, UUID viewer) {
        super(label("title"));
        this.result = result;
        this.viewer = viewer;
        viewerTeam = result.teamOf(viewer);
    }

    static void show(ControlMatchResult result) { pending = result; }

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
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) { pending = null; }

    @Override protected void init() {
        panelWidth = Math.min(556, width - 24);
        panelHeight = Math.min(184, height - 108);
        left = (width - panelWidth) / 2;
        top = (height - panelHeight - 80) / 2 + 36;
        int buttonY = top + panelHeight + 10;
        int buttonWidth = (panelWidth - 18) / 4;
        Page[] pages = Page.values();
        for (int i = 0; i < pages.length; i++) {
            Page tab = pages[i];
            addRenderableWidget(Button.builder(label(tab.name().toLowerCase(Locale.ROOT)), button -> page = tab)
                    .bounds(left + i * (buttonWidth + 6), buttonY, buttonWidth, 20).build());
        }
        addRenderableWidget(Button.builder(label("close"), button -> onClose())
                .bounds(left + panelWidth - buttonWidth, buttonY, buttonWidth, 20).build());
    }

    @Override public boolean isPauseScreen() { return false; }

    @Override public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        int centerX = width / 2;
        int accent = outcomeColor();
        graphics.fillGradient(0, 0, width, height, 0xFF172531, 0xFF080D13);
        graphics.fill(0, 0, width, 3, accent);
        graphics.drawCenteredString(font, getTitle(), centerX, top - 29, TEXT);
        graphics.drawCenteredString(font, font.plainSubstrByWidth(result.mapName(), panelWidth), centerX, top - 15, MUTED);
        graphics.fill(left, top, left + panelWidth, top + panelHeight, SURFACE);
        graphics.fill(left, top, left + panelWidth, top + 2, accent);

        switch (page) {
            case OVERVIEW -> renderOverview(graphics, centerX, accent);
            case SPOTLIGHT -> renderColumns(graphics, true);
            case ROSTER -> renderColumns(graphics, false);
        }

        super.render(graphics, mouseX, mouseY, partialTick);
        int buttonWidth = (panelWidth - 18) / 4;
        int selected = left + page.ordinal() * (buttonWidth + 6);
        graphics.fill(selected, top + panelHeight + 31, selected + buttonWidth, top + panelHeight + 33, accent);
    }

    private void renderOverview(GuiGraphics graphics, int centerX, int accent) {
        int y = top + (panelHeight - 106) / 2;
        Component outcome = viewerTeam < 0 ? label("ended") : label(viewerTeam == result.winner() ? "victory" : "defeat");
        drawScaledCentered(graphics, outcome, centerX, y + 3, accent, 2.8F);
        graphics.drawCenteredString(font, label(result.forfeit() ? "forfeit" : "winner", teamName(result.winner())),
                centerX, y + 35, TEXT);

        int halfGap = panelWidth / 4;
        for (int team = 0; team < 2; team++) {
            int teamX = team == 0 ? centerX - halfGap : centerX + halfGap;
            int color = teamColor(team);
            drawScaledCentered(graphics, Component.literal(Integer.toString(result.wins(team))), teamX, y + 54, color, 3.0F);
            graphics.drawCenteredString(font, teamName(team), teamX, y + 87, color);
        }
        graphics.drawCenteredString(font, label("round_score"), centerX, y + 64, MUTED);
    }

    private void renderColumns(GuiGraphics graphics, boolean spotlight) {
        int columnWidth = (panelWidth - 30) / 2;
        int y = top + 10;
        for (int team = 0; team < 2; team++) {
            int x = left + 10 + team * (columnWidth + 10);
            graphics.fill(x, y, x + columnWidth, top + panelHeight - 10, 0xFF0E1720);
            graphics.fill(x, y, x + columnWidth, y + 2, teamColor(team));
            if (spotlight) renderSpotlight(graphics, team, x, y, columnWidth);
            else renderRoster(graphics, team, x, y, columnWidth);
        }
    }

    private void renderSpotlight(GuiGraphics graphics, int team, int x, int y, int columnWidth) {
        int center = x + columnWidth / 2;
        int color = teamColor(team);
        graphics.drawCenteredString(font, label(team == result.winner() ? "mvp" : "svp"), center, y + 9, color);
        List<ControlMatchResult.Player> players = result.players(team);
        if (players.isEmpty()) {
            graphics.drawCenteredString(font, label("empty"), center, y + 38, MUTED);
            return;
        }

        ControlMatchResult.Player best = players.get(0);
        int face = Math.min(56, panelHeight - 83);
        int faceX = center - face / 2;
        int faceY = y + 24;
        graphics.fill(faceX - 2, faceY - 2, faceX + face + 2, faceY + face + 2, color);
        var info = minecraft.getConnection() == null ? null : minecraft.getConnection().getPlayerInfo(best.id());
        ResourceLocation skin = info == null ? DefaultPlayerSkin.getDefaultSkin(best.id()) : info.getSkinLocation();
        PlayerFaceRenderer.draw(graphics, skin, faceX, faceY, face);
        graphics.drawCenteredString(font, font.plainSubstrByWidth(best.name(), columnWidth - 14), center, faceY + face + 7, TEXT);
        graphics.drawCenteredString(font, label("player_stats", best.kills(), best.deaths()), center, faceY + face + 22, MUTED);
    }

    private void renderRoster(GuiGraphics graphics, int team, int x, int y, int columnWidth) {
        int right = x + columnWidth;
        int killsX = right - 55;
        int deathsX = right - 22;
        int teamScoreX = right - 10;
        graphics.drawString(font, teamName(team), x + 7, y + 8, teamColor(team));
        graphics.drawString(font, Integer.toString(result.wins(team)), teamScoreX - 4, y + 8, teamColor(team));
        graphics.drawString(font, label("player"), x + 7, y + 23, MUTED);
        graphics.drawCenteredString(font, label("kills"), killsX, y + 23, MUTED);
        graphics.drawCenteredString(font, label("deaths"), deathsX, y + 23, MUTED);
        List<ControlMatchResult.Player> players = result.players(team);
        if (players.isEmpty()) graphics.drawString(font, label("empty"), x + 7, y + 39, MUTED);

        int rowHeight = Math.min(19, (panelHeight - 53) / ControlRules.TEAM_LIMIT);
        for (int i = 0; i < players.size(); i++) {
            ControlMatchResult.Player player = players.get(i);
            int rowTop = y + 36 + i * rowHeight;
            int textY = rowTop + (rowHeight - font.lineHeight) / 2;
            boolean self = viewer.equals(player.id());
            int rowColor = self ? 0xFF354050 : i % 2 == 0 ? 0xFF192633 : 0xFF16212D;
            graphics.fill(x + 3, rowTop, right - 3, rowTop + rowHeight, rowColor);
            if (self) graphics.fill(x + 3, rowTop, x + 5, rowTop + rowHeight, GOLD);
            graphics.drawString(font, font.plainSubstrByWidth(player.name(), columnWidth - 78), x + 7, textY, TEXT);
            graphics.drawCenteredString(font, Integer.toString(player.kills()), killsX, textY, TEXT);
            graphics.drawCenteredString(font, Integer.toString(player.deaths()), deathsX, textY, TEXT);
        }
    }

    private void drawScaledCentered(GuiGraphics graphics, Component text, int x, int y, int color, float scale) {
        graphics.pose().pushPose();
        graphics.pose().translate(x, y, 0);
        graphics.pose().scale(scale, scale, 1);
        graphics.drawCenteredString(font, text, 0, 0, color);
        graphics.pose().popPose();
    }

    private int outcomeColor() {
        return viewerTeam < 0 ? teamColor(result.winner()) : viewerTeam == result.winner() ? GOLD : 0xFFFF837F;
    }

    private static int teamColor(int team) { return ControlMode.TEAMS.get(team).accentColor(); }

    private static Component teamName(int team) {
        return Component.translatable(ControlMode.TEAMS.get(team).displayNameKey());
    }

    private static Component label(String key, Object... arguments) {
        return Component.translatable("screen.cdp_control.result." + key, arguments);
    }
}
