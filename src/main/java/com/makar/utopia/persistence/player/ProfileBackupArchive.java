package com.makar.utopia.persistence.player;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;

/** Explicit stopped-world maintenance. No server tick, no changes to player authority,
 * WAL, audit, mappings, market, vanilla inventory or recent backup generations. */
public final class ProfileBackupArchive {
    static final int KEEP_REVISIONS=64;
    private static final Pattern FILE=Pattern.compile("(0|[1-9][0-9]*)-([0-9a-f]{64})\\.json");
    private record Candidate(Path file,Path archive,PlayerProfile owner,long revision) {}
    private record Plan(List<Candidate> candidates,long hotFiles,long hotBytes,long eligibleBytes,long archivedFiles,long archivedBytes) {}
    private ProfileBackupArchive() {}

    private static void require(boolean valid,String message)throws IOException{if(!valid)throw new IOException(message);}
    private static byte[] verified(Path file,PlayerProfile owner,long revision)throws IOException{
        boolean zipped=file.getFileName().toString().endsWith(".gz");
        byte[] raw=zipped?BackupArchiveFiles.readGzip(file,StrictJson.LIMIT):PlayerDataStore.read(file,StrictJson.LIMIT);
        String filename=file.getFileName().toString();
        var name=FILE.matcher(zipped?filename.substring(0,filename.length()-3):filename);
        require(name.matches() && PlayerDataStore.hash(raw).equals(name.group(2)),"Backup filename/hash mismatch: "+file);
        var profile=PlayerProfile.decode(raw);
        require(profile.username().equals(owner.username()) && profile.revision()==revision,"Backup identity/revision mismatch: "+file);
        return raw;
    }
    private static long revision(String filename,Path file)throws IOException {
        var parsed=FILE.matcher(filename);
        require(parsed.matches(),"Unexpected backup filename: "+file);
        try{return Long.parseLong(parsed.group(1));}catch(NumberFormatException ex){throw new IOException("Invalid backup revision: "+file,ex);}
    }
    private static boolean temporary(Path path,String pattern) {
        return path.getFileName().toString().matches(pattern) && Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS);
    }
    private static Plan plan(Path world,List<PlayerProfile> profiles)throws IOException{
        Path backups=world.resolve("utopia/backups"), archive=world.resolve("utopia/backup-archive-v1");
        BackupArchiveFiles.directory(backups);
        if(!Files.notExists(archive,LinkOption.NOFOLLOW_LINKS))BackupArchiveFiles.directory(archive);
        Map<String,PlayerProfile> byName=new HashMap<>();
        for(var profile:profiles)byName.put(profile.username().spelling(),profile);
        // Detect divergent archives before removing a single hot copy. Identical duplicate
        // names are allowed across hot/archive because interruption may leave both copies.
        var archived=new HashMap<String,Map<Long,String>>();
        long archivedFiles=0,archivedBytes=0;
        if(Files.exists(archive,LinkOption.NOFOLLOW_LINKS))try(var dirs=Files.newDirectoryStream(archive)){
            for(Path dir:dirs){
                BackupArchiveFiles.directory(dir);
                String spelling=dir.getFileName().toString();
                var owner=byName.get(spelling);
                require(owner!=null,"Unknown archive owner: "+dir);
                var revisions=new HashMap<Long,String>();archived.put(spelling,revisions);
                try(var files=Files.newDirectoryStream(dir)){
                    for(Path file:files){
                        if(temporary(file,"\\.backup-archive-[0-9]{1,20}\\.tmp"))continue;
                        String filename=file.getFileName().toString();
                        require(filename.endsWith(".gz"),"Unexpected archive entry: "+file);
                        String plain=filename.substring(0,filename.length()-3);
                        long revision=revision(plain,file);
                        require(revision<=owner.revision() && revisions.putIfAbsent(revision,plain)==null,"Future or divergent archive revision: "+file);
                        verified(file,owner,revision);archivedFiles++;archivedBytes=Math.addExact(archivedBytes,Files.size(file));
                    }
                }
            }
        }
        var foundPrevious=new HashSet<String>();
        var candidates=new ArrayList<Candidate>();
        long hotFiles=0,hotBytes=0,eligibleBytes=0;
        try(var dirs=Files.newDirectoryStream(backups)){
            for(Path dir:dirs){
                BackupArchiveFiles.directory(dir);
                var owner=byName.get(dir.getFileName().toString());
                require(owner!=null,"Unknown backup owner: "+dir);
                Path target=archive.resolve(owner.username().spelling());
                if(!Files.notExists(target,LinkOption.NOFOLLOW_LINKS))BackupArchiveFiles.directory(target);
                var revisions=new HashSet<Long>();
                try(var files=Files.newDirectoryStream(dir)){
                    for(Path file:files){
                        String filename=file.getFileName().toString();
                        // Never promote or remove a writer's uncommitted sibling.
                        if(temporary(file,"\\.(?:utopia-txn|foundation)-[0-9]{1,20}\\.tmp"))continue;
                        long revision=revision(filename,file);
                        require(revision<=owner.revision() && revisions.add(revision),"Future or divergent backup revision: "+file);
                        String old=archived.getOrDefault(owner.username().spelling(),Map.of()).get(revision);
                        require(old==null || old.equals(filename),"Hot/archived revision differs: "+file);
                        byte[] raw=verified(file,owner,revision);
                        if(revision==owner.revision()-1)foundPrevious.add(owner.username().spelling());
                        hotFiles++;hotBytes=Math.addExact(hotBytes,raw.length);
                        if(revision<Math.max(0,owner.revision()-KEEP_REVISIONS)){
                            candidates.add(new Candidate(file,target.resolve(filename+".gz"),owner,revision));
                            eligibleBytes=Math.addExact(eligibleBytes,raw.length);
                        }
                    }
                }
            }
        }
        for(var profile:profiles)require(profile.revision()==0 || foundPrevious.contains(profile.username().spelling()),
                "Missing most recent prior backup: "+profile.username().spelling());
        candidates.sort(Comparator.comparing(c->c.file().toString()));
        return new Plan(List.copyOf(candidates),hotFiles,hotBytes,eligibleBytes,archivedFiles,archivedBytes);
    }

    public static void main(String[] args)throws IOException{
        if(args.length!=2 || !Set.of("--report","--archive").contains(args[1]))
            throw new IllegalArgumentException("Usage: ProfileBackupArchive <world> --report|--archive");
        Path world=Path.of(args[0]).toRealPath(); boolean apply=args[1].equals("--archive");
        Path session=world.resolve("session.lock");
        require(Files.isRegularFile(session,LinkOption.NOFOLLOW_LINKS),"Missing vanilla session.lock; not a stopped Minecraft world");
        // Match the server lock order: vanilla world first, then Foundation. Never create a new lock file.
        try(var channel=FileChannel.open(session,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS);var lock=channel.tryLock()){
            require(lock!=null,"Minecraft world is in use");
            var base=ActivationManifest.readBase(world);
            try(var coordinator=new TransactionCoordinator(world,base.durability(),false)){
                require(coordinator.pendingAdminAudit().isEmpty(),"Unresolved administrative audit; recover before maintenance");
                var manifest=ActivationManifest.read(world); // refuses pending registrations
                var admitted=manifest.validate(coordinator); // checks WAL, market mirrors and name ownership
                var profiles=coordinator.allProfiles();
                for(var profile:profiles){
                    UUID id=manifest.identities().byName(profile.username()).vanillaId();
                    require(profile.username().spelling().equals(admitted.get(id)),"Unadmitted profile");
                    ActivationManifest.requireBaseline(world,profile,id);
                }
                Plan plan=plan(world,profiles);
                System.out.printf(Locale.ROOT,"Profiles: %d; hot backups: %d (%d bytes); eligible: %d (%d bytes); keep last %d revisions%n",
                        profiles.size(),plan.hotFiles(),plan.hotBytes(),plan.candidates().size(),plan.eligibleBytes(),KEEP_REVISIONS);
                System.out.printf(Locale.ROOT,"Verified existing archives: %d (%d compressed bytes); usable filesystem space: %d bytes%n",
                        plan.archivedFiles(),plan.archivedBytes(),Files.getFileStore(world.resolve("utopia")).getUsableSpace());
                if(!apply || plan.candidates().isEmpty())return;
                // Preflight every source directory before publishing any archive. Windows providers
                // without directory fsync remain report-only; never delete the only durable copy.
                Path root=world.resolve("utopia");
                BackupArchiveFiles.forceDirectory(root); BackupArchiveFiles.forceDirectory(root.resolve("backups"));
                for(var dir:plan.candidates().stream().map(c->c.file().getParent()).distinct().toList())BackupArchiveFiles.forceDirectory(dir);
                BackupArchiveFiles.ensureDirectory(root.resolve("backup-archive-v1"));
                for(var dir:plan.candidates().stream().map(c->c.archive().getParent()).distinct().toList())BackupArchiveFiles.ensureDirectory(dir);
                long original=0,compressed=0;int done=0;
                for(var candidate:plan.candidates()){
                    byte[] raw=verified(candidate.file(),candidate.owner(),candidate.revision());
                    long size=BackupArchiveFiles.archive(candidate.file(),candidate.archive(),raw,StrictJson.LIMIT);
                    original=Math.addExact(original,raw.length);compressed=Math.addExact(compressed,size);done++;
                }
                System.out.printf(Locale.ROOT,"Archived %d backups; source %d bytes; gzip %d bytes. All generations retained.%n",done,original,compressed);
            }
        }
    }
}
