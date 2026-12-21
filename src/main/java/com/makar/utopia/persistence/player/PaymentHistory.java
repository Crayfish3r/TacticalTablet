package com.makar.utopia.persistence.player;

import java.io.IOException;
import java.util.*;

import static com.makar.utopia.persistence.player.TypedNbt.*;

/** Pure profile transition shared by the live writer and pair WAL recovery. Newest first. */
public final class PaymentHistory {
    private static final String KEY="peoplePayments";
    public static final int LIMIT=20;
    public static final long MAX=10_000_000L;
    public record Payment(UUID id,long time,Nickname peer,boolean incoming,long cents,String comment) {}
    public record Pair(PlayerProfile debit,PlayerProfile credit) {}
    private PaymentHistory() {}

    public static boolean valid(long cents,String comment) {
        return cents>0 && cents<=MAX && comment!=null && comment.length()<=80
                && comment.codePoints().noneMatch(c->Character.isISOControl(c) || c==167 || c>=0xd800 && c<=0xdfff);
    }

    private static List<Tag> rows(PlayerProfile profile)throws IOException {
        var list=get(profile.journal(),KEY);
        if(list==null)return List.of();
        if(list.type()!=9 || !(list.value() instanceof Sequence s) || s.elementType()!=10 || s.elements().size()>LIMIT)
            throw new IOException("Malformed payment history");
        return s.elements();
    }

    private static String text(Tag row,String field)throws IOException {
        var value=get(row,field);
        if(value==null || value.type()!=8)throw new IOException("Invalid payment field");
        return StrictJson.string(value.value());
    }

    public static List<Payment> read(PlayerProfile profile)throws IOException {
        var result=new ArrayList<Payment>();
        var ids=new HashSet<UUID>();
        for(var row:rows(profile)) {
            var id=uuid(get(row,"id"));
            long time=number(get(row,"time"),4),amount=number(get(row,"cents"),4),direction=number(get(row,"incoming"),1);
            var comment=text(row,"comment");
            Nickname peer;
            try { peer=new Nickname(text(row,"peer")); }
            catch(IllegalArgumentException ex) { throw new IOException("Invalid payment peer",ex); }
            if(children(row).size()!=6 || !ids.add(id) || id.equals(new UUID(0,0)) || time<=0
                    || peer.key().equals(profile.username().key()) || direction<0 || direction>1 || !valid(amount,comment))
                throw new IOException("Invalid payment history");
            result.add(new Payment(id,time,peer,direction==1,amount,comment));
        }
        return List.copyOf(result);
    }

    private static PlayerProfile append(PlayerProfile old,Payment payment,long balance)throws IOException {
        if(old.revision()==Long.MAX_VALUE || read(old).stream().anyMatch(p->p.id.equals(payment.id)))
            throw new IOException("Duplicate transaction or exhausted revision");
        var entry=new LinkedHashMap<String,Tag>();
        entry.put("id",PlayerWalletBackend.uuidTag(payment.id));
        entry.put("time",new Tag(4,payment.time));
        entry.put("peer",new Tag(8,payment.peer.spelling()));
        entry.put("incoming",new Tag(1,payment.incoming?1L:0L));
        entry.put("cents",new Tag(4,payment.cents));
        entry.put("comment",new Tag(8,payment.comment));
        var list=new ArrayList<Tag>();
        list.add(compound(entry));
        var previous=rows(old);
        list.addAll(previous.subList(0,Math.min(previous.size(),LIMIT-1)));
        var journal=new LinkedHashMap<>(children(old.journal()));
        journal.put(KEY,new Tag(9,new Sequence(10,List.copyOf(list))));
        var next=new PlayerProfile(old.username(),old.revision()+1,balance,compound(journal),old.marketReceipt(),old.boundary());
        return PlayerProfile.decode(next.encode());
    }

    public static Pair plan(PlayerProfile payer,PlayerProfile payee,UUID id,long now,long cents,String comment)throws IOException {
        if(payer.username().key().equals(payee.username().key()) || !valid(cents,comment) || now<=0
                || id==null || id.equals(new UUID(0,0)) || payer.balanceCents()<cents || payee.balanceCents()>Long.MAX_VALUE-cents)
            throw new IOException("Invalid payment transition");
        long debit=Math.subtractExact(payer.balanceCents(),cents),credit=Math.addExact(payee.balanceCents(),cents);
        return new Pair(append(payer,new Payment(id,now,payee.username(),false,cents,comment),debit),
                append(payee,new Payment(id,now,payer.username(),true,cents,comment),credit));
    }
}
