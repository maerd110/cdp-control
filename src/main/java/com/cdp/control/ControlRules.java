package com.cdp.control;

final class ControlRules {
    static final int TICKS_PER_SECOND = 20;
    static final int ROUND_TICKS = 90 * TICKS_PER_SECOND;
    static final int BONUS_TICKS = 60 * TICKS_PER_SECOND;
    static final int TEAM_LIMIT = 6;
    static final int TEAM_LIVES = 30;
    static final int ROUNDS_TO_WIN = 3;
    static final int SEGMENT_TICKS = 10 * TICKS_PER_SECOND;
    static final int FULL_CAPTURE = 3 * SEGMENT_TICKS;

    enum Outcome { PLAYING, ATTACK_CAPTURE, ATTACK_ELIMINATION, DEFEND_ELIMINATION, DEFEND_TIME, DRAW }
    enum SiteStatus { IDLE, CAPTURING, DEFENDING, CONTESTED, CAPTURED }

    record Occupancy(int attackers, int defenders) {}

    static final class Site {
        private int progress;
        private SiteStatus status = SiteStatus.IDLE;

        int progress() { return progress; }
        int segments() { return progress / SEGMENT_TICKS; }
        boolean captured() { return progress == FULL_CAPTURE; }
        SiteStatus status() { return status; }

        void tick(Occupancy occupancy) {
            if (captured()) return;
            int attackers = occupancy.attackers();
            int defenders = occupancy.defenders();
            if (attackers > 0 && defenders > 0) {
                status = SiteStatus.CONTESTED;
            } else if (attackers > 0) {
                progress = Math.min(FULL_CAPTURE, progress + Math.min(3, attackers));
                status = captured() ? SiteStatus.CAPTURED : SiteStatus.CAPTURING;
            } else if (defenders > 0) {
                progress = Math.max(segments() * SEGMENT_TICKS, progress - 1);
                status = SiteStatus.DEFENDING;
            } else {
                status = SiteStatus.IDLE;
            }
        }
    }

    static final class Round {
        private final Site a = new Site();
        private final Site b = new Site();
        private final int[] respawns = { TEAM_LIVES, TEAM_LIVES };
        private int ticks = ROUND_TICKS;
        private boolean paused;
        private Outcome outcome = Outcome.PLAYING;

        Site a() { return a; }
        Site b() { return b; }
        int ticks() { return ticks; }
        boolean paused() { return paused; }
        int respawns(int team) { return respawns[team]; }

        boolean claimRespawn(int team) {
            if (outcome != Outcome.PLAYING || respawns[team] == 0) return false;
            respawns[team]--;
            return true;
        }

        Outcome tick(Occupancy atA, Occupancy atB, boolean attackRemains, boolean defenseRemains) {
            if (outcome != Outcome.PLAYING) return outcome;
            if (!attackRemains && !defenseRemains) return outcome = Outcome.DRAW;
            if (!attackRemains) return outcome = Outcome.DEFEND_ELIMINATION;
            if (!defenseRemains) return outcome = Outcome.ATTACK_ELIMINATION;

            boolean hadCapture = a.captured() || b.captured();
            paused = advancing(a, atA) || advancing(b, atB);
            a.tick(atA);
            b.tick(atB);
            if (a.captured() && b.captured()) return outcome = Outcome.ATTACK_CAPTURE;
            if (!hadCapture && (a.captured() || b.captured())) ticks += BONUS_TICKS;
            if (!paused && --ticks == 0) outcome = Outcome.DEFEND_TIME;
            return outcome;
        }

        private boolean advancing(Site site, Occupancy occupancy) {
            return !site.captured() && occupancy.attackers() > 0 && occupancy.defenders() == 0;
        }
    }
}
