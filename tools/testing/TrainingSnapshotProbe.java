package com.makar.utopia.shop;

import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public final class TrainingSnapshotProbe {
    private static void reject(Runnable invalid) {
        try {
            invalid.run();
            throw new AssertionError("Invalid snapshot accepted");
        } catch (IllegalArgumentException expected) {
            // Expected validation failure.
        }
    }

    public static void main(String[] args) {
        var stock=new ArrayList<TrainingSnapshot.Drink>();
        for (int i=0;i<4;i++) stock.add(new TrainingSnapshot.Drink("Напиток "+i,350+i,2*i));
        var session=UUID.randomUUID();
        int all=(1<<TrainingSkill.values().length)-1;
        var state=new TrainingSnapshot(session,130,all,all,256,Long.MAX_VALUE,4,0,stock,"Я здесь!");
        stock.clear();
        var buffer=new FriendlyByteBuf(Unpooled.buffer());
        try {
            TrainingSnapshot.encode(state,buffer);
            var copy=TrainingSnapshot.decode(buffer);
            if (!state.equals(copy) || buffer.isReadable()) throw new AssertionError("Packet round trip");
            for (var skill:TrainingSkill.values()) {
                if (!copy.knows(skill) || !copy.supports(skill)) throw new AssertionError(skill);
            }
            buffer.resetReaderIndex();
            buffer.readUUID();
            buffer.readVarInt();
            buffer.setInt(buffer.readerIndex(),all+1);
            buffer.resetReaderIndex();
            reject(()->TrainingSnapshot.decode(buffer));
        } finally {
            buffer.release();
        }
        reject(()->new TrainingSnapshot(session,1,all,all,-1,0,0,0,state.drinks(),""));
        reject(()->new TrainingSnapshot(session,1,all,all,0,0,0,0,List.of(),""));
        reject(()->new TrainingSnapshot(session,1,all,all,0,0,0,0,state.drinks(),"а".repeat(181)));
        reject(()->new TrainingSnapshot.Drink("a".repeat(33),1,0));
        reject(()->new TrainingSnapshot.Drink("a",1,-1));
        System.out.println("TRAINING_SNAPSHOT_PROBE PASSED");
    }
}
