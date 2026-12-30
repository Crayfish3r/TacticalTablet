package com.makar.utopia.boundary;

public final class ZoneTimersProbe {
    public static void main(String[] args) {
        var t=new ZoneTimers(0);
        t.observe(0,CityZone.NEUTRAL);
        t.observe(90_000,CityZone.PORT);
        expect(t.remaining()==150_000,"shared elapsed time");
        t.observe(100_000,CityZone.TISHINA);
        t.observe(119_000,CityZone.NEUTRAL);
        expect(t.remaining()==1000,"shorter limit on return");
        t.observe(120_000,CityZone.PORT);
        expect(t.locked(),"expire before crossing the border");
        t.observe(120_000,CityZone.HILL);
        t.observe(239_999,CityZone.NEUTRAL);
        expect(t.locked(),"brief sanctuary visit");
        t.observe(240_000,CityZone.CAMP);
        t.observe(360_000,CityZone.PORT);
        expect(t.remaining()==240_000,"continuous recovery");
        t.observe(360_000,CityZone.RED);
        t.observe(360_000,CityZone.TISHINA);
        expect(t.locked(),"same-tick teleport");
        t.tagCombat(360_000);
        t.observe(360_000,CityZone.HILL);
        expect(t.protectedNow() && t.inCombat(),"sanctuary during combat");
        var restored=new ZoneTimers(0);
        restored.resume(t.spent(),t.locked(),t.combatRemaining(380_000),0);
        restored.observe(0,CityZone.HILL);
        restored.observe(189_999,CityZone.HILL);
        expect(restored.locked(),"offline pause and combat excluded from recovery");
        restored.observe(190_000,CityZone.NEUTRAL);
        expect(restored.remaining()==120_000,"recovered after combat");
        restored.observe(190_000,CityZone.OUTSIDE);
        restored.observe(190_000,CityZone.PORT);
        expect(restored.locked(),"dimension change");
    }

    private static void expect(boolean ok,String scenario) {
        if (!ok) throw new AssertionError(scenario);
    }
}
