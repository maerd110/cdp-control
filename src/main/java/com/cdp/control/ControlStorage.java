package com.cdp.control;

import com.cdp.codpattern.app.match.persistence.CommonModeMapData;
import com.cdp.codpattern.app.match.persistence.MapDefinitionCodec;
import com.cdp.codpattern.app.match.persistence.ModeMapMutationProvider;
import com.cdp.codpattern.config.storage.MapStorageRegistration;
import com.cdp.codpattern.compat.fpsmatch.map.FpsMatchMapRegistry;
import com.google.gson.JsonObject;
import com.mojang.logging.LogUtils;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import com.phasetranscrystal.fpsmatch.core.data.SpawnPointData;
import com.phasetranscrystal.fpsmatch.core.data.save.FPSMDataManager;
import com.phasetranscrystal.fpsmatch.core.data.save.SaveHolder;
import com.phasetranscrystal.fpsmatch.core.event.RegisterFPSMSaveDataEvent;
import com.phasetranscrystal.fpsmatch.core.map.BaseMap;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraftforge.server.ServerLifecycleHooks;

import java.util.List;
import java.util.Optional;

final class ControlStorage implements ModeMapMutationProvider {
    static final ControlStorage INSTANCE = new ControlStorage();

    record Definition(String gameType, String mapName, ResourceLocation dimension, AreaData bounds,
                      List<SpawnPointData> attackSpawns, List<SpawnPointData> defenseSpawns,
                      Optional<AreaData> a, Optional<AreaData> b, Optional<SpawnPointData> exit) {
        static final Codec<Definition> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.STRING.fieldOf("gameType").forGetter(Definition::gameType),
                Codec.STRING.fieldOf("mapName").forGetter(Definition::mapName),
                ResourceLocation.CODEC.fieldOf("levelName").forGetter(Definition::dimension),
                AreaData.CODEC.fieldOf("areaData").forGetter(Definition::bounds),
                SpawnPointData.CODEC.listOf().fieldOf("attackSpawns").forGetter(Definition::attackSpawns),
                SpawnPointData.CODEC.listOf().fieldOf("defenseSpawns").forGetter(Definition::defenseSpawns),
                AreaData.CODEC.optionalFieldOf("A").forGetter(Definition::a),
                AreaData.CODEC.optionalFieldOf("B").forGetter(Definition::b),
                SpawnPointData.CODEC.optionalFieldOf("endtp").forGetter(Definition::exit)
        ).apply(i, Definition::new));

        Definition {
            if (!ControlMode.TYPE.equals(gameType)) throw new IllegalArgumentException("Expected a Control map");
            attackSpawns = List.copyOf(attackSpawns);
            defenseSpawns = List.copyOf(defenseSpawns);
            ControlLayout.validate(dimension, bounds, attackSpawns, defenseSpawns, a.orElse(null), b.orElse(null));
        }
    }

    static void register(RegisterFPSMSaveDataEvent event) {
        SaveHolder<Definition> holder = new SaveHolder.Builder<>(Definition.CODEC)
                .withReadHandler(ControlStorage::load)
                .withWriteHandler(manager -> FpsMatchMapRegistry.listMaps(ControlMode.TYPE)
                        .forEach(map -> INSTANCE.save(map, manager)))
                .isGlobal(false)
                .build();
        event.registerMapData(Definition.class,
                new MapStorageRegistration(ControlMode.TYPE, CdpControl.ID, "control",
                        List.of(), json -> MapDefinitionCodec.decode(Definition.CODEC, json), null), holder);
    }

    private static void load(Definition definition) {
        ServerLevel level = ServerLifecycleHooks.getCurrentServer()
                .getLevel(ResourceKey.create(Registries.DIMENSION, definition.dimension()));
        if (level == null) {
            LogUtils.getLogger().warn("Control map {} has unavailable dimension {}",
                    definition.mapName(), definition.dimension());
            return;
        }
        FpsMatchMapRegistry.register(ControlMode.TYPE, INSTANCE.instantiate(level, definition));
    }

    @Override public String gameType() { return ControlMode.TYPE; }

    @Override public BaseMap createMap(ServerLevel level, CommonModeMapData common, Object payload) {
        Definition data = (Definition) payload;
        ControlMap map = new ControlMap(level, common.mapName(), common.areaData());
        map.layout().load(data);
        return map;
    }

    private BaseMap instantiate(ServerLevel level, Definition data) {
        if (!level.dimension().location().equals(data.dimension())) {
            throw new IllegalArgumentException("Control map dimension mismatch");
        }
        return createMap(level, new CommonModeMapData(1, gameType(), data.mapName(),
                data.dimension().toString(), data.bounds(), data.exit()), data);
    }

    @Override public Object capturePayload(BaseMap map) { return ((ControlMap) map).layout().definition(); }
    @Override public void applyPayload(BaseMap map, Object payload) {
        ((ControlMap) map).layout().load((Definition) payload);
    }
    @Override public void save(BaseMap map, FPSMDataManager manager) {
        manager.saveData((Definition) capturePayload(map), map.getMapName(), true);
    }
    @Override public FPSMDataManager.DeleteStatus delete(String mapName, FPSMDataManager manager) {
        return manager.deleteData(Definition.class, mapName);
    }
    @Override public JsonObject captureDefinition(BaseMap map) {
        return MapDefinitionCodec.encode(Definition.CODEC, (Definition) capturePayload(map));
    }
    @Override public BaseMap createRenamed(ServerLevel level, JsonObject definition, String newName) {
        return instantiate(level, MapDefinitionCodec.decode(Definition.CODEC,
                MapDefinitionCodec.withName(definition, newName)));
    }
    @Override public void retire(BaseMap map) { map.getMapTeams().retireCreatedScoreboardTeams(); }
}
