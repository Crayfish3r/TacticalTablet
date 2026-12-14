package com.makar.utopia.boundary;

public final class WaveScheduleProbe {
    public static void main(String[] args) {
        var pier = new WaveSchedule(2000);
        var factory = new WaveSchedule(2000);
        expect(pier.remaining(2000) == 1600 && factory.remaining(2000) == 1600, "shared three-minute clock");
        expect(!pier.advance(3599, 0, 4) && !pier.needsDefender(0, 4), "no early spawn");
        expect(pier.advance(3600, 2, 4) && factory.advance(3600, 6, 6), "both deadlines advance");
        expect(!factory.needsDefender(6, 6) && !factory.needsDefender(5, 6), "full zone skips this wave");
        expect(pier.needsDefender(2, 4), "pending slots survive failed placement");
        pier.spawned();
        expect(pier.needsDefender(3, 4), "one confirmation consumes one slot");
        pier.spawned();
        expect(!pier.needsDefender(4, 4) && !pier.needsDefender(3, 4), "no continuous replacement between waves");
        expect(factory.advance(7200, 0, 6), "next wave follows in exactly three minutes");
        for (int i = 0; i < 6; i++) {
            expect(factory.needsDefender(i, 6), "factory receives six slots");
            factory.spawned();
        }
        expect(!factory.needsDefender(6, 6) && !factory.needsDefender(5, 6), "factory capacity");
        expect(new WaveSchedule(7600).remaining(7600) == 3200, "restart retains the world-time boundary");
        System.out.println("WAVE_SCHEDULE_PROBE PASSED");
    }

    private static void expect(boolean accepted, String scenario) {
        if (!accepted) throw new AssertionError(scenario);
    }
}
