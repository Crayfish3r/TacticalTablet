package com.makar.utopia.shop;

import net.minecraft.network.FriendlyByteBuf;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Packet 5. Skill bits and action numbers use the TrainingSkill order for this protocol. */
public record TrainingSnapshot(UUID session, int revision, int learned, int supported, int tokens,
                               long balance, int fuses, int batteries, List<Drink> drinks, String quote, boolean recoverToken) {
    public static final int FUSES = 32, BATTERY = 33, SELL = 34, DRINK_COUNT = 9, RECOVER = 43;
    public TrainingSnapshot(UUID session,int revision,int learned,int supported,int tokens,long balance,int fuses,int batteries,List<Drink> drinks,String quote) {
        this(session,revision,learned,supported,tokens,balance,fuses,batteries,drinks,quote,false);
    }
    private static final int MASK = (1 << TrainingSkill.values().length) - 1;

    public record Drink(String name, long price, int count) {
        public Drink {
            if (name.length() > 32 || price < 0 || count < 0) throw new IllegalArgumentException("Invalid drink");
        }
    }

    public TrainingSnapshot {
        drinks = List.copyOf(drinks);
        if (revision <= 0 || (learned & ~MASK) != 0 || (supported & ~MASK) != 0 || tokens < 0 || balance < 0
                || fuses < 0 || batteries < 0 || drinks.size() != DRINK_COUNT || quote.length() > 180 || recoverToken && tokens!=0)
            throw new IllegalArgumentException("Invalid training state");
    }

    public boolean knows(TrainingSkill skill) { return (learned & (1 << skill.ordinal())) != 0; }
    public boolean supports(TrainingSkill skill) { return (supported & (1 << skill.ordinal())) != 0; }

    static void encode(TrainingSnapshot snapshot, FriendlyByteBuf buffer) {
        buffer.writeUUID(snapshot.session).writeVarInt(snapshot.revision);
        buffer.writeInt(snapshot.learned).writeInt(snapshot.supported);
        buffer.writeVarInt(snapshot.tokens).writeVarLong(snapshot.balance);
        buffer.writeVarInt(snapshot.fuses).writeVarInt(snapshot.batteries);
        for (var drink : snapshot.drinks)
            buffer.writeUtf(drink.name, 32).writeVarLong(drink.price).writeVarInt(drink.count);
        buffer.writeUtf(snapshot.quote, 180).writeBoolean(snapshot.recoverToken);
    }

    static TrainingSnapshot decode(FriendlyByteBuf buffer) {
        UUID session = buffer.readUUID();
        int revision = buffer.readVarInt(), learned = buffer.readInt(), supported = buffer.readInt();
        int tokens = buffer.readVarInt();
        long balance = buffer.readVarLong();
        int fuses = buffer.readVarInt(), batteries = buffer.readVarInt();
        var drinks = new ArrayList<Drink>(DRINK_COUNT);
        for (int i = 0; i < DRINK_COUNT; i++)
            drinks.add(new Drink(buffer.readUtf(32), buffer.readVarLong(), buffer.readVarInt()));
        return new TrainingSnapshot(session, revision, learned, supported, tokens, balance, fuses, batteries,
                drinks, buffer.readUtf(180),buffer.readBoolean());
    }
}
