import com.makar.utopia.tutorial.StoryRules;
import com.makar.utopia.tutorial.StoryRules.Phase;
import static com.makar.utopia.tutorial.StoryRules.*;
import java.util.*;

/** No Minecraft/Forge runtime: verify the exact production transition/authorization helpers. */
public final class StoryStage03Probe {
    private static int checked;
    static void check(boolean value) { checked++; if (!value) throw new AssertionError("check "+checked); }
    public static void main(String[] args) {
        var sequence=List.of(Phase.INTRO,Phase.PORT_WAIT,Phase.PORT_READY,Phase.PORT_OPEN,Phase.RETURN,Phase.ROUTE,
                Phase.PARCEL,Phase.TRAIN,Phase.RADIO,Phase.WHISKEY_READY,Phase.WHISKEY_OPEN,Phase.CHOICE,Phase.DONE);
        Set<String> allowed=new HashSet<>();
        for(int i=1;i<sequence.size();i++) allowed.add(sequence.get(i-1)+":"+sequence.get(i));
        allowed.add("LEGACY:RETURN");allowed.add("LEGACY:ROUTE");allowed.add("PARCEL:PARCEL");allowed.add("CHOICE:WHISKEY_READY");
        for (var from:Phase.values()) {
            check(Phase.decode(from.ordinal())==from);
            for(var to:Phase.values()) {
                check(transition(from,to)==allowed.contains(from+":"+to));
                for(int m=0;m<8;m++) {
                    boolean token=(m&1)!=0,eligible=(m&2)!=0,reach=(m&4)!=0;
                    boolean expected=from==to && from.crate() && token && eligible && reach;
                    check(interaction(from,to,token,eligible,reach)==expected);
                }
            }
        }
        for(int n:new int[]{-1,15,100,Integer.MAX_VALUE,Integer.MIN_VALUE}) {
            try { Phase.decode(n); throw new AssertionError("bad wire phase accepted"); } catch(IllegalArgumentException ex) {checked++;}
        }
        check(Phase.PORT_READY.opened()==Phase.PORT_OPEN);check(Phase.WHISKEY_READY.opened()==Phase.WHISKEY_OPEN);
        check(Phase.PORT_OPEN.collected()==Phase.RETURN);check(Phase.WHISKEY_OPEN.collected()==Phase.CHOICE);
        check(!Phase.PORT_FALLING.persisted());check(!Phase.LEGACY.persisted());check(Phase.DONE.persisted());
        check(PORT.equals(new Point(83,70,178)));check(WHISKEY.equals(new Point(-81,64,73)));
        check(near(WATCH.x()+.5+5,WATCH.y()+.5,WATCH.z()+.5,WATCH,5));
        check(!near(WATCH.x()+.5+5.001,WATCH.y()+.5,WATCH.z()+.5,WATCH,5));
        check(!near(WATCH.x()+.5,WATCH.y()+.5,WATCH.z()+10.5,WATCH,5));
        for(long n=0;n<60_000;n++) {
            check(reached(n,RADIO_MS)==(n>=15_000));
            check(remaining(n,RADIO_MS,OPEN_MS)==Math.min(2000,Math.max(0,15_000-n)));
        }
        check(PARCEL_CENTS==1000 && ENERGY_COUNT==3);
        check(DROP_HEIGHT==30 && DROP_TICKS==250);
        check(!reached(Long.MAX_VALUE,0));
        System.out.println("StoryStage03Probe: "+checked+" checks passed");
    }
}
