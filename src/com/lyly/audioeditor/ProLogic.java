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

    // ---- Tile gate fail-open (v1.18: work screens must open) ----
    // v1.17 bug: if the interstitial show() neither presented
    // the ad nor fired dismiss/fail, the guard latched forever
    // and every tile tap was silently dropped. The gate must
    // therefore recover by itself: a tappable home screen means
    // no fullscreen ad is covering it, so opening the tool is
    // always safe.

    /** How long a show() may take to present before recovery. */
    public static final long INTERSTITIAL_SHOW_WATCHDOG_MS = 4000L;

    public static final int GATE_PROCEED = 0;
    public static final int GATE_DROP_DOUBLE_TAP = 1;
    public static final int GATE_RECOVER_STALE = 2;

    /**
     * Decision for a tile tap while the interstitial guard may
     * be set. No guard: proceed. Guard younger than the
     * watchdog: a genuine double tap while the ad is still
     * presenting, drop it. Guard older than the watchdog (or
     * of unknown age): the ad never presented or its terminal
     * callback was lost; recover and proceed with this tap.
     */
    public static int tileGateDecision(boolean guardSet,
                                       long guardSinceMs,
                                       long nowMs) {
        if (!guardSet) return GATE_PROCEED;
        if (guardSinceMs <= 0) return GATE_RECOVER_STALE;
        return nowMs - guardSinceMs >= INTERSTITIAL_SHOW_WATCHDOG_MS
                ? GATE_RECOVER_STALE : GATE_DROP_DOUBLE_TAP;
    }

    /** Watchdog: pending show that never presented is due. */
    public static boolean interstitialWatchdogDue(boolean guardSet,
                                                  boolean adShown,
                                                  long guardSinceMs,
                                                  long nowMs) {
        return guardSet && !adShown && guardSinceMs > 0
                && nowMs - guardSinceMs
                        >= INTERSTITIAL_SHOW_WATCHDOG_MS;
    }

    /**
     * Resume recovery: the activity paused while an interstitial
     * was pending and has now resumed, so no fullscreen ad is
     * covering it any more; a still-set guard is stale.
     */
    public static boolean resumeRecoveryDue(boolean guardSet,
                                            boolean pausedWhilePending) {
        return guardSet && pausedWhilePending;
    }

    // ---- v1.19: work first, ad before save ----
    // Lyly: open the work screen first; a small Save button;
    // when finishing, watch the ad to the end, then save.
    // Slow internet must never block work or saving.

    /** Tile tap always opens the work screen immediately. */
    public static boolean entryOpensImmediately(boolean pro,
                                                boolean adReady) {
        return true; // no interstitial before entry, ever
    }

    public static final int SAVE_AD_SHOW = 0;
    public static final int SAVE_AD_SKIP_PRO = 1;
    public static final int SAVE_AD_WAIT_LOAD = 2;
    public static final int SAVE_AD_DROP_DOUBLE_TAP = 3;

    /**
     * Save tap decision. PRO saves directly (no ads only).
     * Free + ad ready + consent allows: show 3 interstitials in a row,
     * save on close. Ad not ready yet (slow internet): WAIT
     * for it to load (Lyly: «រង់ចាំ ads សិន»), up to
     * SAVE_AD_MAX_WAIT_MS, then error and tap Save again —
     * Free never saves without the ad. A save already
     * waiting behind an ad drops double taps.
     */
    public static int saveAdDecision(boolean pro, boolean adReady,
                                     boolean canRequestAds,
                                     boolean alreadyShowing) {
        if (alreadyShowing) return SAVE_AD_DROP_DOUBLE_TAP;
        if (pro) return SAVE_AD_SKIP_PRO;
        if (!adReady || !canRequestAds) return SAVE_AD_WAIT_LOAD;
        return SAVE_AD_SHOW;
    }

    /** Lyly v1.19: «៣ជាប់គ្នា សម្រាប់តែ pro មិនមែនpro
     * តែមួយបានហើយ» — 3 ads in a row only for PRO features;
     * non-PRO features need only 1 ad to save. PRO users
     * (paid or 24h) save with no ads on every feature. */
    public static final int SAVE_ADS_PRO_FEATURE = 3;
    public static final int SAVE_ADS_NORMAL_FEATURE = 1;

    /** PRO features red-checked by Lyly 2026-12-20. */
    public static boolean isProFeature(String op) {
        if (op == null) return false;
        return op.equals("multi") || op.equals("split")
                || op.equals("volume") || op.equals("mp32v")
                || op.equals("noise") || op.equals("convertwav")
                || op.equals("mastering")
                || op.equals("text2audio")
                || op.equals("speech2text")
                || op.equals("voicechanger");
    }

    /** Ads in a row a Free user watches to save from op. */
    public static int saveAdsRequired(String op) {
        return isProFeature(op) ? SAVE_ADS_PRO_FEATURE
                : SAVE_ADS_NORMAL_FEATURE;
    }

    /** Save only after all required save ads were watched. */
    public static boolean saveAdsComplete(int watched, int required) {
        return watched >= required;
    }

    /** 1-based number of the save ad now loading/showing. */
    public static int saveAdCurrent(int watched, int required) {
        return Math.min(Math.max(watched, 0) + 1, required);
    }

    /** Max time a Save tap waits for one ad to load. */
    public static final long SAVE_AD_MAX_WAIT_MS = 30000L;

    /** Waiting for the save ad has timed out (no save). */
    public static boolean saveAdWaitExpired(long waitSinceMs,
                                            long nowMs) {
        return waitSinceMs > 0
                && nowMs - waitSinceMs >= SAVE_AD_MAX_WAIT_MS;
    }

    // ---- v1.23: free PRO granted by owner on Server ----
    // Owner creates Firestore doc proGrants/{email} (or
    // users/{uid}) with pro=true and optional proUntil.
    // No proUntil = permanent. App only reads its own doc.

    /** Permanent server grant sentinel expiry. */
    public static final long SERVER_PRO_PERMANENT =
            Long.MAX_VALUE / 2;

    /** Server grant expiry active at nowMs. */
    public static boolean serverGrantActive(long untilMs,
                                            long nowMs) {
        return untilMs > nowMs;
    }

    /**
     * Parse a Firestore REST document JSON into a grant
     * expiry: 0 = no grant / expired / pro not true,
     * SERVER_PRO_PERMANENT = pro=true with no proUntil,
     * otherwise proUntil epoch ms. Accepts proUntil as
     * timestampValue (RFC3339), integerValue (epoch ms),
     * and proUntilMs integerValue. Pure, JVM-testable.
     */
    public static long parseServerGrant(String json, long nowMs) {
        if (json == null) return 0;
        java.util.regex.Matcher pm = java.util.regex.Pattern
                .compile("\"pro\"\\s*:\\s*\\{\\s*"
                        + "\"booleanValue\"\\s*:\\s*(true|false)")
                .matcher(json);
        if (!pm.find() || !"true".equals(pm.group(1))) return 0;
        long until = 0;
        java.util.regex.Matcher tm = java.util.regex.Pattern
                .compile("\"proUntil\"\\s*:\\s*\\{\\s*"
                        + "\"timestampValue\"\\s*:\\s*"
                        + "\"([^\"]+)\"")
                .matcher(json);
        if (tm.find()) until = parseRfc3339Ms(tm.group(1));
        if (until <= 0) {
            java.util.regex.Matcher im = java.util.regex.Pattern
                    .compile("\"proUntil(?:Ms)?\"\\s*:\\s*"
                            + "\\{\\s*\"integerValue\"\\s*"
                            + ":\\s*\"?(\\d+)\"?")
                    .matcher(json);
            if (im.find()) {
                try { until = Long.parseLong(im.group(1)); }
                catch (NumberFormatException ignored) { }
            }
        }
        if (until <= 0) {
            // proUntil present but unparseable/zero is a typo in the
            // admin grant, NOT permanent. Permanent only when the
            // field is truly absent.
            if (json.contains("\"proUntil")) return 0;
            return SERVER_PRO_PERMANENT;
        }
        return until > nowMs ? until : 0;
    }

    /** RFC3339 timestamp to epoch ms (0 when unparseable). */
    public static long parseRfc3339Ms(String ts) {
        if (ts == null) return 0;
        String t = ts.trim();
        String[] pats = {
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
            "yyyy-MM-dd'T'HH:mm:ssXXX"};
        for (String pat : pats) {
            try {
                java.text.SimpleDateFormat f =
                        new java.text.SimpleDateFormat(pat,
                                java.util.Locale.US);
                f.setTimeZone(java.util.TimeZone
                        .getTimeZone("UTC"));
                return f.parse(t).getTime();
            } catch (Exception ignored) { }
        }
        return 0;
    }

    /** Best (latest) of two grant expiries. */
    public static long bestGrant(long a, long b) {
        return Math.max(a, b);
    }

    // ---- Clock-tamper guard for time-based PRO ----
    // Root cause fixed here: Watch-Ads 24h and cached
    // Server PRO compared their expiry directly with the
    // phone wall clock, so setting the clock back before
    // expiry kept PRO alive indefinitely. The guard keeps
    // a high-water mark (highest effective time ever
    // observed, HMAC-tagged in Security) plus a monotonic
    // anchor (elapsed-realtime + boot count at the mark):
    // effective now never goes below the mark, and within
    // the same boot it keeps advancing with real elapsed
    // time even while the wall clock is set back or the
    // app is closed. Paid subscription PRO has no local
    // expiry and is deliberately not gated by this guard.

    /** Stored guard record present and HMAC-valid. */
    public static final int CLOCK_GUARD_OK = 0;
    /** No guard record at all: first run / pre-guard
     *  upgrade migration (seed from wall clock once). */
    public static final int CLOCK_GUARD_MISSING = 1;
    /** Guard record present but malformed or HMAC-invalid,
     *  or deleted while a guard-required (v2) grant
     *  exists: time-based PRO fails closed. */
    public static final int CLOCK_GUARD_TAMPERED = 2;

    /** How far the mark may sit ahead of trusted server
     *  time before a server re-check repairs it down. */
    public static final long CLOCK_SKEW_MS = 5L * 60 * 1000;

    /** Stored numeric pref value, or null when the stored
     *  type is malformed (String/Float/Boolean/Set/...).
     *  SharedPreferences getLong would throw on those. */
    public static Long clockStoredMs(Object value) {
        if (value instanceof Long) return (Long) value;
        if (value instanceof Integer) {
            return Long.valueOf(((Integer) value).longValue());
        }
        return null;
    }

    /**
     * Classify the stored guard record from raw pref
     * objects. anyPresent=false (no guard key stored at
     * all) is MISSING; a partial record, a malformed
     * value, a non-positive mark or a bad HMAC is
     * TAMPERED.
     */
    public static int clockGuardState(boolean anyPresent,
                                      Object highWater,
                                      Object elapsedAtMark,
                                      Object bootCount,
                                      Object tag) {
        if (!anyPresent) return CLOCK_GUARD_MISSING;
        Long hwm = clockStoredMs(highWater);
        Long elapsed = clockStoredMs(elapsedAtMark);
        Long boot = clockStoredMs(bootCount);
        if (hwm == null || elapsed == null || boot == null
                || !(tag instanceof String)) {
            return CLOCK_GUARD_TAMPERED;
        }
        return Security.clockValid(hwm.longValue(),
                elapsed.longValue(), boot.longValue(),
                (String) tag)
                ? CLOCK_GUARD_OK : CLOCK_GUARD_TAMPERED;
    }

    /**
     * Effective now for PRO expiry: -1 when the guard is
     * tampered (fail closed), wall clock when missing
     * (migration seed moment), otherwise the latest of
     * wall clock, high-water mark, and mark + real
     * elapsed time since the mark within the same boot.
     * A different/unknown boot cannot extrapolate (time
     * powered off is unknowable locally), so the mark
     * itself is the floor there.
     */
    public static long effectiveNowMs(long wallNowMs,
                                      long highWaterMs,
                                      long elapsedAtMarkMs,
                                      long bootAtMark,
                                      long elapsedNowMs,
                                      long bootNow,
                                      int guardState) {
        if (guardState == CLOCK_GUARD_TAMPERED) return -1L;
        if (guardState == CLOCK_GUARD_MISSING) return wallNowMs;
        long eff = Math.max(wallNowMs, highWaterMs);
        if (bootAtMark >= 0 && bootNow == bootAtMark
                && elapsedNowMs >= elapsedAtMarkMs) {
            long diff = elapsedNowMs - elapsedAtMarkMs;
            long cap = Long.MAX_VALUE / 2;
            long advanced = diff >= cap - highWaterMs
                    ? cap : highWaterMs + diff;
            eff = Math.max(eff, advanced);
        }
        return eff;
    }

    /** Time-based grant active under the guard. */
    public static boolean timeGrantActive(long untilMs,
                                          long wallNowMs,
                                          long highWaterMs,
                                          long elapsedAtMarkMs,
                                          long bootAtMark,
                                          long elapsedNowMs,
                                          long bootNow,
                                          int guardState) {
        long eff = effectiveNowMs(wallNowMs, highWaterMs,
                elapsedAtMarkMs, bootAtMark, elapsedNowMs,
                bootNow, guardState);
        return eff >= 0 && untilMs > eff;
    }

    /**
     * Base instant a newly earned Watch-Ads 24h stacks
     * from. Normal: latest of effective now and the
     * current expiry (stacking kept). Tampered guard:
     * wall clock with NO stacking, and the caller resets
     * the guard + clears the cached Server grant, so the
     * only thing earned is 24h of real elapsed time from
     * the re-earn moment.
     */
    public static long watchGrantBaseMs(long effectiveNowMs,
                                        long currentUntilMs,
                                        long wallNowMs,
                                        int guardState) {
        if (guardState == CLOCK_GUARD_TAMPERED
                || effectiveNowMs < 0) {
            return wallNowMs;
        }
        return Math.max(effectiveNowMs, currentUntilMs);
    }

    /**
     * Guard mark after a trusted server-time re-check
     * (Firestore Date header), or -1 when no trusted time
     * is available. Tampered/missing guard is re-seeded
     * to server time; a mark far ahead of server time
     * (clock was set forward) is repaired down to server
     * time; otherwise the mark only ever advances.
     */
    public static long clockRepairMs(long serverNowMs,
                                     int guardState,
                                     long highWaterMs,
                                     long effectiveNowMs) {
        if (serverNowMs <= 0) return -1L;
        if (guardState != CLOCK_GUARD_OK) return serverNowMs;
        if (highWaterMs > serverNowMs + CLOCK_SKEW_MS
                || effectiveNowMs > serverNowMs + CLOCK_SKEW_MS) {
            return serverNowMs;
        }
        // Never move effective time backwards within skew:
        // keep the extrapolated mark (capped at skew).
        return Math.max(Math.max(highWaterMs, serverNowMs),
                Math.min(effectiveNowMs,
                        serverNowMs + CLOCK_SKEW_MS));
    }

    /**
     * A repair that moves time backwards (tampered guard,
     * or mark far ahead of server time) must clear the
     * Watch-Ads grant: its expiry may have been stamped
     * from a forward-set clock, and only the Server grant
     * is re-verified by the re-check itself.
     */
    public static boolean clockRepairClearsWatch(
            long serverNowMs, int guardState,
            long highWaterMs, long effectiveNowMs) {
        if (serverNowMs <= 0) return false;
        if (guardState == CLOCK_GUARD_TAMPERED) return true;
        // Mark or extrapolated effective time far ahead of
        // trusted server time: a Watch expiry may have
        // been stamped from a forward-set clock.
        return highWaterMs > serverNowMs + CLOCK_SKEW_MS
                || effectiveNowMs > serverNowMs + CLOCK_SKEW_MS;
    }

    // ---- v1.24: Firebase email verification ----
    // Register sends a verification email. The app itself is
    // NEVER locked for an unverified user (local use, paid
    // subscription and Watch-Ads PRO all keep working); only
    // the owner-granted Server PRO (proGrants) waits until
    // the email is verified, so a grant cannot be claimed
    // with somebody else's email address.

    /** Verification states for the account screen. */
    public static final int VERIFY_NO_SERVER_USER = -1;
    public static final int VERIFY_UNVERIFIED = 0;
    public static final int VERIFY_VERIFIED = 1;

    /** Server PRO applies only to a verified email. */
    public static boolean serverGrantApplies(boolean emailVerified,
                                             long untilMs,
                                             long nowMs) {
        return emailVerified && serverGrantActive(untilMs, nowMs);
    }

    /** checkServerPro result meaning: unverified, grant held. */
    public static final long SERVER_PRO_UNVERIFIED = -2L;

    /** Unverified prompt repeats at most this often on start. */
    public static final long VERIFY_PROMPT_GAP_MS =
            24L * 3600 * 1000;

    /**
     * Show the (dismissible, never locking) verify prompt:
     * only for a signed-in server user whose email is not
     * verified. A fresh login/register always prompts (so
     * existing users are prompted at their next login);
     * a cached start prompts at most once a day.
     */
    public static boolean verifyPromptDue(boolean hasServerUser,
                                          boolean emailVerified,
                                          boolean freshLogin,
                                          long lastPromptMs,
                                          long nowMs) {
        if (!hasServerUser || emailVerified) return false;
        if (freshLogin) return true;
        return lastPromptMs <= 0
                || nowMs - lastPromptMs >= VERIFY_PROMPT_GAP_MS;
    }

    /** Resend cooldown: Firebase rate-limits verification mail. */
    public static final long VERIFY_RESEND_GAP_MS = 60L * 1000;

    /** Seconds until resend is allowed again (0 = now). */
    public static long resendWaitSec(long lastSentMs, long nowMs) {
        if (lastSentMs <= 0) return 0;
        long left = lastSentMs + VERIFY_RESEND_GAP_MS - nowMs;
        return left <= 0 ? 0 : (left + 999) / 1000;
    }

    // ---- v1.25 hardening: Play purchase verification ----
    // PurchaseState values mirror Play Billing:
    // 0 UNSPECIFIED, 1 PURCHASED, 2 PENDING. PRO is granted
    // only for our product in PURCHASED state carrying a
    // Play signature + original JSON (a forged/empty
    // purchase object never grants). Full server-side
    // purchase-token verification needs a backend + Play
    // Developer API; until then Play Billing on-device is
    // the source of truth and ownership is re-queried on
    // launch/resume so cancel/refund removes PRO.

    public static boolean purchaseGrantsPro(
            boolean hasProProduct, int purchaseState,
            boolean hasSignature, boolean hasOriginalJson) {
        return hasProProduct && purchaseState == 1
                && hasSignature && hasOriginalJson;
    }

    /** Pending settlement: keep current state, no grant. */
    public static boolean purchasePending(
            boolean hasProProduct, int purchaseState) {
        return hasProProduct && purchaseState == 2;
    }

    // ---- v1.25: login once, use offline (cached session) ----
    // Lyly rule (both apps): after one login, no internet
    // must still enter and use the app from the cached
    // session. Normal work screens open offline for every
    // logged-in user; PRO work screens also open offline
    // when a cached PRO grant (Server grant / subscription
    // / Watch-Ads 24h) is active. Free PRO-feature tiles
    // stay closed offline with the Internet message (the
    // v1.20 rule), because Free saving needs ads.

    /** Tile tap opens the work screen (offline-aware). */
    public static boolean tileOpensOffline(boolean premium,
                                           boolean online,
                                           boolean pro) {
        return !premium || online || pro;
    }

    /** Save may proceed: PRO direct (also offline); Free
     *  needs internet for the save ads, online or not at
     *  all (told immediately, never waits offline). */
    public static boolean saveMayProceed(boolean pro,
                                         boolean online) {
        return pro || online;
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
