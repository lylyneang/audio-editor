package com.lyly.audioeditor;

/**
 * AdMob / Play Billing configuration (v1.12).
 *
 * IMPORTANT: the IDs below are Google's official TEST IDs.
 * They show test ads only and earn no money. Before release,
 * replace ALL FOUR with Lyly's own AdMob IDs (app ID in
 * AndroidManifest.xml meta-data too) and create the PRO
 * product in Play Console. Never ship someone else's IDs.
 */
public final class AdsConfig {
    private AdsConfig() { }

    // Google test IDs (developers.google.com/admob/android/test-ads)
    public static final String ADMOB_APP_ID =
            "ca-app-pub-3940256099942544~3347511713";
    public static final String BANNER_UNIT_ID =
            "ca-app-pub-3940256099942544/6300978111";
    public static final String INTERSTITIAL_UNIT_ID =
            "ca-app-pub-3940256099942544/1033173712";
    public static final String REWARDED_UNIT_ID =
            "ca-app-pub-3940256099942544/5224354917";

    /** Play Console subscription product ID for PRO ($2/month, set in Play Console). */
    public static final String PRO_PRODUCT_ID = "pro_monthly";

    /**
     * Hosted privacy policy URL (required by Play + AdMob).
     * Empty until Lyly hosts the page; the app shows the
     * in-app privacy text meanwhile.
     */
    public static final String PRIVACY_POLICY_URL = "";

    /** True while any Google test ID is still in use. */
    public static boolean usingTestIds() {
        return ADMOB_APP_ID.contains("3940256099942544")
                || BANNER_UNIT_ID.contains("3940256099942544")
                || INTERSTITIAL_UNIT_ID.contains("3940256099942544")
                || REWARDED_UNIT_ID.contains("3940256099942544");
    }
}
