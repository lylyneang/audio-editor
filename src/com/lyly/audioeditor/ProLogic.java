package com.lyly.audioeditor;

import java.util.List;

/**
 * Pure Group C logic (PRO / ads / billing / login throttle),
 * JVM-testable in tests/TestMain.java.
 *
 * PRO model (user decision): PRO = NO ADS ONLY. Every feature
 * is free for everyone; PRO (subscription pro_monthly, or
 * 3 rewarded ads = 24h) only removes ads. Nothing in this
 * class gates a feature.
 */
public final class ProLogic {
    private ProLogic() { }

    // ---- PRO state ----

    /** PRO is active only in a logged-in account session. */
    public static boolean isPro(boolean loggedIn, boolean subOwned,
                                long rewardedUntilMs, long nowMs) {
        if (!loggedIn) return false;
        return subOwned || rewardedUntilMs > nowMs;
    }

    /** What a successful Play ownership query means locally. */
    public static final int OWN_KEEP = 0;   // nothing changes
    public static final int OWN_GRANT = 1;  // store subscription PRO
    public static final int OWN_CLEAR = 2;  // clear subscription PRO

    /**
     * Decide after a SUCCESSFUL ownership query (never call this
     * on a query error: offline must not strip a subscriber).
     * Owned -> grant. Nothing owned and no pending purchase ->
     * clear the subscription tag (cancel/refund ends PRO); a
     * still-valid rewarded 24h is separate and kept by caller.
     * A pending purchase keeps the current state until Play
     * settles it.
     */
    public static int ownershipAction(boolean owned, boolean pending) {
        if (owned) return OWN_GRANT;
        if (pending) return OWN_KEEP;
        return OWN_CLEAR;
    }

    /** Rewarded 24h still valid after subscription PRO ends. */
    public static boolean rewardedStillValid(long rewardedUntilMs,
                                             long nowMs) {
        return rewardedUntilMs > nowMs;
    }

    // ---- Interstitial frequency cap ----

    /** At most one interstitial per this interval. */
    public static final long INTERSTITIAL_MIN_GAP_MS = 3L * 60 * 1000;

    /**
     * True only when an interstitial may show now: not PRO,
     * none already showing (double-tap race), and the last one
     * was at least INTERSTITIAL_MIN_GAP_MS ago (0 = never).
     * When false the caller opens the tool directly.
     */
    public static boolean interstitialAllowed(boolean pro,
                                              boolean alreadyShowing,
                                              long lastShownMs,
                                              long nowMs) {
        if (pro || alreadyShowing) return false;
        if (lastShownMs <= 0) return true;
        return nowMs - lastShownMs >= INTERSTITIAL_MIN_GAP_MS;
    }

    // ---- Login / recovery throttle ----

    /** Failures allowed before lockout starts. */
    public static final int FREE_FAILURES = 4;

    /** Lockout after failCount consecutive failures (ms). */
    public static long lockoutMs(int failCount) {
        if (failCount <= FREE_FAILURES) return 0;
        int over = failCount - FREE_FAILURES; // 1,2,3,...
        long sec = 30L << Math.min(over - 1, 4); // 30,60,120,240,480
        return Math.min(sec, 300L) * 1000L;
    }

    /** Seconds still locked (0 = may try now). */
    public static long lockRemainingSec(int failCount, long lastFailMs,
                                        long nowMs) {
        long lock = lockoutMs(failCount);
        if (lock <= 0 || lastFailMs <= 0) return 0;
        long left = lastFailMs + lock - nowMs;
        return left <= 0 ? 0 : (left + 999) / 1000;
    }

    // ---- Subscription offer choice ----

    /** Minimal offer facts for choosing the base-plan offer. */
    public static final class Offer {
        public final String offerId; // null/empty = base plan offer
        public final int phaseCount; // pricing phases
        public Offer(String offerId, int phaseCount) {
            this.offerId = offerId;
            this.phaseCount = phaseCount;
        }
    }

    /**
     * Index of the correct offer to buy/price: the base-plan
     * offer (offerId null) wins, so an intro/trial offer is
     * never picked blindly; otherwise fewest pricing phases.
     * -1 when there are no offers.
     */
    public static int chooseOffer(List<Offer> offers) {
        if (offers == null || offers.isEmpty()) return -1;
        int best = -1;
        for (int i = 0; i < offers.size(); i++) {
            Offer o = offers.get(i);
            if (o == null) continue;
            boolean base = o.offerId == null || o.offerId.isEmpty();
            if (base) return i;
            if (best < 0
                    || o.phaseCount < offers.get(best).phaseCount) {
                best = i;
            }
        }
        return best;
    }

    // ---- First-launch language from device locale ----

    /**
     * Language index for a device locale, Khmer (0) fallback.
     * en-SG maps to the Singapore English slot (6), a regional
     * variant with its own locale/date handling.
     */
    public static int langForLocale(String language, String country) {
        if (language == null) return 0;
        String l = language.trim().toLowerCase(java.util.Locale.US);
        if (l.equals("km")) return 0;
        if (l.equals("en")) {
            return country != null
                    && country.trim().equalsIgnoreCase("SG") ? 6 : 1;
        }
        if (l.equals("id") || l.equals("in")) return 2;
        if (l.equals("zh")) return 3;
        if (l.equals("vi")) return 4;
        if (l.equals("th")) return 5;
        if (l.equals("ko")) return 7;
        if (l.equals("ja")) return 8;
        if (l.equals("fr")) return 9;
        return 0;
    }
}
