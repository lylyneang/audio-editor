package com.lyly.audioeditor;

import android.app.Activity;
import android.util.DisplayMetrics;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import com.google.android.gms.ads.AdError;
import com.google.android.gms.ads.AdRequest;
import com.google.android.gms.ads.AdSize;
import com.google.android.gms.ads.AdView;
import com.google.android.gms.ads.FullScreenContentCallback;
import com.google.android.gms.ads.LoadAdError;
import com.google.android.gms.ads.MobileAds;
import com.google.android.gms.ads.OnUserEarnedRewardListener;
import com.google.android.gms.ads.interstitial.InterstitialAd;
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback;
import com.google.android.gms.ads.rewarded.RewardItem;
import com.google.android.gms.ads.rewarded.RewardedAd;
import com.google.android.gms.ads.rewarded.RewardedAdLoadCallback;
import com.google.android.ump.ConsentForm;
import com.google.android.ump.ConsentInformation;
import com.google.android.ump.ConsentRequestParameters;
import com.google.android.ump.FormError;
import com.google.android.ump.UserMessagingPlatform;

/**
 * Real Google AdMob ads (v1.12): top banner, interstitial
 * before work screens, rewarded for Watch Ads -> PRO 24h.
 * UMP consent is requested first; ads load only when consent
 * allows (canRequestAds). Test IDs until Lyly's real IDs
 * are put in AdsConfig. PRO users never see ads: callers
 * gate every placement through MainActivity.isPro().
 */
public final class AdsManager {

    public interface Done { void run(); }
    public interface RewardDone { void run(boolean earned); }

    private final Activity activity;
    private boolean consentChecked;
    private boolean initialized;
    private AdView banner;
    private InterstitialAd interstitial;
    private boolean interstitialLoading;
    private RewardedAd rewarded;
    private boolean rewardedLoading;

    public AdsManager(Activity activity) {
        this.activity = activity;
    }

    /** UMP consent, then Mobile Ads init + preload. Safe to call often. */
    public void init(final Done onReady) {
        if (initialized) { if (onReady != null) onReady.run(); return; }
        if (consentChecked) return;
        consentChecked = true;
        final ConsentInformation consent =
                UserMessagingPlatform.getConsentInformation(activity);
        ConsentRequestParameters params =
                new ConsentRequestParameters.Builder().build();
        consent.requestConsentInfoUpdate(activity, params,
                new ConsentInformation.OnConsentInfoUpdateSuccessListener() {
                    @Override public void onConsentInfoUpdateSuccess() {
                        UserMessagingPlatform.loadAndShowConsentFormIfRequired(
                                activity,
                                new ConsentForm.OnConsentFormDismissedListener() {
                                    @Override public void onConsentFormDismissed(
                                            FormError error) {
                                        startAds(consent, onReady);
                                    }
                                });
                    }
                },
                new ConsentInformation.OnConsentInfoUpdateFailureListener() {
                    @Override public void onConsentInfoUpdateFailure(
                            FormError error) {
                        startAds(consent, onReady);
                    }
                });
    }

    private void startAds(ConsentInformation consent, final Done onReady) {
        if (!consent.canRequestAds()) return;
        if (initialized) { if (onReady != null) onReady.run(); return; }
        initialized = true;
        MobileAds.initialize(activity, status -> {
            loadBanner();
            loadInterstitial();
            loadRewarded();
            if (onReady != null) onReady.run();
        });
    }

    public boolean privacyOptionsRequired() {
        return UserMessagingPlatform.getConsentInformation(activity)
                .getPrivacyOptionsRequirementStatus()
                == ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED;
    }

    public void showPrivacyOptions(final Done onDone) {
        UserMessagingPlatform.showPrivacyOptionsForm(activity,
                new ConsentForm.OnConsentFormDismissedListener() {
                    @Override public void onConsentFormDismissed(FormError e) {
                        if (onDone != null) onDone.run();
                    }
                });
    }

    // ---- Banner (top, Free plan only) ----
    public void attachBanner(FrameLayout container) {
        if (banner == null) {
            banner = new AdView(activity);
            banner.setAdUnitId(AdsConfig.BANNER_UNIT_ID);
            banner.setAdSize(adaptiveSize());
        }
        if (banner.getParent() != null) {
            ((ViewGroup) banner.getParent()).removeView(banner);
        }
        container.addView(banner, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        if (initialized) loadBanner();
    }

    private AdSize adaptiveSize() {
        DisplayMetrics dm = activity.getResources().getDisplayMetrics();
        int widthDp = (int) (dm.widthPixels / dm.density);
        return AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize(
                activity, widthDp);
    }

    private void loadBanner() {
        if (banner != null) banner.loadAd(new AdRequest.Builder().build());
    }

    public void bannerPause() { if (banner != null) banner.pause(); }
    public void bannerResume() { if (banner != null) banner.resume(); }
    public void bannerDestroy() { if (banner != null) banner.destroy(); }

    // ---- Interstitial (1 per feature entry, Free plan) ----
    public void loadInterstitial() {
        if (!initialized || interstitial != null || interstitialLoading) return;
        interstitialLoading = true;
        InterstitialAd.load(activity, AdsConfig.INTERSTITIAL_UNIT_ID,
                new AdRequest.Builder().build(),
                new InterstitialAdLoadCallback() {
                    @Override public void onAdLoaded(InterstitialAd ad) {
                        interstitialLoading = false;
                        interstitial = ad;
                    }
                    @Override public void onAdFailedToLoad(LoadAdError e) {
                        interstitialLoading = false;
                        interstitial = null;
                    }
                });
    }

    public boolean interstitialReady() { return interstitial != null; }

    /**
     * Show the interstitial, then run onDone on dismiss/failure.
     * If no ad is ready, onDone runs immediately: the user is
     * never blocked from the work screen.
     */
    public void showInterstitial(final Done onDone) {
        if (interstitial == null) {
            loadInterstitial();
            if (onDone != null) onDone.run();
            return;
        }
        final InterstitialAd ad = interstitial;
        interstitial = null;
        ad.setFullScreenContentCallback(new FullScreenContentCallback() {
            @Override public void onAdDismissedFullScreenContent() {
                loadInterstitial();
                if (onDone != null) onDone.run();
            }
            @Override public void onAdFailedToShowFullScreenContent(
                    AdError e) {
                loadInterstitial();
                if (onDone != null) onDone.run();
            }
        });
        ad.show(activity);
    }

    // ---- Rewarded (Watch Ads: 3 earned = PRO 24h) ----
    public void loadRewarded() {
        if (!initialized || rewarded != null || rewardedLoading) return;
        rewardedLoading = true;
        RewardedAd.load(activity, AdsConfig.REWARDED_UNIT_ID,
                new AdRequest.Builder().build(),
                new RewardedAdLoadCallback() {
                    @Override public void onAdLoaded(RewardedAd ad) {
                        rewardedLoading = false;
                        rewarded = ad;
                    }
                    @Override public void onAdFailedToLoad(LoadAdError e) {
                        rewardedLoading = false;
                        rewarded = null;
                    }
                });
    }

    public boolean rewardedReady() { return rewarded != null; }

    /**
     * Show one rewarded ad. onDone(true) only when the earned
     * reward callback fires; dismissing early or a load/show
     * failure reports false and does not count.
     */
    public void showRewarded(final RewardDone onDone) {
        if (rewarded == null) {
            loadRewarded();
            if (onDone != null) onDone.run(false);
            return;
        }
        final RewardedAd ad = rewarded;
        rewarded = null;
        final boolean[] earned = new boolean[]{false};
        final boolean[] reported = new boolean[]{false};
        ad.setFullScreenContentCallback(new FullScreenContentCallback() {
            @Override public void onAdDismissedFullScreenContent() {
                loadRewarded();
                if (!reported[0]) {
                    reported[0] = true;
                    if (onDone != null) onDone.run(earned[0]);
                }
            }
            @Override public void onAdFailedToShowFullScreenContent(
                    AdError e) {
                loadRewarded();
                if (!reported[0]) {
                    reported[0] = true;
                    if (onDone != null) onDone.run(false);
                }
            }
        });
        ad.show(activity, new OnUserEarnedRewardListener() {
            @Override public void onUserEarnedReward(RewardItem item) {
                earned[0] = true;
            }
        });
    }
}
