package com.makar.utopia.tutorial;

import static com.makar.utopia.tutorial.NewPlayerRules.*;
import static com.makar.utopia.tutorial.StoryRules.Phase;

/** Standalone: javac --release 17, no world or Forge needed. */
public final class NewPlayerStage05Probe {
    private static int checks;
    private static void check(boolean ok) { checks++; if (!ok) throw new AssertionError("check "+checks); }
    public static void main(String[] args) {
        for (var phase:Phase.values()) for (boolean valid:new boolean[]{false,true})
            for (boolean newStory:new boolean[]{false,true}) for (boolean legacyDone:new boolean[]{false,true}) {
                var expected=!valid?Status.UNKNOWN:!newStory?(legacyDone?Status.COMPLETE:Status.TRAINING):
                    !phase.persisted()?Status.UNKNOWN:phase==Phase.DONE?Status.COMPLETE:Status.TRAINING;
                check(status(valid,newStory,phase,legacyDone)==expected);
            }
        check(status(true,true,Phase.INTRO,false)==Status.TRAINING);
        check(status(true,true,Phase.DONE,false)==Status.COMPLETE);
        check(status(true,true,null,true)==Status.UNKNOWN);
        check(status(true,false,Phase.LEGACY,true)==Status.COMPLETE);
        for (boolean a:new boolean[]{false,true}) for (boolean b:new boolean[]{false,true}) check(pvpBlocked(a,b)==(a||b));
        for (int i=0;i<10000;i++) {
            float amount=i/10f;
            check(npcDamage(amount,false)==amount);
            check(Math.abs(npcDamage(amount,true)-amount*0.1f)<0.0001f);
        }
        var first=new java.util.UUID(0,1); var second=new java.util.UUID(0,2);
        check(canMergeIncidentOrigins(null,null));
        check(canMergeIncidentOrigins(first,first));
        check(!canMergeIncidentOrigins(first,null));
        check(!canMergeIncidentOrigins(null,first));
        check(!canMergeIncidentOrigins(first,second));
        check(chapter(Phase.INTRO)==1 && chapter(Phase.DONE)==7);
        check(chapter(Phase.PORT_WAIT)==chapter(Phase.PORT_FALLING));
        check(chapter(Phase.RADIO)==chapter(Phase.WHISKEY_READY));
        System.out.println("NewPlayerStage05Probe PASS ("+checks+" checks)");
    }
}
