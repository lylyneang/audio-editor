package com.lyly.audioeditor;

/**
 * AdMob / Play Billing configuration (v1.13).
 *
 * IMPORTANT: the IDs below are Lyly's REAL AdMob IDs.
 * Ads earn real money once the app is approved. NEVER tap
 * your own ads (invalid traffic = AdMob ban).
 */
public final class AdsConfig {
    private AdsConfig() { }

    // Lyly real AdMob IDs (Audio Editor, Android)
    public static final String ADMOB_APP_ID =
            "ca-app-pub-4152645272793712~6059970174";
    public static final String BANNER_UNIT_ID =
            "ca-app-pub-4152645272793712/9113654718";
    public static final String INTERSTITIAL_UNIT_ID =
            "ca-app-pub-4152645272793712/6487491379";
    public static final String REWARDED_UNIT_ID =
            "ca-app-pub-4152645272793712/6842568802";

    /** Play Console subscription product ID for PRO ($2/month, set in Play Console). */
    public static final String PRO_PRODUCT_ID = "pro_monthly";

    /**
     * Hosted privacy policy URL (required by Play + AdMob).
     */
    public static final String PRIVACY_POLICY_URL =
            "https://lylyneang.github.io/audio-editor-privacy/";

    /** True while any Google test ID is still in use. */
    public static boolean usingTestIds() {
        return ADMOB_APP_ID.contains("3940256099942544")
                || BANNER_UNIT_ID.contains("3940256099942544")
                || INTERSTITIAL_UNIT_ID.contains("3940256099942544")
                || REWARDED_UNIT_ID.contains("3940256099942544");
    }
}
