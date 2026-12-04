package com.cdp.control;

import com.cdp.codpattern.app.match.GameModeRuntimeProvider;
import com.cdp.codpattern.app.match.ModeRoomHandle;
import com.cdp.codpattern.app.match.editor.ModeEndTeleportSupport;
import com.cdp.codpattern.app.match.extension.ModeModule;
import com.cdp.codpattern.app.match.extension.ModeHeldToolPreviewContributor;
import com.cdp.codpattern.app.match.model.ClientModePresentation;
import com.cdp.codpattern.app.match.model.GameModeDefinition;
import com.cdp.codpattern.app.match.model.JoinPolicy;
import com.cdp.codpattern.app.match.model.LifecycleKind;
import com.cdp.codpattern.app.match.model.ModeCapability;
import com.cdp.codpattern.app.match.model.ModeFamily;
import com.cdp.codpattern.app.match.model.ScoreboardKind;
import com.cdp.codpattern.app.match.model.TeamDescriptor;
import com.cdp.codpattern.app.match.model.TeamPolicy;
import com.cdp.codpattern.compat.fpsmatch.map.FpsMatchMapRegistry;
import com.phasetranscrystal.fpsmatch.core.FPSMCore;
import com.phasetranscrystal.fpsmatch.core.data.AreaData;
import com.phasetranscrystal.fpsmatch.core.map.BaseMap;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

final class ControlMode implements ModeModule, GameModeRuntimeProvider {
    static final ControlMode INSTANCE = new ControlMode();
    static final String TYPE = "control";
    static final String TITLE = "mode.cdp_control";
    static final String RED = "red";
    static final String BLUE = "blue";
    static final String SITE_A = "A";
    static final String SITE_B = "B";
    static final List<TeamDescriptor> TEAMS = List.of(
            new TeamDescriptor(RED, "team.cdp_control.red", "team.cdp_control.red", 0xffee6261),
            new TeamDescriptor(BLUE, "team.cdp_control.blue", "team.cdp_control.blue", 0xff58adff));
    static final List<String> TEAM_NAMES = List.of(RED, BLUE);

    @Override public ResourceLocation id() { return new ResourceLocation(CdpControl.ID, TYPE); }
    @Override public String gameType() { return TYPE; }
    @Override public List<ModeHeldToolPreviewContributor> heldToolPreviewContributors() {
        return List.of(ControlDeploymentPreview.INSTANCE);
    }

    @Override
    public List<GameModeDefinition> definitions() {
        return List.of(new GameModeDefinition(TYPE, List.of("cdp_control"), TITLE, "room.cdp_control",
                "/cdpcontrol deploy", TEAMS, ModeFamily.PVP_TEAM, TeamPolicy.FIXED_TEAMS,
                JoinPolicy.MODE_DEFINED, LifecycleKind.WAITING_START_PLAYING_ENDED, ScoreboardKind.TEAM_SCORE,
                Set.of(ModeCapability.TEAM_SELECTION, ModeCapability.READY_STATE, ModeCapability.START_VOTE, ModeCapability.END_VOTE,
                        ModeCapability.ROUND_START_SPAWNS, ModeCapability.MATCH_END_TELEPORT),
                Optional.of(this), Optional.of(ControlStorage.INSTANCE), Optional.of(ModeEndTeleportSupport.schema()),
                Optional.of(new ClientModePresentation((ResourceLocation) null, 0, 0, 0xffffa955,
                        "mode.cdp_control.description", ""))));
    }

    @Override public ControlMap createMap(ServerLevel level, String name, AreaData area) {
        return new ControlMap(level, name, area);
    }

    @Override public Optional<ModeRoomHandle> roomHandle(BaseMap map) {
        return map instanceof ControlMap control ? Optional.of(control.roomHandle()) : Optional.empty();
    }

    @Override public Stream<ModeRoomHandle> listRoomHandles() {
        if (!FPSMCore.initialized()) return Stream.empty();
        return FpsMatchMapRegistry.listMaps(TYPE).stream().flatMap(map -> roomHandle(map).stream());
    }
}
