package com.makar.utopia.persistence.player;

import java.io.IOException;
import java.util.Objects;

/** One server-thread candidate scope; no global mutable candidate can leak to the next action.
 * The scope is bound to the exact runtime actor object, not just its UUID. */
public final class ParticipantScope<A,P> {
    private final Thread owner=Thread.currentThread();
    private A actor;private P participant;private boolean consumed;
    private void thread(){if(Thread.currentThread()!=owner)throw new IllegalStateException("Wrong transaction thread");}
    public boolean busy(){thread();return actor!=null;}
    public void begin(A actor,P participant){
        thread();if(busy())throw new IllegalStateException("Nested participant scope");
        Objects.requireNonNull(actor);Objects.requireNonNull(participant);
        this.actor=actor;this.participant=participant;consumed=false;
    }
    public P consume(A actor)throws IOException{
        thread();Objects.requireNonNull(actor);if(this.actor==null)return null;
        if(this.actor!=actor||consumed)throw new IOException("Wrong actor or duplicate candidate consumption");
        consumed=true;return participant;
    }
    public boolean consumed(){thread();return consumed;}
    public void end(){thread();actor=null;participant=null;consumed=false;}
}
