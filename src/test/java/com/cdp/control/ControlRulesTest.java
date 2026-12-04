package com.cdp.control;

final class ControlRulesTest {
    private static final ControlRules.Occupancy EMPTY = new ControlRules.Occupancy(0, 0);
    private static final ControlRules.Occupancy ATTACK = new ControlRules.Occupancy(1, 0);
    private static final ControlRules.Occupancy DEFEND = new ControlRules.Occupancy(0, 2);
    private static final ControlRules.Occupancy CONTESTED = new ControlRules.Occupancy(2, 1);

    public static void main(String[] args) {
        verifiesClockAndCheckpoints();
        verifiesFirstCaptureAddsTimeOnlyOnce();
        verifiesTeamRespawnsAndWinConditions();
        System.out.println("Control rules checks passed");
    }

    private static void verifiesClockAndCheckpoints() {
        var round = new ControlRules.Round();
        step(round, ControlRules.SEGMENT_TICKS + 40, ATTACK, EMPTY);
        require(round.ticks() == 1_800 && round.paused(), "active capture pauses the timer");
        require(round.a().segments() == 1, "one segment must be secured");

        step(round, 20, CONTESTED, EMPTY);
        require(round.a().progress() == ControlRules.SEGMENT_TICKS + 40, "contested site does not change");
        require(round.a().status() == ControlRules.SiteStatus.CONTESTED, "contested status");
        require(round.ticks() == 1_780 && !round.paused(), "contested site alone does not pause the timer");

        step(round, 20, CONTESTED, ATTACK);
        require(round.ticks() == 1_780 && round.paused(), "other advancing site pauses the timer");
        require(round.b().progress() == 20, "sites progress independently");
        step(round, 100, DEFEND, EMPTY);
        require(round.a().progress() == ControlRules.SEGMENT_TICKS, "secured segment cannot be reverted");
        require(round.b().progress() == 20, "empty site cannot be reverted");
    }

    private static void verifiesFirstCaptureAddsTimeOnlyOnce() {
        var round = new ControlRules.Round();
        step(round, 100, EMPTY, EMPTY);
        step(round, ControlRules.FULL_CAPTURE, ATTACK, EMPTY);
        require(round.a().captured() && round.ticks() == 2_900, "first capture adds exactly 60 seconds");
        step(round, 70, ATTACK, EMPTY);
        require(round.ticks() == 2_830, "standing at captured site does not stop the clock");
        step(round, 70, DEFEND, EMPTY);
        require(round.a().captured(), "completed site stays locked");
        step(round, ControlRules.FULL_CAPTURE - 1, EMPTY, ATTACK);
        int timeAtCapture = round.ticks();
        require(round.tick(EMPTY, ATTACK, true, true) == ControlRules.Outcome.ATTACK_CAPTURE,
                "capturing both sites wins the round");
        require(round.ticks() == timeAtCapture, "second capture does not add another bonus");

        var simultaneous = new ControlRules.Round();
        step(simultaneous, ControlRules.FULL_CAPTURE - 1, ATTACK, ATTACK);
        require(simultaneous.tick(ATTACK, ATTACK, true, true) == ControlRules.Outcome.ATTACK_CAPTURE,
                "both sites may finish on the same tick");
    }

    private static void verifiesTeamRespawnsAndWinConditions() {
        var round = new ControlRules.Round();
        for (int i = 0; i < 30; i++) require(round.claimRespawn(0), "each of the 30 shared respawns is available");
        require(!round.claimRespawn(0) && round.respawns(0) == 0, "31st respawn is rejected");
        require(round.respawns(1) == 30, "teams keep independent pools");
        require(round.tick(EMPTY, EMPTY, true, true) == ControlRules.Outcome.PLAYING, "a living player can keep fighting at zero");
        require(round.tick(EMPTY, EMPTY, false, true) == ControlRules.Outcome.DEFEND_ELIMINATION, "attack team wiped");
        require(new ControlRules.Round().tick(EMPTY, EMPTY, true, false) == ControlRules.Outcome.ATTACK_ELIMINATION,
                "defense team wiped");
        require(new ControlRules.Round().tick(EMPTY, EMPTY, false, false) == ControlRules.Outcome.DRAW, "simultaneous wipe");

        var timeout = new ControlRules.Round();
        step(timeout, ControlRules.ROUND_TICKS - 1, EMPTY, EMPTY);
        require(timeout.tick(CONTESTED, EMPTY, true, true) == ControlRules.Outcome.DEFEND_TIME,
                "defense wins when no capture is advancing and the clock expires");
    }

    private static void step(ControlRules.Round round, int ticks, ControlRules.Occupancy a, ControlRules.Occupancy b) {
        for (int i = 0; i < ticks; i++) {
            require(round.tick(a, b, true, true) == ControlRules.Outcome.PLAYING, "unexpected early round end");
        }
    }

    private static void require(boolean value, String reason) {
        if (!value) throw new AssertionError(reason);
    }
}
