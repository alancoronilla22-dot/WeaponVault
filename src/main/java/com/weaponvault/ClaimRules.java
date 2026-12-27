package com.weaponvault;
import java.util.Collection;
public final class ClaimRules {
    private ClaimRules(){}
    public enum Decision { FREE, TOKEN, ALREADY_CLAIMED, NEED_TOKEN }
    public static Decision choose(Collection<String> prior,String id,boolean hasToken) {
        if(prior.contains(id)) return Decision.ALREADY_CLAIMED;
        if(prior.isEmpty()) return Decision.FREE;
        return hasToken?Decision.TOKEN:Decision.NEED_TOKEN;
    }
}
