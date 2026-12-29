package com.makar.utopia.shop;

/** Pure hard-limit check for obligations previously issued by the server. */
final class ReliabilityRules {
    private ReliabilityRules() {}
    static boolean medicalDebt(boolean admin,boolean returned) { return !admin && !returned; }
    static boolean contractIntake(int owned,int returned,int hardLimit) {
        return owned>=0 && returned>=0 && hardLimit>0 && (long)owned+returned<=hardLimit;
    }
}
