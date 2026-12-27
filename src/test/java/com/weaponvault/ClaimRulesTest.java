package com.weaponvault;
import java.util.List;
import static com.weaponvault.ClaimRules.*;
public class ClaimRulesTest {
    static void check(Decision got,Decision expected) {
        if(got!=expected) throw new AssertionError(got+" != "+expected);
    }
    public static void main(String[] args) {
        check(choose(List.of(),"A",false),Decision.FREE);
        check(choose(List.of(),"A",true),Decision.FREE);
        check(choose(List.of("A"),"B",false),Decision.NEED_TOKEN);
        check(choose(List.of("A"),"B",true),Decision.TOKEN);
        check(choose(List.of("A"),"A",true),Decision.ALREADY_CLAIMED);
        check(choose(List.of("A","B"),"C",false),Decision.NEED_TOKEN);
        check(choose(List.of("A","B"),"C",true),Decision.TOKEN);
        check(choose(List.of("A","B"),"B",true),Decision.ALREADY_CLAIMED);
        System.out.println("WeaponVault claim rules: all assertions passed.");
    }
}
