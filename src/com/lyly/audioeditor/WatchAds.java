package com.lyly.audioeditor;

/**
 * Watch Ads for PRO logic (Lyly v1.11: "កន្លែងមើល watch ads
 * ទទួលបាន Pro plane ត្រូវដាក់ ៣ ads" — where watching ads gets
 * the PRO plan, must put 3 ads). Pure logic, JVM-testable.
 * The user must watch 3 ads in a row; PRO 24h is granted only
 * after the 3rd ad completes. Quitting mid-way: no reward.
 */
public final class WatchAds {
    public static final int REQUIRED = 3;

    private WatchAds() { }

    /** Ads watched so far, normalised into 0..REQUIRED. */
    public static int clampWatched(int watched) {
        if (watched < 0) return 0;
        return Math.min(watched, REQUIRED);
    }

    /** Count after one more ad finishes (never above REQUIRED). */
    public static int afterAd(int watched) {
        return clampWatched(clampWatched(watched) + 1);
    }

    /** 1-based number of the ad now showing (1/3, 2/3, 3/3). */
    public static int currentAd(int watched) {
        return Math.min(clampWatched(watched) + 1, REQUIRED);
    }

    /** Ads still to watch before the PRO reward. */
    public static int remaining(int watched) {
        return REQUIRED - clampWatched(watched);
    }

    /** Reward only when all 3 ads were watched. */
    public static boolean isComplete(int watched) {
        return clampWatched(watched) >= REQUIRED;
    }
}
