package com.makar.utopia.tutorial;

/** Client-only logical state, no Forge dependency. Pending observations are not authoritative. */
public final class TutorialProgress {
    private boolean known,available,enabled;
    private int confirmed,pending;
    public void reset() { known=available=enabled=false; confirmed=pending=0; }
    public void contextChanged() { known=available=false; }
    public void accept(boolean available,boolean enabled,int done) {
        if (!TutorialRules.validSnapshot(done)) throw new IllegalArgumentException("Invalid tutorial snapshot");
        this.known=true;
        this.available=available;
        this.enabled=enabled && available;
        if (!available) return;
        confirmed=done;
        pending &= ~confirmed;
        if (!this.enabled) pending=0;
    }
    public boolean observe(TutorialRules.Step step) {
        if (!active() || !step.client || step.retired() || TutorialRules.done(effective(),step)) return false;
        pending |= step.bit;
        return true;
    }
    public boolean known() { return known; }
    public boolean active() { return available && enabled; }
    public int pending() { return pending; }
    public int confirmed() { return confirmed; }
    public int effective() { return confirmed | pending; }
    public TutorialRules.Step next(boolean tablet) {
        return active()?TutorialRules.next(effective(),tablet):null;
    }
}
