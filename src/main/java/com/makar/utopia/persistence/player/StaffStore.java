package com.makar.utopia.persistence.player;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

/** Server-thread only, under the existing NAME_JSON foundation lock.
 * Role snapshot is the commit point; immutable audit intent binds its exact hash.
 * No roles are derived from OP level, client packets, names alone, or gameplay journals. */
public final class StaffStore {
    public static final int MAX_ROLES = 256;
    private static final int MAX_BYTES = 256 * 1024;
    private final Path root, audit, file;
    private final boolean strict;
    private final Thread owner = Thread.currentThread();
    private Map<UUID,String> roles;
    private long revision;
    private String currentHash;
    public record Actor(String name, String id, String authority) {
        public Actor {
            field(name,64); field(id,64); field(authority,32);
        }
    }
    public StaffStore(Path world, boolean strict, Map<UUID,String> registered) throws IOException {
        this.strict = strict;
        Path base = world.toRealPath().resolve("utopia");
        directory(base); root=base.resolve("staff"); ensureDirectory(root);
        audit=root.resolve("audit"); ensureDirectory(audit); file=root.resolve("roles.json");
        if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) {
            // A missing snapshot after prior staff activity is not a request to recreate roles.
            try (var entries=Files.newDirectoryStream(audit)) {
                for (Path entry:entries) if (!entry.getFileName().toString().startsWith(".staff-tmp-"))
                    throw new IOException("Missing staff role snapshot with existing audit");
            }
            write(file, image(0, null, Map.of()), false);
        }
        byte[] bytes=read(file); var doc=StrictJson.object(StrictJson.parse(bytes));
        StrictJson.keys(doc,"schemaVersion","revision","change","roles");
        revision=StrictJson.integer(doc.get("revision"));
        if (StrictJson.integer(doc.get("schemaVersion"))!=1 || revision<0) throw new IOException("Invalid staff role schema");
        var list=StrictJson.array(doc.get("roles"));
        if (list.size()>MAX_ROLES) throw new IOException("Staff role limit");
        var loaded=new HashMap<UUID,String>();
        var names=new HashSet<String>();
        for (Object value:list) {
            var row=StrictJson.object(value); StrictJson.keys(row,"uuid","username","role");
            UUID id=uuid(row.get("uuid")); String name=StrictJson.string(row.get("username"));
            Nickname nick;
            try { nick=new Nickname(name); } catch(IllegalArgumentException ex) {throw new IOException("Invalid staff nickname",ex);}
            if (!"ADMIN".equals(row.get("role")) || !name.equals(registered.get(id))
                    || !names.add(nick.key()) || loaded.putIfAbsent(id,name)!=null)
                throw new IOException("Staff identity mismatch or duplicate");
        }
        verifyCommittedHistory(doc.get("change"));
        if (revision==0) {
            if (doc.get("change")!=null || !loaded.isEmpty()) throw new IOException("Invalid initial staff snapshot");
        } else {
            UUID change=uuid(doc.get("change"));
            var intent=StrictJson.object(StrictJson.parse(read(audit.resolve(change+".intent.json"))));
            if (!change.toString().equals(intent.get("id")) || !hash(bytes).equals(intent.get("afterHash"))
                    || StrictJson.integer(intent.get("revision"))!=revision)
                throw new IOException("Staff role commit does not match audit intent");
            var result=audit.resolve(change+".result.json");
            if (Files.notExists(result,LinkOption.NOFOLLOW_LINKS)) {
                // The exact committed snapshot proves this intent selected its after generation.
                write(result, result(change,"RECOVERED_COMMITTED"),false);
            } else {
                var saved=StrictJson.object(StrictJson.parse(read(result)));
                if (!change.toString().equals(saved.get("id")) || !Set.of("COMMITTED","RECOVERED_COMMITTED").contains(saved.get("result")))
                    throw new IOException("Invalid staff role result");
            }
        }
        roles=Map.copyOf(loaded);currentHash=hash(bytes);
    }
    /** A valid old snapshot is not the latest snapshot. Never resurrect revoked roles when
     * a single file was restored while newer committed role receipts still exist. An intent
     * without a result is NOT evidence of a committed later generation. */
    private void verifyCommittedHistory(Object currentChange) throws IOException {
        try (var entries=Files.newDirectoryStream(audit,"*.result.json")) {
            for (Path resultPath:entries) {
                String filename=resultPath.getFileName().toString();
                String idText=filename.substring(0,filename.length()-".result.json".length());
                UUID id=uuid(idText);
                var receipt=StrictJson.object(StrictJson.parse(read(resultPath)));
                StrictJson.keys(receipt,"id","result","time");
                if(!id.toString().equals(receipt.get("id")) || !Set.of("COMMITTED","RECOVERED_COMMITTED").contains(receipt.get("result"))
                        || StrictJson.integer(receipt.get("time"))<0) throw new IOException("Invalid staff role receipt");
                var intent=StrictJson.object(StrictJson.parse(read(audit.resolve(id+".intent.json"))));
                long rev=StrictJson.integer(intent.get("revision"));
                if(!id.toString().equals(intent.get("id")) || !Set.of("ROLE_ADD","ROLE_REMOVE").contains(intent.get("action"))
                        || !"OP4".equals(intent.get("authority")) || !"INTENT".equals(intent.get("result")) || rev<1
                        || !StrictJson.string(intent.get("beforeHash")).matches("[0-9a-f]{64}")
                        || !StrictJson.string(intent.get("afterHash")).matches("[0-9a-f]{64}"))
                    throw new IOException("Invalid staff role intent");
                if(rev>revision || rev==revision&&!id.toString().equals(currentChange))
                    throw new IOException("Stale or conflicting staff role snapshot; restore matching roles and audit together");
            }
        }
    }
    private void thread() throws IOException {
        if (Thread.currentThread()!=owner) throw new IOException("Wrong staff writer thread");
    }
    public boolean has(UUID id,String exactName) {
        return Thread.currentThread()==owner && exactName!=null && exactName.equals(roles.get(id));
    }
    public Map<UUID,String> roles() throws IOException {thread();return roles;}
    public void change(Actor actor, UUID target, String exactName, boolean add, String reason, Map<UUID,String> registered) throws IOException {
        thread(); field(reason,160);
        if (!"OP4".equals(actor.authority()) || target==null || !Objects.equals(registered.get(target),exactName) || exactName==null)
            throw new IOException("OP4 and registered target required");
        new Nickname(exactName);
        var next=new HashMap<>(roles);
        if (add) {
            if (next.containsKey(target)) throw new IllegalArgumentException("Роль уже назначена");
            if (next.size()>=MAX_ROLES) throw new IllegalArgumentException("Лимит ролей ADMIN");
            next.put(target,exactName);
        } else {
            if (!exactName.equals(next.remove(target))) throw new IllegalArgumentException("Роль не назначена");
        }
        if (revision==Long.MAX_VALUE) throw new IOException("Staff role revision exhausted");
        UUID id=UUID.randomUUID(); long rev=revision+1; byte[] image=image(rev,id,next);
        String beforeHash=hash(read(file));
        if(!currentHash.equals(beforeHash))throw new IOException("Staff roles changed outside the writer");
        var intent=event(id,actor,add?"ROLE_ADD":"ROLE_REMOVE",exactName+"/"+target,"INTENT",reason);
        intent.put("revision",rev); intent.put("beforeHash",beforeHash);intent.put("afterHash",hash(image));
        write(audit.resolve(id+".intent.json"),StrictJson.encode(intent),false);
        write(file,image,true);
        write(audit.resolve(id+".result.json"),result(id,"COMMITTED"),false);
        revision=rev;roles=Map.copyOf(next);currentHash=hash(image);
    }
    /** Write an immutable audit record before releasing restricted data or starting observation. */
    public void record(Actor actor,String action,String target,String result,String detail) throws IOException {
        thread();
        if (!currentHash.equals(hash(read(file)))) throw new IOException("Staff roles changed outside the writer");
        UUID id=UUID.randomUUID();
        write(audit.resolve(id+".json"),StrictJson.encode(event(id,actor,action,target,result,detail)),false);
    }
    private static Map<String,Object> event(UUID id,Actor actor,String action,String target,String result,String detail) {
        field(action,64);field(target,160);field(result,32);field(detail,160);
        var m=new LinkedHashMap<String,Object>();m.put("id",id.toString());m.put("time",System.currentTimeMillis());
        m.put("actor",actor.name());m.put("actorId",actor.id());m.put("authority",actor.authority());
        m.put("action",action);m.put("target",target);m.put("result",result);m.put("detail",detail);return m;
    }
    private static byte[] result(UUID id,String status)throws IOException {
        return StrictJson.encode(Map.of("id",id.toString(),"result",status,"time",System.currentTimeMillis()));
    }
    private static byte[] image(long revision,UUID change,Map<UUID,String> roles)throws IOException {
        var rows=new ArrayList<Map<String,Object>>();
        roles.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(e->{
            var row=new LinkedHashMap<String,Object>();row.put("uuid",e.getKey().toString());row.put("username",e.getValue());row.put("role","ADMIN");rows.add(row);
        });
        var doc=new LinkedHashMap<String,Object>();doc.put("schemaVersion",1);doc.put("revision",revision);doc.put("change",change==null?null:change.toString());doc.put("roles",rows);
        return StrictJson.encode(doc);
    }
    private static void field(String value,int limit) {
        if(value==null||value.isBlank()||value.length()>limit||value.codePoints().anyMatch(c->Character.isISOControl(c)||c==167||c>=0xd800&&c<=0xdfff))
            throw new IllegalArgumentException("Invalid staff audit field");
    }
    private static UUID uuid(Object value)throws IOException {
        try {String s=StrictJson.string(value);UUID id=UUID.fromString(s);if(id.toString().equals(s)&&!id.equals(new UUID(0,0)))return id;}
        catch(IllegalArgumentException ex){throw new IOException("Invalid staff UUID",ex);}throw new IOException("Invalid staff UUID");
    }
    private static String hash(byte[] bytes) {
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}
        catch(NoSuchAlgorithmException ex){throw new AssertionError(ex);}
    }
    private static void directory(Path dir)throws IOException {
        if(!Files.isDirectory(dir,LinkOption.NOFOLLOW_LINKS)||!dir.toRealPath().equals(dir))throw new IOException("Unsafe staff directory: "+dir);
    }
    private void forceDir(Path dir)throws IOException {
        directory(dir);
        if(strict)try(var c=FileChannel.open(dir,StandardOpenOption.READ)){c.force(true);}
    }
    private void ensureDirectory(Path dir)throws IOException {
        directory(dir.getParent());if(Files.notExists(dir,LinkOption.NOFOLLOW_LINKS))Files.createDirectory(dir);
        forceDir(dir);forceDir(dir.getParent());
    }
    private static byte[] read(Path path)throws IOException {
        directory(path.getParent());if(!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS))throw new IOException("Unsafe staff file: "+path);
        try(var in=Files.newInputStream(path,LinkOption.NOFOLLOW_LINKS)){byte[] bytes=in.readNBytes(MAX_BYTES+1);if(bytes.length==0||bytes.length>MAX_BYTES)throw new IOException("Staff file size limit");return bytes;}
    }
    private void write(Path path,byte[] bytes,boolean replace)throws IOException {
        directory(path.getParent());if(bytes.length==0||bytes.length>MAX_BYTES)throw new IOException("Staff record size limit");
        if(replace)read(path);else if(!Files.notExists(path,LinkOption.NOFOLLOW_LINKS))throw new IOException("Staff record already exists");
        Path tmp=Files.createTempFile(path.getParent(),".staff-tmp-",".tmp");
        try {
            try(var c=FileChannel.open(tmp,StandardOpenOption.WRITE)){var b=ByteBuffer.wrap(bytes);while(b.hasRemaining())c.write(b);c.force(true);}
            if(replace)Files.move(tmp,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            else Files.move(tmp,path,StandardCopyOption.ATOMIC_MOVE);
            forceDir(path.getParent());
            if(!Arrays.equals(bytes,read(path)))throw new IOException("Staff publication verification failed");
        } finally {Files.deleteIfExists(tmp);}
    }
}
