package com.makar.utopia.persistence.player;

import java.io.IOException;
import java.util.Map;
import java.util.UUID;

/** Detached, in-memory checks. No world, coordinator, registration or Forge runtime. */
public final class PaymentHistoryFixture {
    private static PlayerProfile profile(String name,long cents) {
        return new PlayerProfile(new Nickname(name),0,cents,TypedNbt.compound(Map.of(
                "safeTxn054",PlayerWalletBackend.uuidTag(new UUID(3,4)),
                "antennaTxn",PlayerWalletBackend.uuidTag(new UUID(5,6)),
                "unknown",new TypedNbt.Tag(8,"чужое поле"))),new UUID(7,8),TypedNbt.compound(Map.of()));
    }
    private static void require(boolean value) {
        if(!value)throw new AssertionError();
    }
    private static void reject(PlayerProfile a,PlayerProfile b,UUID id,long amount)throws IOException {
        try { PaymentHistory.plan(a,b,id,100,amount,""); }
        catch(IOException expected) { return; }
        throw new AssertionError("Invalid payment accepted");
    }
    public static void main(String[] args)throws IOException {
        var a=profile("Alice",10_000_100);
        var b=profile("Bob",10);
        var tx=new UUID(1,1);
        var pair=PaymentHistory.plan(a,b,tx,100,PaymentHistory.MAX,"Проверка");
        require(pair.debit().balanceCents()==100 && pair.credit().balanceCents()==10_000_010);
        require(PaymentHistory.read(a).isEmpty() && PaymentHistory.read(b).isEmpty());
        var out=PaymentHistory.read(pair.debit()).get(0);
        var in=PaymentHistory.read(pair.credit()).get(0);
        require(!out.incoming() && in.incoming() && out.id().equals(tx) && in.id().equals(tx));
        require(out.time()==in.time() && out.cents()==in.cents() && out.comment().equals(in.comment()));
        require(out.peer().equals(b.username()) && in.peer().equals(a.username()));
        require(pair.debit().marketReceipt().equals(a.marketReceipt()) && pair.credit().marketReceipt().equals(b.marketReceipt()));
        for(String key:TypedNbt.children(a.journal()).keySet())
            require(TypedNbt.get(pair.debit().journal(),key).equals(TypedNbt.get(PlayerProfile.decode(a.encode()).journal(),key)));
        reject(a,b,tx,0);
        reject(a,b,tx,PaymentHistory.MAX+1);
        reject(b,a,tx,11);
        reject(a,profile("ALICE",0),tx,1);
        reject(a,profile("Bob",Long.MAX_VALUE),tx,1);
        reject(pair.debit(),pair.credit(),tx,1);
        for(int i=2;i<=23;i++)pair=PaymentHistory.plan(pair.debit(),pair.credit(),new UUID(1,i),100+i,1,"");
        require(pair.debit().revision()==23 && pair.credit().revision()==23);
        require(pair.debit().balanceCents()+pair.credit().balanceCents()==a.balanceCents()+b.balanceCents());
        require(PaymentHistory.read(pair.debit()).size()==20 && PaymentHistory.read(pair.credit()).size()==20);
        require(PaymentHistory.read(pair.credit()).get(19).id().equals(new UUID(1,4)));
    }
}
