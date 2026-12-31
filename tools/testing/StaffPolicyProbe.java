package com.makar.utopia.shop;

import java.util.List;

public final class StaffPolicyProbe {
    public static void main(String[] args) {
        for (String command:List.of("player info nick","player list page","player contracts nick",
                "player tutorial nick","player stats nick","stats refresh","stats server",
                "staff inventory nick","staff payments nick","staff locate nick","staff stop",
                "perf report","perf top","economy status","economy audit")) check(command,true,true);
        for (String station:List.of("HILL","MEDICAL","MARKET")) {
            check("economy stock "+station,true,true);
            check("economy top "+station,true,true);
            check("economy history "+station+" sku",true,true);
        }
        check("staff watch nick",true,false);
        for (String command:List.of("staff add nick","staff remove nick","staff list","perf reset",
                "economy export","economy wipe preview","economy history MARKET","economy stock EDIK",
                "player balance set nick dollars reason","contracts give player id","data audit",
                "stats export","staff stop extra","execute run utopia perf top")) check(command,false,false);
    }

    private static void check(String command,boolean admin,boolean watch) {
        var nodes=List.of(("utopia "+command).split(" "));
        if (StaffPolicy.delegatedCommand(nodes)!=admin || StaffPolicy.watchCommand(nodes,false)!=watch
                || StaffPolicy.watchCommand(nodes,true)) throw new AssertionError(command);
    }
}
