package com.makar.utopia.shop;

import net.minecraft.network.FriendlyByteBuf;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

public final class SalePackets {
    private SalePackets() {}
    public static final int LIMIT=36;

    public record Line(int slot,long revision,int amount) {
        public Line {
            if (slot<0 || slot>=LIMIT || revision<=0 || amount<1 || amount>64)
                throw new IllegalArgumentException("Invalid sale line");
        }
    }

    /** Token zero requests a preview. Positive tokens are single-use confirmations. */
    public record Request(int menu,UUID session,long sequence,long token,List<Line> lines) {
        public Request {
            if (menu<0 || session==null || sequence<=0 || token<0 || lines.isEmpty() || lines.size()>LIMIT)
                throw new IllegalArgumentException("Invalid sale request");
            lines=lines.stream().sorted(Comparator.comparingInt(Line::slot)).toList();
            int previous=-1;
            for (var line:lines) {
                if (line.slot()==previous) throw new IllegalArgumentException("Repeated sale slot");
                previous=line.slot();
            }
        }

        static void write(Request request,FriendlyByteBuf b) {
            b.writeInt(request.menu);
            b.writeUUID(request.session).writeLong(request.sequence).writeLong(request.token);
            b.writeByte(request.lines.size());
            for (var line:request.lines) b.writeByte(line.slot).writeLong(line.revision).writeByte(line.amount);
        }

        static Request read(FriendlyByteBuf b) {
            int menu=b.readInt();
            UUID session=b.readUUID();
            long sequence=b.readLong(), token=b.readLong();
            int count=b.readUnsignedByte();
            if (count<1 || count>LIMIT || b.readableBytes()!=10*count)
                throw new IllegalArgumentException("Invalid sale payload");
            var lines=new ArrayList<Line>(count);
            for (int i=0;i<count;i++) lines.add(new Line(b.readUnsignedByte(),b.readLong(),b.readUnsignedByte()));
            return new Request(menu,session,sequence,token,lines);
        }
    }

    public record Reply(int menu,UUID session,long sequence,long token,ShopMenu.Result result,int slot,long payment,long bonus) {
        public Reply {
            if (menu<0 || session==null || sequence<=0 || token<0 || slot< -1 || slot>=LIMIT || payment<0 || bonus<0
                    || payment>Long.MAX_VALUE-bonus || (result==ShopMenu.Result.NONE)!=(token>0))
                throw new IllegalArgumentException("Invalid sale reply");
        }
        static void write(Reply r,FriendlyByteBuf b) {
            b.writeInt(r.menu);
            b.writeUUID(r.session).writeLong(r.sequence).writeLong(r.token);
            b.writeByte(r.result.ordinal()).writeByte(r.slot).writeLong(r.payment).writeLong(r.bonus);
        }
        static Reply read(FriendlyByteBuf b) {
            if (b.readableBytes()!=54) throw new IllegalArgumentException("Invalid sale reply length");
            int menu=b.readInt();
            UUID session=b.readUUID();
            long sequence=b.readLong(), token=b.readLong();
            int ordinal=b.readUnsignedByte();
            if (ordinal>=ShopMenu.Result.values().length) throw new IllegalArgumentException("Invalid sale status");
            return new Reply(menu,session,sequence,token,ShopMenu.Result.values()[ordinal],b.readByte(),b.readLong(),b.readLong());
        }
    }
}
