package com.makar.utopia.persistence.player;

import java.io.IOException;
import java.nio.file.*;

/** 06.1 safety gate. No migration or writes. A named/candidate world must never start
 * with legacy market, safe and antenna readers. Remove this gate only with complete activation. */
public final class LegacyWalletGuard {
    private LegacyWalletGuard() {}
    public static void requireLegacyWorld(Path world)throws IOException{
        Path root=world.resolve("utopia");
        if(Files.notExists(root,LinkOption.NOFOLLOW_LINKS))return;
        if(!Files.isDirectory(root,LinkOption.NOFOLLOW_LINKS))throw new IOException("Unsafe world/utopia path; inspect persistence before startup");
        try(var entries=Files.newDirectoryStream(root)){
            if(entries.iterator().hasNext())throw new IOException("Nonempty world/utopia detected. JSON activation is not available in 06.1. Do not delete these files; use a coherent legacy backup or complete activation.");
        }
    }
}
