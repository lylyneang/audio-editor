package com.lyly.audioeditor;

/**
 * AdMob / Play Billing configuration (v1.17 TEST build).
 *
 * v1.17 phone-test build uses Google TEST IDs below (safe to tap,
 * no earnings) because Lyly chose test ads first.
 * RELEASE: restore Lyly's REAL IDs (kept here, also in git history):
 *   App          ca-app-pub-4152645272793712~6059970174
 *   Banner       ca-app-pub-4152645272793712/9113654718
 *   Interstitial ca-app-pub-4152645272793712/6487491379
 *   Rewarded     ca-app-pub-4152645272793712/6842568802
 * and the same App ID in AndroidManifest.xml. With real IDs,
 * NEVER tap your own ads (invalid traffic = AdMob ban).
 */
public final class AdsConfig {
    private AdsConfig() { }

    // Google TEST AdMob IDs (v1.17 test build)
    public static final String ADMOB_APP_ID =
            "ca-app-pub-3940256099942544~3347511713";
    public static final String BANNER_UNIT_ID =
            "ca-app-pub-3940256099942544/6300978111";
    public static final String INTERSTITIAL_UNIT_ID =
            "ca-app-pub-3940256099942544/1033173712";
    public static final String REWARDED_UNIT_ID =
            "ca-app-pub-3940256099942544/5224354917";

    /** Play Console subscription product ID for PRO (no ads only;
     *  price is set in Play Console and read from Play, never hard-coded). */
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
