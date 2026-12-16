package com.makar.utopia.boundary;

import dev.zuma.tacticalnpc.api.WorldNpcSpawnResult;
import dev.zuma.tacticalnpc.api.WorldNpcSpawnResult.Status;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Exercise the real decision path without launching Forge or admitting any entities. */
public final class ArtistSpawnProbe {
    private static void check(Status first,Status fallback) {
        var calls=new ArrayList<String>();
        var result=AngryCitizen.spawnWithFallback((id,mode)->{
            calls.add(id+"/"+mode.name());
            if (calls.size()>2) throw new AssertionError("excessive retries");
            var status=calls.size()==1?first:fallback;
            return new WorldNpcSpawnResult(status,status==Status.SUCCESS?UUID.randomUUID():null,status.name());
        });
        boolean retry=first==Status.INVALID_WEAPON;
        var expected=retry?List.of("db_short/BURST","db_long/SEMI"):List.of("db_short/BURST");
        if (!calls.equals(expected) || result.status()!=(retry?fallback:first))
            throw new AssertionError(first+" -> "+calls+" -> "+result.status());
    }

    public static void main(String[] args) {
        for (var status:Status.values()) {
            check(status,Status.SUCCESS);
            check(Status.INVALID_WEAPON,status);
        }
        System.out.println("ARTIST_SPAWN_PROBE PASSED");
    }
}
