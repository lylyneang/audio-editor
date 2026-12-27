package com.lyly.audioeditor;

import android.app.Activity;
import android.util.DisplayMetrics;
import android.util.Log;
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

import java.util.ArrayList;
import java.util.List;

/**
 * Google AdMob ads: top banner, interstitial before save
 * (v1.19 before save), rewarded for Watch Ads -> PRO 24h
 * (PRO = no ads only; all features are free).
 *
 * UMP consent: requested first; ads load only when consent
 * allows (canRequestAds). A refusal does NOT kill ads for
 * the whole session: init() can be retried (throttled), and
 * the privacy-options form can be reopened any time; when
 * consent later allows, ads initialise then. While consent
 * denies ads, callers get a truthful "not allowed" state and
 * the app stays fully usable without ads.
 *
 * Test IDs in this build (AdsConfig); wording in the UI says
 * so. PRO users never see ads: callers gate every placement
 * through MainActivity.isPro().
 */
public final class AdsManager {

    public interface Done { void run(); }
    /** adsAllowed = consent currently allows requesting ads. */
    public interface Ready { void run(boolean adsAllowed); }

    /** Rewarded outcomes, reported truthfully to the UI. */
    public static final int REWARD_EARNED = 0;
    public static final int REWARD_NOT_FINISHED = 1;
    public static final int REWARD_NOT_LOADED = 2;
    public static final int REWARD_CONSENT_DENIED = 3;
    public static final int REWARD_SHOW_FAILED = 4;
    public interface RewardDone { void run(int result); }

    private static final long CONSENT_RETRY_GAP_MS = 60L * 1000;
    private static final long LOAD_RETRY_GAP_MS = 10L * 1000;

    private final Activity activity;
    private boolean consentInFlight;
    private long lastConsentTryMs;
    // v1.27 (Lyly: right after opening, work screens would
    // not open until ads loaded): the UMP consent form must
    // NEVER appear on the launch/home path. On old Play
    // Services its invisible activity eats every touch.
    // Background init only refreshes consent info silently;
    // the form shows only on explicit ad demand (Save gate,
    // Watch Ads tap, privacy options), at most once a minute.
    private boolean consentFormWanted;
    private long lastConsentFormMs;
    private boolean initialized;
    private final List<Ready> readyWaiters = new ArrayList<Ready>();
    private AdView banner;
    private FrameLayout bannerParent;
    private boolean bannerLoaded;
    private boolean bannerLoading;
    // v1.22 banner never showed: failure was swallowed and
    // the collapsed slot never retried. Keep the last error
    // for diagnostics and retry with backoff while attached.
    private String lastBannerError = "";
    private int bannerFailCount;
    private final android.os.Handler bannerHandler =
            new android.os.Handler(
                    android.os.Looper.getMainLooper());
    private final Runnable bannerRetry = new Runnable() {
        @Override public void run() {
            if (bannerParent != null && initialized
                    && !bannerLoaded) {
                loadBanner();
            }
        }
    };
    private InterstitialAd interstitial;
    private boolean interstitialLoading;
    private long interstitialFailMs;
    private long interstitialLoadedMs;
    /** Loaded interstitials go stale; never show an old one. */
    private static final long INTERSTITIAL_MAX_AGE_MS =
            50L * 60 * 1000;
    private RewardedAd rewarded;
    private boolean rewardedLoading;
    private long rewardedFailMs;

    public AdsManager(Activity activity) {
        this.activity = activity;
    }

    /** True when UMP consent currently allows requesting ads. */
    public boolean canRequestAds() {
        try {
            return UserMessagingPlatform.getConsentInformation(activity)
                    .canRequestAds();
        } catch (Exception e) {
            return false;
        }
    }

    public boolean isInitialized() { return initialized; }

    /**
     * UMP consent, then Mobile Ads init + preload. Safe to
     * call often: retries after a refusal are throttled to
     * once a minute unless force is set (user tapped a retry /
     * privacy entry). onReady always runs with the current
     * consent result, so the UI can explain a no-ads state.
     */
    public void init(boolean force, final Ready onReady) {
        if (initialized) {
            if (onReady != null) onReady.run(true);
            return;
        }
        if (onReady != null) readyWaiters.add(onReady);
        if (force) consentFormWanted = true;
        final ConsentInformation consent =
                UserMessagingPlatform.getConsentInformation(activity);
        // Consent already allows ads (cached from an earlier
        // session): start ads at once, no consent form, no
        // invisible activity over the home screen. This is
        // the normal launch path.
        if (consent.canRequestAds()) {
            consentFormWanted = false;
            startAds(consent);
            return;
        }
        if (consentInFlight) return;
        long now = System.currentTimeMillis();
        if (!force && lastConsentTryMs > 0
                && now - lastConsentTryMs < CONSENT_RETRY_GAP_MS) {
            drainReady(false);
            return;
        }
        consentInFlight = true;
        lastConsentTryMs = now;
        ConsentRequestParameters params =
                new ConsentRequestParameters.Builder().build();
        consent.requestConsentInfoUpdate(activity, params,
                new ConsentInformation.OnConsentInfoUpdateSuccessListener() {
                    @Override public void onConsentInfoUpdateSuccess() {
                        consentInFlight = false;
                        if (consent.canRequestAds()) {
                            consentFormWanted = false;
                            startAds(consent);
                        } else if (consentFormWanted
                                && System.currentTimeMillis()
                                        - lastConsentFormMs
                                        >= CONSENT_RETRY_GAP_MS) {
                            // Explicit ad demand only: the user
                            // tapped Save / Watch Ads, so showing
                            // the form now cannot block work entry.
                            consentFormWanted = false;
                            lastConsentFormMs =
                                    System.currentTimeMillis();
                            UserMessagingPlatform
                                .loadAndShowConsentFormIfRequired(
                                    activity,
                                    new ConsentForm
                                        .OnConsentFormDismissedListener() {
                                        @Override public void
                                                onConsentFormDismissed(
                                                FormError error) {
                                            startAds(consent);
                                        }
                                    });
                        } else {
                            // Background launch path: form stays
                            // pending, app fully usable, banner
                            // slot stays collapsed. Never block.
                            consentFormWanted = false;
                            drainReady(false);
                        }
                    }
                },
                new ConsentInformation.OnConsentInfoUpdateFailureListener() {
                    @Override public void onConsentInfoUpdateFailure(
                            FormError error) {
                        consentInFlight = false;
                        consentFormWanted = false;
                        lastBannerError = "consent "
                                + (error == null ? "?"
                                        : error.getErrorCode()
                                                + " "
                                                + error.getMessage());
                        Log.d("AudioEditorAds",
                                "consent update failed: "
                                        + lastBannerError);
                        startAds(consent);
                    }
                });
    }

    private void drainReady(boolean allowed) {
        List<Ready> waiters = new ArrayList<Ready>(readyWaiters);
        readyWaiters.clear();
        for (Ready r : waiters) r.run(allowed);
    }

    private void startAds(ConsentInformation consent) {
        if (!consent.canRequestAds()) {
            // Graceful no-ads state; a later init(true) or the
            // privacy-options form can still turn ads on.
            drainReady(false);
            return;
        }
        if (initialized) { drainReady(true); return; }
        initialized = true;
        MobileAds.initialize(activity, status -> {
            Log.d("AudioEditorAds", "MobileAds init: " + status);
            // v1.28: banner first, fullscreen preloads in
            // later staggered steps. Loading all three in
            // this one callback burst the main thread on
            // the Vivo and ate tile taps before the banner
            // popped. Save/Watch demand loads on tap anyway.
            loadBanner();
            bannerHandler.postDelayed(new Runnable() {
                @Override public void run() {
                    loadInterstitial();
                }
            }, 4000);
            bannerHandler.postDelayed(new Runnable() {
                @Override public void run() {
                    loadRewarded();
                }
            }, 8000);
            drainReady(true);
        });
    }

    public boolean privacyOptionsRequired() {
        try {
            return UserMessagingPlatform.getConsentInformation(activity)
                    .getPrivacyOptionsRequirementStatus()
                    == ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Reopen the UMP privacy-options form. Afterwards consent
     * is re-checked: if it now allows ads and ads never
     * initialised, they initialise here. onDone reports the
     * resulting ads-allowed state either way.
     */
    public void showPrivacyOptions(final Ready onDone) {
        UserMessagingPlatform.showPrivacyOptionsForm(activity,
                new ConsentForm.OnConsentFormDismissedListener() {
                    @Override public void onConsentFormDismissed(FormError e) {
                        if (canRequestAds() && !initialized) {
                            init(true, onDone);
                        } else if (onDone != null) {
                            onDone.run(canRequestAds());
                        }
                    }
                });
    }

    // ---- Banner (top, Free plan only) ----
    /**
     * Attach the banner once. Returning home re-attaches the
     * same AdView without reloading it (AdMob auto-refreshes);
     * a fresh load happens only if none ever loaded.
     */
    public void attachBanner(FrameLayout container) {
        bannerParent = container;
        // v1.27: do not create the AdView (a WebView) on the
        // launch path. Remember the slot only; the view is
        // created after ads initialise, in the background,
        // while the user is already working. The slot stays
        // collapsed (GONE) until an ad actually loads, so it
        // can never cover or intercept tile taps.
        if (!initialized) return;
        ensureBannerView();
        if (bannerLoaded) {
            container.setVisibility(android.view.View.VISIBLE);
        } else {
            loadBanner();
        }
    }

    /** Create + attach the AdView once ads are ready. */
    private void ensureBannerView() {
        if (banner == null) {
            banner = new AdView(activity);
            banner.setAdUnitId(AdsConfig.BANNER_UNIT_ID);
            banner.setAdSize(AdSize.BANNER); // fixed 320x50
            banner.setAdListener(new com.google.android.gms.ads.AdListener() {
                @Override public void onAdLoaded() {
                    bannerLoading = false;
                    bannerLoaded = true;
                    bannerFailCount = 0;
                    lastBannerError = "";
                    bannerHandler.removeCallbacks(bannerRetry);
                    Log.d("AudioEditorAds", "banner loaded");
                    if (bannerParent != null) {
                        bannerParent.setVisibility(
                                android.view.View.VISIBLE);
                    }
                }
                @Override public void onAdFailedToLoad(LoadAdError e) {
                    bannerLoading = false;
                    bannerLoaded = false;
                    bannerFailCount++;
                    lastBannerError = e == null ? "?"
                            : e.getCode() + " " + e.getMessage();
                    Log.d("AudioEditorAds", "banner failed #"
                            + bannerFailCount + ": "
                            + lastBannerError);
                    // Collapse slot: failed/slow banner must
                    // never leave a blocking strip — but retry
                    // in the background (15s,30s,60s,120s cap)
                    // so one slow-internet failure is not
                    // "banner never shows" for the whole session.
                    if (bannerParent != null) {
                        bannerParent.setVisibility(
                                android.view.View.GONE);
                        long delay = Math.min(120000L,
                                15000L << Math.min(3,
                                        bannerFailCount - 1));
                        bannerHandler.removeCallbacks(bannerRetry);
                        bannerHandler.postDelayed(bannerRetry, delay);
                    }
                }
            });
        }
        if (bannerParent != null
                && banner.getParent() != bannerParent) {
            if (banner.getParent() != null) {
                ((ViewGroup) banner.getParent()).removeView(banner);
            }
            float density = activity.getResources()
                    .getDisplayMetrics().density;
            bannerParent.addView(banner, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    (int) (50 * density + 0.5f)));
        }
    }

    /** Remove the banner (PRO / auth screen): no ad over login. */
    public void detachBanner() {
        bannerHandler.removeCallbacks(bannerRetry);
        if (banner != null && banner.getParent() != null) {
            ((ViewGroup) banner.getParent()).removeView(banner);
        }
        bannerParent = null;
    }

    private AdSize adaptiveSize() {
        DisplayMetrics dm = activity.getResources().getDisplayMetrics();
        int widthDp = (int) (dm.widthPixels / dm.density);
        return AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize(
                activity, widthDp);
    }

    private void loadBanner() {
        if (bannerParent == null || bannerLoading) return;
        if (bannerLoaded) {
            bannerParent.setVisibility(android.view.View.VISIBLE);
            return;
        }
        ensureBannerView();
        bannerLoading = true;
        Log.d("AudioEditorAds", "banner loadAd");
        banner.loadAd(new AdRequest.Builder().build());
    }

    /** Reload on resume/home: init if needed, else load. */
    public void reloadBanner() {
        if (bannerLoading) return;
        if (bannerLoaded) {
            // Already-loaded banner returning to the slot
            // (e.g. back from auth/PRO): show it again at
            // once; no new load callback will fire.
            if (bannerParent != null) {
                ensureBannerView();
                bannerParent.setVisibility(
                        android.view.View.VISIBLE);
            }
            return;
        }
        // v1.27: never initialise consent/ads from a banner
        // reload. updateProBadge/updateBannerVisibility call
        // this 400ms after launch; init belongs only to the
        // deferred background start or explicit ad demand.
        if (!initialized) return;
        loadBanner();
    }

    public boolean bannerLoaded() { return bannerLoaded; }

    /** Short diagnostics for the version-line tap. */
    public String diagnostics() {
        return "init=" + initialized
                + " consent=" + canRequestAds()
                + " banner=" + (bannerLoaded ? "loaded"
                        : bannerLoading ? "loading" : "none")
                + (lastBannerError.isEmpty() ? ""
                        : " err=" + lastBannerError);
    }

    public void bannerPause() { if (banner != null) banner.pause(); }
    public void bannerResume() { if (banner != null) banner.resume(); }
    public void bannerDestroy() {
        bannerHandler.removeCallbacks(bannerRetry);
        if (banner != null) banner.destroy();
    }

    // ---- Interstitial (frequency capped by caller, Free plan) ----
    public void loadInterstitial() {
        if (interstitial != null && interstitialLoadedMs > 0
                && System.currentTimeMillis() - interstitialLoadedMs
                        > INTERSTITIAL_MAX_AGE_MS) {
            interstitial = null; // stale: discard, reload below
            interstitialLoadedMs = 0;
        }
        if (!initialized || interstitial != null || interstitialLoading) return;
        if (System.currentTimeMillis() - interstitialFailMs
                < LOAD_RETRY_GAP_MS && interstitialFailMs > 0) return;
        interstitialLoading = true;
        InterstitialAd.load(activity, AdsConfig.INTERSTITIAL_UNIT_ID,
                new AdRequest.Builder().build(),
                new InterstitialAdLoadCallback() {
                    @Override public void onAdLoaded(InterstitialAd ad) {
                        interstitialLoading = false;
                        interstitial = ad;
                        interstitialLoadedMs =
                                System.currentTimeMillis();
                    }
                    @Override public void onAdFailedToLoad(LoadAdError e) {
                        interstitialLoading = false;
                        interstitial = null;
                        interstitialFailMs = System.currentTimeMillis();
                    }
                });
    }

    public boolean interstitialReady() {
        if (interstitial == null) return false;
        if (interstitialLoadedMs > 0
                && System.currentTimeMillis() - interstitialLoadedMs
                        > INTERSTITIAL_MAX_AGE_MS) {
            interstitial = null;
            interstitialLoadedMs = 0;
            loadInterstitial();
            return false;
        }
        return true;
    }

    /**
     * Show the interstitial. onShown runs when the ad actually
     * presents (onAdShowedFullScreenContent); onDone runs once
     * on dismiss/failure. If no ad is ready, the activity is
     * gone, or show() throws, onDone runs immediately: the
     * user is never blocked from the work screen (v1.18
     * fail-open; v1.17 could latch the tile gate forever when
     * neither callback fired).
     */
    public void showInterstitial(final Done onShown,
                                 final Done onDone) {
        if (!interstitialReady()
                || activity.isFinishing() || activity.isDestroyed()) {
            loadInterstitial();
            if (onDone != null) onDone.run();
            return;
        }
        final InterstitialAd ad = interstitial;
        interstitial = null;
        interstitialLoadedMs = 0;
        final boolean[] reported = new boolean[]{false};
        try {
            ad.setFullScreenContentCallback(
                    new FullScreenContentCallback() {
                @Override public void onAdShowedFullScreenContent() {
                    Log.d("AudioEditorAds", "interstitial showed");
                    if (onShown != null) onShown.run();
                }
                @Override public void onAdDismissedFullScreenContent() {
                    Log.d("AudioEditorAds", "interstitial dismissed");
                    loadInterstitial();
                    if (!reported[0]) {
                        reported[0] = true;
                        if (onDone != null) onDone.run();
                    }
                }
                @Override public void onAdFailedToShowFullScreenContent(
                        AdError e) {
                    Log.d("AudioEditorAds",
                            "interstitial failed to show: "
                                    + (e == null ? "?" : e.getCode()));
                    loadInterstitial();
                    if (!reported[0]) {
                        reported[0] = true;
                        if (onDone != null) onDone.run();
                    }
                }
            });
            ad.show(activity);
        } catch (Throwable t) {
            Log.d("AudioEditorAds", "interstitial show threw: " + t);
            loadInterstitial();
            if (!reported[0]) {
                reported[0] = true;
                if (onDone != null) onDone.run();
            }
        }
    }

    // ---- Rewarded (Watch Ads: 3 earned = PRO 24h, no ads only) ----
    public void loadRewarded() {
        if (!initialized || rewarded != null || rewardedLoading) return;
        if (System.currentTimeMillis() - rewardedFailMs
                < LOAD_RETRY_GAP_MS && rewardedFailMs > 0) return;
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
                        rewardedFailMs = System.currentTimeMillis();
                    }
                });
    }

    public boolean rewardedReady() { return rewarded != null; }
    public boolean rewardedLoading() { return rewardedLoading; }

    /**
     * Show one rewarded ad and report the truthful outcome:
     * EARNED only on the earned-reward callback; NOT_LOADED
     * when no ad is ready (a load is kicked off for retry);
     * CONSENT_DENIED when UMP consent forbids ads;
     * NOT_FINISHED when dismissed early; SHOW_FAILED on error.
     */
    public void showRewarded(final RewardDone onDone) {
        if (!canRequestAds()) {
            if (onDone != null) onDone.run(REWARD_CONSENT_DENIED);
            return;
        }
        if (rewarded == null) {
            loadRewarded();
            if (onDone != null) onDone.run(REWARD_NOT_LOADED);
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
                    if (onDone != null) {
                        onDone.run(earned[0]
                                ? REWARD_EARNED : REWARD_NOT_FINISHED);
                    }
                }
            }
            @Override public void onAdFailedToShowFullScreenContent(
                    AdError e) {
                loadRewarded();
                if (!reported[0]) {
                    reported[0] = true;
                    if (onDone != null) onDone.run(REWARD_SHOW_FAILED);
                }
            }
        });
        try {
            ad.show(activity, new OnUserEarnedRewardListener() {
                @Override public void onUserEarnedReward(RewardItem item) {
                    earned[0] = true;
                }
            });
        } catch (Throwable t) {
            Log.d("AudioEditorAds", "rewarded show threw: " + t);
            loadRewarded();
            if (!reported[0]) {
                reported[0] = true;
                if (onDone != null) onDone.run(REWARD_SHOW_FAILED);
            }
        }
    }
}
