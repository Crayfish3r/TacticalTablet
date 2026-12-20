package com.makar.utopia.persistence.player;

import java.io.IOException;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Explicit, server-side activation manifest. The launcher/gateway must authenticate the user;
 * this file is an operator-approved mapping, not a credential or authentication protocol. */
public record ActivationManifest(TransactionCoordinator.Durability durability, VerifiedIdentities identities) {
    public static final String MARKER="activation-063.json", MAPPING="identities.tsv";
    private static void require(boolean valid,String message)throws IOException{if(!valid)throw new IOException(message);}
    public static boolean present(Path world){return Files.exists(world.resolve("utopia").resolve(MARKER),LinkOption.NOFOLLOW_LINKS);}
    public static ActivationManifest read(Path world)throws IOException{
        Path root=world.resolve("utopia");
        require(Files.isDirectory(root,LinkOption.NOFOLLOW_LINKS)&&root.toRealPath().equals(root.toAbsolutePath().normalize()),"Unsafe activation directory");
        var fields=StrictJson.object(StrictJson.parse(PlayerDataStore.read(root.resolve(MARKER),4096)));
        StrictJson.keys(fields,"schema","authority","durability","mappingSha256","launcherOnly");
        require(StrictJson.integer(fields.get("schema"))==1&&"NAME_JSON".equals(fields.get("authority"))&&Boolean.TRUE.equals(fields.get("launcherOnly")),"Invalid activation marker");
        byte[] mapping=PlayerDataStore.read(root.resolve(MAPPING),4*1024*1024);
        require(PlayerDataStore.hash(mapping).equals(StrictJson.string(fields.get("mappingSha256"))),"Identity export changed; re-enroll via stopped-world procedure");
        try{return new ActivationManifest(TransactionCoordinator.Durability.valueOf(StrictJson.string(fields.get("durability"))),VerifiedIdentities.readTsv(root.resolve(MAPPING)));}
        catch(IllegalArgumentException ex){throw new IOException("Invalid activation durability",ex);}
    }
    /** Read only on a clean coordinator (after recovery). Missing existing inventory is a login
     * blocker, NOT grounds to replace or reset the profile. A detached migration may have mappings
     * for uninitialized vanilla accounts: they are not admitted until explicitly provisioned. */
    public Map<UUID,String> validate(TransactionCoordinator c)throws IOException{
        var profiles=c.allProfiles();NamedOwnership.validateWorld(profiles,c.marketImage(),c.safeImage(),c.antennaImage());
        var admitted=new HashMap<UUID,String>();
        for(var p:profiles){var b=identities.byName(p.username());require(b.nickname().equals(p.username()),"Profile spelling differs from mapping");require(admitted.put(b.vanillaId(),b.nickname().spelling())==null,"Duplicate login binding");}
        // Force all projections through the same verified name mapping before legacy domain parsing.
        NamedStoreProjection.marketToRuntime(c.marketImage(),identities);
        NamedStoreProjection.safesToRuntime(c.safeImage(),identities);
        NamedStoreProjection.antennasToRuntime(c.antennaImage(),identities);
        return Map.copyOf(admitted);
    }
    /** Only for a newly published offline enrollment with zero progress, not a lost .dat. */
    public static boolean freshEnrollment(Path world,PlayerProfile p,UUID id)throws IOException{
        if(p.revision()!=0||p.marketReceipt()!=null||!TypedNbt.children(p.journal()).isEmpty())return false;
        var b=TypedNbt.children(p.boundary());if(b.size()!=1||!b.containsKey("utopiaPendingHillSpawn")||TypedNbt.number(b.get("utopiaPendingHillSpawn"),1)!=1)return false;
        Path backups=world.resolve("utopia/backups");
        try(var entries=Files.newDirectoryStream(backups)){for(Path f:entries)if(f.getFileName().toString().equalsIgnoreCase(p.username().spelling()))return false;}
        Path ticket=world.resolve("utopia/enrollments").resolve(p.username().spelling()+".new");
        if(Files.notExists(ticket,LinkOption.NOFOLLOW_LINKS))return false;
        require(Files.isDirectory(ticket.getParent(),LinkOption.NOFOLLOW_LINKS)&&ticket.getParent().toRealPath().equals(ticket.getParent().toAbsolutePath().normalize()),"Unsafe enrollment directory");
        require(new String(PlayerDataStore.read(ticket,64),StandardCharsets.US_ASCII).equals(id.toString()+"\n"),"Enrollment locator mismatch");return true;
    }
}
