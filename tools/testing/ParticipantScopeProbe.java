package com.makar.utopia.persistence.player;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicReference;

/** No Forge dependency: identity binding, consumption and cleanup contract. */
public final class ParticipantScopeProbe {
    private static int n;
    private static void ok(boolean b){n++;if(!b)throw new AssertionError("check "+n);}
    @FunctionalInterface interface Action{void run()throws Exception;}
    private static void reject(Action a)throws Exception{try{a.run();}catch(IOException|IllegalStateException|NullPointerException ex){n++;return;}throw new AssertionError("expected rejection");}
    public static void main(String[] args)throws Exception{
        var scope=new ParticipantScope<String,Integer>();String a=new String("same"),b=new String("same");
        ok(!scope.busy());ok(scope.consume(a)==null);
        reject(()->scope.begin(null,1));ok(!scope.busy());
        for(int i=0;i<1000;i++){
            scope.begin(a,i);ok(scope.busy());ok(!scope.consumed());
            reject(()->scope.begin(a,100));reject(()->scope.consume(b));ok(!scope.consumed());
            ok(scope.consume(a)==i);ok(scope.consumed());reject(()->scope.consume(a));
            scope.end();ok(!scope.busy());ok(scope.consume(a)==null);
        }
        var error=new AtomicReference<Throwable>();Thread wrong=new Thread(()->{try{scope.begin(a,1);}catch(Throwable ex){error.set(ex);}});wrong.start();wrong.join();ok(error.get() instanceof IllegalStateException);
        scope.begin(a,42);try{throw new IOException("upstream failure");}catch(IOException expected){}finally{scope.end();}
        ok(!scope.busy());scope.begin(b,7);ok(scope.consume(b)==7);scope.end();
        System.out.println("ParticipantScopeProbe PASS: "+n+" checks");
    }
}
