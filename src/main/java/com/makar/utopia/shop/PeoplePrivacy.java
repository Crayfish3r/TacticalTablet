package com.makar.utopia.shop;

import com.makar.utopia.persistence.player.NamedStoreProjection;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/** Server-thread policy for a single journal snapshot. Never send this object to the client. */
record PeoplePrivacy(String owner, CompoundTag contacts, CompoundTag blocks,
                     boolean balance, boolean coordinates, People.Audience messages, boolean requests,
                     People.Audience calls,People.Audience payments) {
    static final String BLOCKS="peopleBlocks", OPTIONS="peoplePrivacy";

    static PeoplePrivacy read(ServerPlayer player,CompoundTag journal) {
        var options=journal.getCompound(OPTIONS);
        int mode=options.getInt("messages");
        int calls=options.contains("calls")?options.getInt("calls"):mode;
        return new PeoplePrivacy(PlayerOwners.key(player),journal.getCompound("contacts"),journal.getCompound(BLOCKS),
                options.getBoolean("balance"),!options.getBoolean("hideCoordinates"),
                audience(mode),!options.getBoolean("noRequests"),audience(calls),
                options.contains("payments") && !options.contains("payments",net.minecraft.nbt.Tag.TAG_INT)
                        ?People.Audience.NONE:audience(options.getInt("payments")));
    }

    private static People.Audience audience(int mode) {
        var values=People.Audience.values();
        return mode>=0 && mode<values.length?values[mode]:People.Audience.NONE;
    }

    boolean wants(PeoplePrivacy other) { return contacts.getBoolean(other.owner); }
    boolean friendsWith(PeoplePrivacy other) { return wants(other) && other.wants(this); }
    boolean blocked(PeoplePrivacy other) { return blocks.contains(other.owner) || other.blocks.contains(owner); }
    boolean sharesWith(PeoplePrivacy viewer) { return friendsWith(viewer) && !blocked(viewer); }
    boolean acceptsMessage(PeoplePrivacy sender) {
        return !blocked(sender) && (messages==People.Audience.ALL || messages==People.Audience.FRIENDS && friendsWith(sender));
    }
    boolean acceptsPayment(PeoplePrivacy sender) {
        return !blocked(sender) && (payments==People.Audience.ALL || payments==People.Audience.FRIENDS && friendsWith(sender));
    }
    boolean acceptsRequest(PeoplePrivacy sender) {
        // Accepting an existing invitation isn't a new incoming invitation.
        return !blocked(sender) && (requests || wants(sender));
    }

    static void cycle(CompoundTag journal,People.Action action) {
        var settings=journal.getCompound(OPTIONS);
        switch (action) {
            case BALANCE -> settings.putBoolean("balance",!settings.getBoolean("balance"));
            case COORDINATES -> settings.putBoolean("hideCoordinates",!settings.getBoolean("hideCoordinates"));
            case MESSAGES -> settings.putInt("messages",Math.floorMod(settings.getInt("messages")+1,People.Audience.values().length));
            case INVITES -> settings.putBoolean("noRequests",!settings.getBoolean("noRequests"));
            case MONEY_INCOMING -> settings.putInt("payments",(audience(settings.getInt("payments")).ordinal()+1)%People.Audience.values().length);
            case SOS_INCOMING -> {
                int current=settings.getInt(settings.contains("calls")?"calls":"messages");
                settings.putInt("calls",(audience(current).ordinal()+1)%People.Audience.values().length);
            }
            default -> throw new IllegalArgumentException("Invalid preference");
        }
        journal.put(OPTIONS,settings);
    }

    // Only the owner receives this list. Resolve offline entries from the verified mapping,
    // never from a client-supplied name or a scan of player files.
    People.Settings settings() {
        var entries=new ArrayList<People.Blocked>();
        for (String key:blocks.getAllKeys()) {
            if (entries.size()>=People.LIMIT) break;
            try {
                if (PlayerWallet.jsonActive()) {
                    var ids=PlayerWallet.identities();
                    UUID id=NamedStoreProjection.locator(ids,key,false);
                    entries.add(new People.Blocked(id,ids.byId(id).nickname().spelling()));
                } else {
                    String label=blocks.getString(key);
                    if (label.isBlank() || label.length()>32) throw new IOException("Invalid blocked player label");
                    entries.add(new People.Blocked(UUID.fromString(key),label));
                }
            } catch (IOException | IllegalArgumentException ex) {
                PlayerWallet.reportFailure("Cannot resolve blocked player",ex);
            }
        }
        entries.sort(Comparator.comparing(People.Blocked::name,String.CASE_INSENSITIVE_ORDER).thenComparing(People.Blocked::id));
        return new People.Settings(balance,coordinates,messages,requests,List.copyOf(entries));
    }
}
