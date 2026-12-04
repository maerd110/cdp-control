package com.cdp.control;

import com.cdp.codpattern.app.match.editor.ModeEndTeleportSupport;
import com.cdp.codpattern.app.match.port.ModeMapEditPort;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointData;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

final class ControlLayout {
    private final ControlMap map;
    private final ModeMapEditPort endEditor;
    private List<SpawnPointData> attackSpawns = List.of();
    private List<SpawnPointData> defenseSpawns = List.of();
    private AreaData a;
    private AreaData b;
    private SpawnPointData exit;

    ControlLayout(ControlMap map) {
        this.map = map;
        endEditor = ModeEndTeleportSupport.editor(this::exit, this::setExit);
    }

    ModeMapEditPort endEditor() { return endEditor; }
    Optional<SpawnPointData> exit() { return Optional.ofNullable(exit); }
    void setExit(SpawnPointData point) { exit = point; }
    List<SpawnPointData> spawns(boolean attack) { return attack ? attackSpawns : defenseSpawns; }
    boolean ready() { return a != null && b != null && !attackSpawns.isEmpty() && !defenseSpawns.isEmpty(); }

    ControlStorage.Definition definition() {
        return new ControlStorage.Definition(ControlMode.TYPE, map.getMapName(), dimension(),
                map.getMapArea(), attackSpawns, defenseSpawns, Optional.ofNullable(a),
                Optional.ofNullable(b), exit());
    }

    void load(ControlStorage.Definition data) {
        if (!dimension().equals(data.dimension()) || !map.getMapArea().equals(data.bounds())) {
            throw new IllegalArgumentException("Deployment does not match the map");
        }
        attackSpawns = data.attackSpawns();
        defenseSpawns = data.defenseSpawns();
        a = data.a().orElse(null);
        b = data.b().orElse(null);
        exit = data.exit().orElse(null);
    }

    boolean addSpawn(boolean attack, SpawnPointData point) {
        if (!validSpawn(dimension(), map.getMapArea(), point)) return false;
        List<SpawnPointData> points = new ArrayList<>(spawns(attack));
        if (points.size() >= 64 || points.stream().anyMatch(p -> p.getPosition().equals(point.getPosition()))) return false;
        points.add(point);
        setSpawns(attack, points);
        return true;
    }

    boolean removeSpawn(boolean attack, BlockPos position) {
        List<SpawnPointData> points = spawns(attack).stream()
                .filter(p -> !p.getPosition().equals(position)).toList();
        if (points.size() == spawns(attack).size()) return false;
        setSpawns(attack, points);
        return true;
    }

    private void setSpawns(boolean attack, List<SpawnPointData> points) {
        if (attack) attackSpawns = List.copyOf(points);
        else defenseSpawns = List.copyOf(points);
    }

    AreaData area(String key) { return ControlMode.SITE_A.equals(key) ? a : b; }

    boolean setArea(String key, AreaData area) {
        boolean first = ControlMode.SITE_A.equals(key);
        if (area != null && (!within(map.getMapArea(), area) || overlap(area, first ? b : a))) return false;
        if (first) a = area;
        else b = area;
        return true;
    }

    private ResourceLocation dimension() { return map.getServerLevel().dimension().location(); }

    static void validate(ResourceLocation dimension, AreaData bounds, List<SpawnPointData> attack,
                         List<SpawnPointData> defense, AreaData a, AreaData b) {
        if (!Level.isInSpawnableBounds(bounds.pos1()) || !Level.isInSpawnableBounds(bounds.pos2())
                || a != null && !within(bounds, a) || b != null && !within(bounds, b) || overlap(a, b)
                || !attack.stream().allMatch(point -> validSpawn(dimension, bounds, point))
                || !defense.stream().allMatch(point -> validSpawn(dimension, bounds, point))) {
            throw new IllegalArgumentException("Control deployment has overlapping or out-of-bounds locations");
        }
    }

    private static boolean validSpawn(ResourceLocation dimension, AreaData bounds, SpawnPointData point) {
        return dimension.equals(point.getDimension().location()) && Level.isInSpawnableBounds(point.getPosition())
                && Float.isFinite(point.getYaw()) && Float.isFinite(point.getPitch())
                && bounds.getBlockInclusiveAABB().contains(point.getX() + 0.5, point.getY(), point.getZ() + 0.5);
    }

    private static boolean within(AreaData bounds, AreaData area) {
        AABB outer = bounds.getBlockInclusiveAABB();
        AABB inner = area.getBlockInclusiveAABB();
        return inner.minX >= outer.minX && inner.maxX <= outer.maxX
                && inner.minY >= outer.minY && inner.maxY <= outer.maxY
                && inner.minZ >= outer.minZ && inner.maxZ <= outer.maxZ;
    }

    private static boolean overlap(AreaData a, AreaData b) {
        return a != null && b != null && a.getBlockInclusiveAABB().intersects(b.getBlockInclusiveAABB());
    }
}
