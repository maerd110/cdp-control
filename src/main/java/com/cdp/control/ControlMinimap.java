package com.cdp.control;

import com.cdp.codpattern.client.gui.minimap.MinimapClient;
import com.cdp.codpattern.client.gui.minimap.MinimapData;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import java.util.List;

final class ControlMinimap {
    private static final ResourceLocation SOURCE = ResourceLocation.fromNamespaceAndPath(CdpControl.ID, "objectives");
    private static final MinimapData.Style A = new MinimapData.Style(0xFF96E3DC, 1f, 0, false, false);
    private static final MinimapData.Style B = new MinimapData.Style(0xFFDDC2FC, 1f, 0, false, false);

    private ControlMinimap() {}

    static void show(MinimapClient.Session session, ControlObjectives objectives) {
        MinimapClient.show(SOURCE, session, arena(objectives.mapArea()));
        MinimapClient.submit(SOURCE, session, layer(objectives.a(), objectives.b()));
    }

    static void hide(MinimapClient.Session session) {
        MinimapClient.clearLayer(SOURCE, session);
        MinimapClient.hide(SOURCE, session);
    }

    static MinimapData.Arena arena(AreaData area) {
        var bounds = area.getBlockInclusiveAABB();
        return new MinimapData.Arena((int) bounds.minX, (int) bounds.minZ, (int) bounds.maxX, (int) bounds.maxZ);
    }

    static MinimapData.Layer layer(AreaData a, AreaData b) {
        return new MinimapData.Layer(false, List.of(marker(a, ControlMode.SITE_A, A),
                marker(b, ControlMode.SITE_B, B)), null);
    }

    private static MinimapData.Marker marker(AreaData area, String label, MinimapData.Style style) {
        var center = area.getBlockInclusiveAABB().getCenter();
        // Keep the same precision as the optional UAV layer for coincident objective markers.
        return new MinimapData.Marker(MinimapData.OBJECTIVE, (float) center.x, (float) center.z,
                0, Component.literal(label), style);
    }
}
