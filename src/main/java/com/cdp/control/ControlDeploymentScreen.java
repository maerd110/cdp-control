package com.cdp.control;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;

import java.util.ArrayList;
import java.util.List;

import static com.cdp.control.ControlDeploymentTool.message;

@OnlyIn(Dist.CLIENT)
final class ControlDeploymentScreen extends Screen {
    private final ControlDeploymentNetwork.View view;
    private EditBox name;
    private int left;
    private int top;
    private int panelWidth;
    private int panelHeight;
    private int extraHeight;
    private int spawnPage;
    private BlockPos selectedSpawn;
    private Button previousPage;
    private Button nextPage;
    private Button removeSpawn;
    private final List<Button> spawnRows = new ArrayList<>();

    private ControlDeploymentScreen(ControlDeploymentNetwork.View view) {
        super(message("title"));
        this.view = view;
    }

    static void open(ControlDeploymentNetwork.View view) {
        Minecraft.getInstance().setScreen(new ControlDeploymentScreen(view));
    }

    @Override protected void init() {
        panelWidth = Math.min(356, width - 16);
        int rows = view.layer().spawn() ? Math.max(1, Math.min(4, (height - 216) / 20)) : 0;
        extraHeight = rows * 20;
        panelHeight = 208 + extraHeight;
        left = (width - panelWidth) / 2;
        top = (height - panelHeight) / 2;
        name = new EditBox(font, left + 12, top + 42, panelWidth - 90, 20, message("name"));
        name.setMaxLength(100);
        name.setValue(view.mapName());
        addRenderableWidget(name);
        button(message("load"), left + panelWidth - 72, top + 42, 60,
                () -> request(ControlDeploymentTool.Action.SELECT, view.layer()));

        int column = (panelWidth - 32) / 3;
        ControlDeploymentTool.Layer[] layers = ControlDeploymentTool.Layer.values();
        for (int i = 0; i < layers.length; i++) {
            ControlDeploymentTool.Layer layer = layers[i];
            Button button = button(layer.title(), left + 12 + (column + 4) * (i % 3),
                    top + 84 + 23 * (i / 3), column,
                    () -> request(ControlDeploymentTool.Action.SELECT, layer));
            button.active = layer != view.layer();
        }

        if (view.layer().box()) {
            button(message("mark_first"), left + 12, top + 147, column,
                    () -> request(ControlDeploymentTool.Action.FIRST, view.layer()));
            button(message("mark_second"), left + 16 + column, top + 147, column,
                    () -> request(ControlDeploymentTool.Action.SECOND, view.layer()));
            button(message("reset_corners"), left + 20 + 2 * column, top + 147, column,
                    () -> request(ControlDeploymentTool.Action.CLEAR_DRAFT, view.layer()));
        }
        spawnRows.clear();
        if (view.layer().spawn()) {
            for (int i = 0; i < rows; i++) {
                int row = i;
                spawnRows.add(addRenderableWidget(Button.builder(Component.empty(), ignored -> selectSpawn(row))
                        .bounds(left + 12, top + 146 + i * 20, panelWidth - 24, 18).build()));
            }
            previousPage = button(Component.literal("‹"), left + 12, top + 147 + extraHeight, 24,
                    () -> { spawnPage--; refreshSpawns(); });
            nextPage = button(Component.literal("›"), left + panelWidth - 36, top + 147 + extraHeight, 24,
                    () -> { spawnPage++; refreshSpawns(); });
        }

        int actionsY = top + 176 + extraHeight;
        Component save = message(view.layer().spawn() ? "add_spawn" : view.layer() == ControlDeploymentTool.Layer.EXIT
                ? "set_exit" : view.layer() == ControlDeploymentTool.Layer.BOUNDS ? "create" : "save_area");
        button(save, left + 12, actionsY, column,
                () -> request(ControlDeploymentTool.Action.APPLY, view.layer()));
        if (view.layer().spawn()) {
            removeSpawn = button(message("remove_spawn"), left + 16 + column, actionsY, column,
                    () -> ControlDeploymentNetwork.submit(new ControlDeploymentNetwork.Request(
                            ControlDeploymentTool.Action.REMOVE, view.layer(), view.mapName(), selectedSpawn)));
            name.setResponder(ignored -> refreshSpawns());
            refreshSpawns();
        } else if (view.layer() != ControlDeploymentTool.Layer.BOUNDS) {
            button(message("clear_layer"), left + 16 + column, actionsY, column,
                    () -> request(ControlDeploymentTool.Action.REMOVE, view.layer()));
        }
        button(message("close"), left + 20 + 2 * column, actionsY, column, this::onClose);
    }

    private int spawnPages() {
        return Math.max(1, (view.spawns().size() + spawnRows.size() - 1) / spawnRows.size());
    }

    private void selectSpawn(int row) {
        if (!name.getValue().trim().equals(view.mapName())) return;
        selectedSpawn = view.spawns().get(spawnPage * spawnRows.size() + row);
        refreshSpawns();
    }

    private void refreshSpawns() {
        spawnPage = Math.min(spawnPage, spawnPages() - 1);
        boolean loaded = name.getValue().trim().equals(view.mapName());
        for (int i = 0; i < spawnRows.size(); i++) {
            Button button = spawnRows.get(i);
            int index = spawnPage * spawnRows.size() + i;
            button.visible = index < view.spawns().size();
            button.active = loaded && button.visible;
            if (button.visible) {
                BlockPos pos = view.spawns().get(index);
                button.setMessage(Component.literal((pos.equals(selectedSpawn) ? "▶ " : "") + (index + 1)
                        + ".  " + pos.toShortString()));
            }
        }
        previousPage.active = spawnPage > 0;
        nextPage.active = spawnPage + 1 < spawnPages();
        removeSpawn.active = loaded && selectedSpawn != null;
    }

    private Button button(Component label, int x, int y, int buttonWidth, Runnable action) {
        return addRenderableWidget(Button.builder(label, ignored -> action.run()).bounds(x, y, buttonWidth, 20).build());
    }

    private void request(ControlDeploymentTool.Action action, ControlDeploymentTool.Layer layer) {
        ControlDeploymentNetwork.submit(new ControlDeploymentNetwork.Request(action, layer, name.getValue()));
    }

    @Override public boolean isPauseScreen() { return false; }

    @Override public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        graphics.fill(left, top, left + panelWidth, top + panelHeight, 0xff162129);
        graphics.fill(left, top, left + panelWidth, top + 3, 0xffefa851);
        graphics.drawString(font, title, left + 12, top + 12, 0xffffcf8a);
        graphics.drawString(font, message("name"), left + 12, top + 30, 0xffe6e6e6);
        line(graphics, view.summary(), top + 68, 0xffb8c9d4);
        Component instructions = view.layer().box()
                ? Component.translatable("deploy.cdp_control.corners", coordinate(view.first()), coordinate(view.second()))
                : message("stand_at_point");
        line(graphics, instructions, top + 133, 0xffc9e2f4);
        if (view.layer().spawn()) {
            Component page = view.spawns().isEmpty() ? message("no_spawns")
                    : Component.translatable("deploy.cdp_control.spawn_page", spawnPage + 1, spawnPages());
            graphics.drawCenteredString(font, page, width / 2, top + 153 + extraHeight, 0xffc9e2f4);
        } else if (view.layer() == ControlDeploymentTool.Layer.EXIT) {
            line(graphics, view.exit(), top + 154, 0xff95f777);
        }
        Component footer = view.status().getString().isEmpty() && view.layer().box() ? message("world_selection") : view.status();
        if (!footer.getString().isEmpty()) line(graphics, footer, top + 198 + extraHeight, 0xffffcf8a);
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    private void line(GuiGraphics graphics, Component text, int y, int color) {
        graphics.drawString(font, font.plainSubstrByWidth(text.getString(), panelWidth - 24), left + 12, y, color);
    }

    private String coordinate(BlockPos point) { return point == null ? "—" : point.toShortString(); }
}
