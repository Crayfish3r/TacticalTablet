package com.makar.utopia.tutorial;

/** Stable wire/save phase codes for the 0.5.5 personal story. FALLING is presentation only. */
public final class StoryRules {
    private StoryRules() {}
    public enum Phase {
        LEGACY, INTRO, PORT_WAIT, PORT_FALLING, PORT_READY, PORT_OPEN, RETURN,
        ROUTE, PARCEL, TRAIN, RADIO, WHISKEY_READY, WHISKEY_OPEN, CHOICE, DONE;
        public static Phase decode(int n) {
            if (n<0 || n>=values().length) throw new IllegalArgumentException("Invalid story phase");
            return values()[n];
        }
        public boolean persisted() { return this!=LEGACY && this!=PORT_FALLING; }
        public boolean opening() { return this==PORT_OPEN || this==WHISKEY_OPEN; }
        public boolean crate() { return this==PORT_READY || this==PORT_OPEN || this==WHISKEY_READY || this==WHISKEY_OPEN; }
        public boolean port() { return this==PORT_WAIT || this==PORT_FALLING || this==PORT_READY || this==PORT_OPEN; }
        public boolean active() { return this!=LEGACY && this!=INTRO && this!=DONE; }
        public Phase opened() {
            return switch(this) {
                case PORT_READY -> PORT_OPEN;
                case WHISKEY_READY -> WHISKEY_OPEN;
                default -> throw new IllegalStateException(name());
            };
        }
        public Phase collected() {
            return switch(this) {
                case PORT_OPEN -> RETURN;
                case WHISKEY_OPEN -> CHOICE;
                default -> throw new IllegalStateException(name());
            };
        }
    }
    public record Point(int x,int y,int z) {}
    public static final Point PORT=new Point(83,70,178), WATCH=new Point(83,70,168), WHISKEY=new Point(-81,64,73);
    public static final int DROP_HEIGHT=30, DROP_TICKS=250, OPEN_MS=2_000, RADIO_MS=15_000;
    public static final int PARCEL_CENTS=1000, ENERGY_COUNT=3;
    public static boolean near(double x,double y,double z,Point at,double radius) {
        double dx=x-at.x-.5,dy=y-at.y-.5,dz=z-at.z-.5;
        return dx*dx+dy*dy+dz*dz<=radius*radius;
    }
    public static boolean reached(long now,long due) { return due>0 && now>=due; }
    public static int remaining(long now,long due,int max) { return (int)Math.max(0,Math.min(max,due-now)); }
    /** The only allowed state transitions. Reissue rotates the cargo token, not rewards. */
    public static boolean transition(Phase from,Phase to) {
        return switch(from) {
            case LEGACY -> to==Phase.RETURN || to==Phase.ROUTE;
            case INTRO -> to==Phase.PORT_WAIT;
            case PORT_WAIT -> to==Phase.PORT_READY;
            case PORT_READY -> to==Phase.PORT_OPEN;
            case PORT_OPEN -> to==Phase.RETURN;
            case RETURN -> to==Phase.ROUTE;
            case ROUTE -> to==Phase.PARCEL;
            case PARCEL -> to==Phase.PARCEL || to==Phase.TRAIN;
            case TRAIN -> to==Phase.RADIO;
            case RADIO -> to==Phase.WHISKEY_READY;
            case WHISKEY_READY -> to==Phase.WHISKEY_OPEN;
            case WHISKEY_OPEN -> to==Phase.CHOICE;
            case CHOICE -> to==Phase.DONE || to==Phase.WHISKEY_READY;
            default -> false;
        };
    }
    public static boolean interaction(Phase live,Phase requested,boolean sameToken,boolean eligible,boolean reach) {
        return sameToken && eligible && reach && live==requested && live.crate();
    }
}
