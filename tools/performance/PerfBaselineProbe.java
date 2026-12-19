package com.makar.utopia;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.Random;
import java.util.zip.GZIPOutputStream;

/** Standalone JDK 17 probe; no Forge dependencies. */
public final class PerfBaselineProbe {
    private static int checks;
    private static void check(boolean ok) { checks++; if (!ok) throw new AssertionError("check " + checks); }
    public static void main(String[] args) throws Exception {
        var w = new PerfWindow(3);
        check(w.count()==0 && w.size()==0 && w.mean()==0 && w.min()==0 && w.max()==0);
        for (long x : new long[]{1,2,3,4,5}) w.add(x);
        check(w.count()==5 && w.size()==3 && w.total()==15 && w.mean()==3 && w.min()==1 && w.max()==5);
        check(Arrays.equals(w.sorted(),new long[]{3,4,5}));
        check(PerfWindow.percentile(w.sorted(),50)==4 && PerfWindow.percentile(w.sorted(),95)==5);
        w.clear(); check(w.count()==0 && w.size()==0 && w.total()==0 && w.max()==0);
        w.add(8); check(w.min()==8 && w.max()==8 && PerfWindow.percentile(w.sorted(),99)==8);
        w.add(-1); check(w.count()==1);
        try { PerfWindow.percentile(new long[0],95); throw new AssertionError(); } catch(IllegalArgumentException expected) { checks++; }
        Random random = new Random(5501);
        for(int capacity : new int[]{1,2,3,17,1024,12000}) {
            var sample=new PerfWindow(capacity); long[] all=new long[capacity*2+5]; long total=0;
            for(int i=0;i<all.length;i++){ all[i]=random.nextInt(1_000_000); sample.add(all[i]);total+=all[i]; }
            var last=Arrays.copyOfRange(all,all.length-capacity,all.length); Arrays.sort(last);
            check(Arrays.equals(last,sample.sorted())); check(sample.total()==total && sample.count()==all.length);
            for(int p=1;p<=100;p++) check(PerfWindow.percentile(last,p)==last[(int)Math.ceil(p*capacity/100.0)-1]);
        }
        var s = new PerfSession();
        check(s.elapsed(100)==0); s.on(100); s.on(110); check(s.elapsed(125)==25);
        s.off(130); s.off(140); check(s.elapsed(200)==30); s.on(300); check(s.elapsed(310)==40);
        s.reset(310); check(s.elapsed(320)==10); s.off(330); s.reset(400); check(s.elapsed(500)==0);
        byte[] raw = new byte[65536]; random.nextBytes(raw);
        var direct = new ByteArrayOutputStream(); var counted = new ByteArrayOutputStream();
        try(var gz=new GZIPOutputStream(direct)){gz.write(raw);gz.write(7);}
        var counter=new PerfCountingOutput(counted);
        try(var gz=new GZIPOutputStream(counter)){gz.write(raw);gz.write(7);}
        check(Arrays.equals(direct.toByteArray(),counted.toByteArray())); check(counter.count()==counted.size());
        var fail = new PerfCountingOutput(new OutputStream(){public void write(int v)throws IOException{throw new IOException("expected");}});
        try{fail.write(1);throw new AssertionError();}catch(IOException expected){check(fail.count()==0);}
        var queue = new PerfTrackedQueue<Integer>();
        check(queue.depth()==0 && queue.poll()==null);
        check(queue.add(1)==1 && queue.add(2)==2 && queue.poll()==1 && queue.poll()==2 && queue.depth()==0);
        queue.add(3); queue.clear(); check(queue.depth()==0 && queue.poll()==null);
        try {queue.add(null);throw new AssertionError();}catch(NullPointerException expected){check(queue.depth()==0);}
        int producers=4, perProducer=5000;
        Thread[] threads=new Thread[producers];
        for(int p=0;p<producers;p++){int start=p*perProducer;threads[p]=new Thread(()->{for(int j=0;j<perProducer;j++)queue.add(start+j);});threads[p].start();}
        boolean[] seen=new boolean[producers*perProducer];
        int received=0;
        long deadline=System.nanoTime()+10_000_000_000L;
        while(received<seen.length){
            Integer v=queue.poll();
            if(v==null){if(System.nanoTime()>deadline)throw new AssertionError("queue stalled");Thread.yield();continue;}
            check(!seen[v]); seen[v]=true; received++; check(queue.depth()>=0);
        }
        for(Thread t:threads)t.join(); check(queue.depth()==0 && queue.poll()==null);
        System.out.println("PerfBaselineProbe OK: "+checks+" checks");
    }
}
