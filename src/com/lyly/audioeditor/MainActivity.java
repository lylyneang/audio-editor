package com.lyly.audioeditor;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.ExifInterface;
import android.media.MediaMetadataRetriever;
import android.media.MediaRecorder;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Debug;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.provider.Settings;
import android.provider.OpenableColumns;
import android.speech.RecognitionListener;
import android.util.Log;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.WindowInsets;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Audio Editor for Lyly: Google AdMob ads (banner top /
 * interstitial capped / rewarded 3 = PRO 24h) and Play
 * Billing PRO subscription pro_monthly. PRO = NO ADS ONLY:
 * every feature is free for everyone. This build uses Google
 * TEST ad IDs (AdsConfig) and the UI says so.
 * No working panel/toast (user request v1.16); errors still show.
 */
public class MainActivity extends Activity {

    private static final int REQ_PICK = 1001;
    private static final int REQ_SAVE_AS = 1002;
    private static final int NAVY = 0xFF0A1030;
    private static final int PANEL = 0xFF141C4A;
    private static final int PANEL2 = 0xFF1B2560;
    private static final int GOLD = 0xFFFFC233;
    private static final int CYAN = 0xFF35C4FF;
    private static final int MUTED = 0xFF9FB4FF;

    static final String OP_TRIM = "trim";
    static final String OP_MULTI = "multi";
    static final String OP_MERGE = "merge";
    static final String OP_MIX = "mix";
    static final String OP_SPLIT = "split";
    static final String OP_INSERT = "insert";
    static final String OP_VOLUME = "volume";
    static final String OP_V2MP3 = "v2mp3";
    static final String OP_MP32V = "mp32v";
    static final String OP_NOISE = "noise";
    static final String OP_EQ = "equalizer";
    static final String OP_TTS = "text2audio";
    static final String OP_STT = "speech2text";
    static final String OP_VOICE = "voicechanger";
    static final String OP_REC = "recorder";
    static final String OP_WAV = "convertwav";
    static final String OP_MASTER = "mastering";
    private static final int REQ_MIC = 2001;

    /** Counts every button/control created, for the progress-feedback audit. */
    static int controlCount = 0;

    private FrameLayout content;
    private ScrollView createView;
    private ScrollView outputsView;
    private ScrollView toolView;
    private LinearLayout outputsList;
    private TextView proBadge;
    private Button navCreate;
    private Button navOutputs;
    private View headerView;
    private View subtitleView;
    private View bannerView;
    private View bottomView;
    private boolean langFromAuth;

    // Current tool screen state. File slots are isolated per
    // tool: each tool has its own slot list, so files chosen in
    // one tool never leak into another (Merge can only export
    // tracks chosen in Merge). `files` is the current tool's list.
    private String currentOp;
    private final ToolFiles<Uri> toolFiles = new ToolFiles<Uri>();
    private List<Uri> files = new ArrayList<Uri>(); // slots, may contain nulls
    // Slot snapshot for the running export job, so navigating to
    // another tool mid-job cannot change what the job decodes.
    private final ThreadLocal<List<Uri>> jobSlots =
            new ThreadLocal<List<Uri>>();
    // Probe results cached per file (extractor open is not free).
    private final Map<String, double[]> probeCache =
            new ConcurrentHashMap<String, double[]>();
    private final Map<String, String> nameCache =
            new ConcurrentHashMap<String, String>();
    private final java.util.Set<String> probePending =
            java.util.Collections.newSetFromMap(
                    new ConcurrentHashMap<String, Boolean>());
    // Short IO (probe/query/retriever/MediaStore/image decode)
    // off the UI thread; heavy stays for export jobs only.
    private final ExecutorService io =
            Executors.newSingleThreadExecutor();
    private final AtomicInteger probeGeneration = new AtomicInteger();
    private final AtomicInteger outputsGeneration = new AtomicInteger();
    private final AtomicInteger playerGeneration = new AtomicInteger();
    private final AtomicInteger imageGeneration = new AtomicInteger();
    private final Map<String, Integer> scrollByOp =
            new HashMap<String, Integer>();
    private File pendingSaveAs;
    private BroadcastReceiver noisyReceiver;
    private int pendingPickSlot = -1;
    // v1.29: after picking in Merge, reopen at the top so the
    // selected-files list is on screen, not scrolled away.
    private boolean scrollTopOnNextOpen;
    private MediaPlayer player;
    // v1.15 live preview (real-time DSP while playing)
    private volatile LivePreview live;
    private volatile LiveDsp.Params liveParams;
    private Runnable liveSync;
    private volatile String liveKey;
    private SeekBar liveSeek;
    private TextView livePos;
    private final Handler liveHandler = new Handler(Looper.getMainLooper());
    private TextView infoText;
    // Double-tap / busy guard: one heavy job at a time on a single
    // executor, save/auto buttons disabled while it runs. No
    // working panel/toast (user rule) — buttons just grey out.
    private final ExecutorService heavy =
            Executors.newSingleThreadExecutor();
    private final AtomicBoolean jobRunning = new AtomicBoolean(false);
    // v1.22 (Lyly): after the save ads finish, saving keeps
    // showing progress until done; only then can the user
    // leave. This overrides the v1.16 no-working-panel rule
    // ONLY for save progress (short label + real percent).
    private volatile boolean saveInProgress;
    private AlertDialog saveProgressDialog;
    private ProgressBar saveProgressBar;
    private TextView saveProgressText;
    private volatile int saveProgressShown =
            FileLogic.SAVE_PROGRESS_INDETERMINATE;
    private volatile long saveProgressLastUiMs;
    private final List<View> busyViews = new ArrayList<View>();
    // Live preview load generation: stale decodes never start
    // playing after the user leaves the screen or taps again.
    private int liveGeneration;
    private String liveLoadingKey;
    private String savedLiveKey;
    private double savedLivePosSec = -1;
    // Tool settings snapshots, restored when a screen rebuilds
    // (picker return, ad, navigation) instead of resetting.
    private final Map<String, List<int[]>> snapControls =
            new HashMap<String, List<int[]>>();
    private final Map<String, List<String>> snapTexts =
            new HashMap<String, List<String>>();
    private boolean restoringState;
    private boolean restoreScaleSliders;
    // Sound Mastering measured plan (preview = export level).
    private volatile double masterPlanGain;
    private volatile double masterPlanCorrection;
    private volatile double masterPlanTarget = -14;
    private volatile String masterPlanSig = "";
    private volatile String masterPendingSig = "";
    private int masterPlanGen;
    private Runnable masterPlanRunnable;
    // Audio focus for MediaPlayer previews.
    private AudioManager audioManager;
    private AudioFocusRequest focusRequest;
    private boolean focusHeld;

    // v1.3 Creative state
    private TextToSpeech tts;
    private boolean ttsReady;
    private volatile boolean ttsSaving;
    private volatile boolean sttListening;
    private TextView ttsStatus;
    private SpeechRecognizer recognizer;
    private EditText sttResult;
    private TextView sttStatus;
    private MediaRecorder recorder;
    private File recFile; // in-progress .part.m4a while recording
    private boolean recording;
    private boolean recPaused;
    private long recStartMs;
    private long recPausedTotalMs;
    private long recPauseStartMs;
    private final Handler recHandler = new Handler(Looper.getMainLooper());
    private TextView recTimerText;
    private ProgressBar recLevelBar;
    private Runnable pendingMicAction;

    // v1.12 real AdMob + Play Billing
    private AdsManager ads;
    private BillingManager billing;
    // v1.20: consent/ads/billing initialise ONCE per process.
    // Re-running UMP consent on every home/resume/tile tap
    // (v1.17+) can put an invisible consent activity over the
    // home screen on old Play Services, eating every touch.
    private boolean adsBillingStarted;
    // v1.27 (Lyly: right after opening, work screens would
    // not open until ads loaded): ads/billing NEVER start on
    // the launch path. Home tiles work immediately; ads
    // prepare in the background a few seconds later, while
    // the user is already working (his standing rule).
    private final Handler adsStartHandler =
            new Handler(Looper.getMainLooper());
    private Runnable deferredAdsStart;
    private int adsStartRetries;
    private long launchMs;
    // v1.28 (Lyly, Vivo: tap a work tile before the banner
    // pops and nothing opens): NO background burst may run
    // while the first tap is landing. Ads/billing/server/
    // security all wait until the user is already working
    // (3s after first work screen) or idle on home (8s),
    // and each starts in its own staggered step.
    private long firstWorkOpenedMs;
    private long firstHomeMs;
    private Runnable deferredBackgroundInit;
    private boolean backgroundInitDone;
    private Runnable deferredBillingStart;
    private int toolBuildGen;
    // v1.20 (Lyly): no internet = PRO features closed,
    // only non-PRO features open (everyone, incl. paid PRO).
    private final List<View> premiumTiles = new ArrayList<View>();
    private FrameLayout bannerContainer;
    private String proPrice; // formatted price from Play only
    private TextView proPriceView; // open PRO dialog price line
    private Runnable pendingSave; // save waiting behind the ad (v1.19)
    private boolean interstitialShowing; // double-tap race guard
    // v1.18 fail-open gate, v1.19 moved to Save: a lost ad
    // callback must never latch saving. Generation makes late
    // callbacks no-ops; watchdog/resume recovery saves anyway.
    private long interstitialSinceMs;
    private boolean interstitialShown;
    private boolean pausedWhileInterstitial;
    private int interstitialGen;
    private final Handler interstitialHandler =
            new Handler(Looper.getMainLooper());
    private Runnable interstitialWatchdog;
    private Button saveWaitButton; // small Save button tapped
    private String saveWaitButtonText;
    private Runnable saveAdPoll;
    private long saveAdWaitSinceMs;
    private int saveAdsWatched;
    private int saveAdsRequired = 1; // 3 PRO feature, 1 normal
    private boolean shellVisible; // banner never over auth
    private String langReturnOp; // screen to return to after language
    private final Handler proHandler = new Handler(Looper.getMainLooper());
    private final Runnable proRefresh = new Runnable() {
        @Override public void run() {
            updateProBadge(); // 24h expiry refreshes badge
            if (!isPro() && bannerView != null
                    && bannerView.getVisibility()
                            != View.VISIBLE) {
                scheduleAdsAndBilling(); // banner returns
            }
            scheduleProRefresh();
        }
    };

    // v1.11 Watch Ads: ads completed in the current 3-ad run
    private int watchAdsWatched = 0;

    private String T(String khmer) { return Strings.t(khmer); }

    /** Submit IO work; after onDestroy shutdown it is dropped
     *  silently instead of crashing with RejectedExecution. */
    private void safeIo(Runnable r) {
        try { io.execute(r); } catch (Exception ignored) { }
    }

    private void safeHeavy(Runnable r) {
        try { heavy.execute(r); } catch (Exception ignored) { }
    }

    private SharedPreferences prefs() {
        return getSharedPreferences("audio_editor", MODE_PRIVATE);
    }

    private String accountEmail() {
        return prefs().getString("acct_email", "");
    }

    // ---- Clock-tamper guard (time-based PRO) ----
    // High-water mark record in prefs: pro_clock_hwm_ms +
    // pro_clock_elapsed_ms + pro_clock_boot + pro_clock_hmac
    // (see ProLogic/Security). Effective now never goes
    // below the mark and advances with monotonic elapsed
    // time within the same boot, so setting the phone
    // clock back cannot extend Watch-Ads/Server PRO.
    // Tampered/deleted guard fails closed for time-based
    // PRO only; paid subscription PRO and offline login
    // are unaffected. The guard record is never removed
    // by logout/account reset.
    private long clockAnchorEffMs = -1L;
    private long clockAnchorElapsedMs;
    private static final long CLOCK_PERSIST_GAP_MS = 30000L;

    private long bootCount() {
        try {
            return Settings.Global.getInt(getContentResolver(),
                    Settings.Global.BOOT_COUNT, -1);
        } catch (Exception e) {
            return -1L;
        }
    }

    private Map<String, ?> allPrefs() {
        try {
            Map<String, ?> all = prefs().getAll();
            return all == null
                    ? Collections.<String, Object>emptyMap()
                    : all;
        } catch (Exception e) {
            return Collections.<String, Object>emptyMap();
        }
    }

    private int clockGuardState(Map<String, ?> all) {
        boolean any = all.containsKey("pro_clock_hwm_ms")
                || all.containsKey("pro_clock_elapsed_ms")
                || all.containsKey("pro_clock_boot")
                || all.containsKey("pro_clock_hmac");
        return ProLogic.clockGuardState(any,
                all.get("pro_clock_hwm_ms"),
                all.get("pro_clock_elapsed_ms"),
                all.get("pro_clock_boot"),
                all.get("pro_clock_hmac"));
    }

    /** A v2 (guard-required) time grant is stored. */
    private boolean hasGuardRequiredGrant(Map<String, ?> all) {
        Long pu = ProLogic.clockStoredMs(all.get("pro_until_ms"));
        Object ph = all.get("pro_hmac");
        if (pu != null && ph instanceof String
                && Security.proValidV2(pu.longValue(),
                        accountEmail(), (String) ph)) {
            return true;
        }
        Object em = all.get("server_pro_email");
        Long su = ProLogic.clockStoredMs(
                all.get("server_pro_until_ms"));
        Object sh = all.get("server_pro_hmac");
        return em instanceof String && su != null
                && sh instanceof String
                && ((String) em).equalsIgnoreCase(accountEmail())
                && Security.serverProValidV2(su.longValue(),
                        (String) em, (String) sh);
    }

    private void writeClockGuard(SharedPreferences.Editor ed,
                                 long markMs,
                                 boolean resetAnchor) {
        long elapsed = SystemClock.elapsedRealtime();
        long boot = bootCount();
        ed.putLong("pro_clock_hwm_ms", markMs)
                .putLong("pro_clock_elapsed_ms", elapsed)
                .putLong("pro_clock_boot", boot)
                .putString("pro_clock_hmac",
                        Security.clockTag(markMs, elapsed, boot));
        if (resetAnchor || clockAnchorEffMs < markMs) {
            clockAnchorEffMs = markMs;
            clockAnchorElapsedMs = elapsed;
        }
    }

    /**
     * Effective now for PRO expiry, or -1 when the guard
     * is tampered (time-based PRO fails closed). Seeds
     * the guard on first run / pre-guard upgrade (unless
     * a guard-required grant exists, which means the
     * guard was deleted: fail closed, never re-seed from
     * an untrusted wall clock). Persists mark advances
     * throttled; the stored monotonic anchor keeps the
     * extrapolation exact between persists.
     */
    private long effectiveNowMs() {
        Map<String, ?> all = allPrefs();
        int state = clockGuardState(all);
        if (state == ProLogic.CLOCK_GUARD_MISSING
                && hasGuardRequiredGrant(all)) {
            state = ProLogic.CLOCK_GUARD_TAMPERED;
        }
        if (state == ProLogic.CLOCK_GUARD_TAMPERED) {
            clockAnchorEffMs = -1L;
            return -1L;
        }
        long wall = System.currentTimeMillis();
        long elapsed = SystemClock.elapsedRealtime();
        long hwm = 0L, elapsedAt = 0L, bootAt = -1L;
        if (state == ProLogic.CLOCK_GUARD_OK) {
            hwm = ProLogic.clockStoredMs(
                    all.get("pro_clock_hwm_ms")).longValue();
            elapsedAt = ProLogic.clockStoredMs(
                    all.get("pro_clock_elapsed_ms")).longValue();
            bootAt = ProLogic.clockStoredMs(
                    all.get("pro_clock_boot")).longValue();
        }
        long eff = ProLogic.effectiveNowMs(wall, hwm,
                elapsedAt, bootAt, elapsed, bootCount(), state);
        // In-process monotonic anchor: covers clock-back
        // while running even if boot count is unavailable.
        if (clockAnchorEffMs >= 0
                && elapsed >= clockAnchorElapsedMs) {
            eff = Math.max(eff, clockAnchorEffMs
                    + (elapsed - clockAnchorElapsedMs));
        }
        if (clockAnchorEffMs < 0 || eff < clockAnchorEffMs) {
            clockAnchorEffMs = eff;
            clockAnchorElapsedMs = elapsed;
        }
        if (state == ProLogic.CLOCK_GUARD_MISSING
                || eff - hwm >= CLOCK_PERSIST_GAP_MS) {
            SharedPreferences.Editor ed = prefs().edit();
            writeClockGuard(ed, eff, false);
            ed.apply();
        }
        return eff;
    }

    /** Force-persist the current mark (onPause). */
    private void persistClockGuard() {
        try {
            long eff = effectiveNowMs();
            if (eff < 0) return;
            Long hwm = ProLogic.clockStoredMs(
                    allPrefs().get("pro_clock_hwm_ms"));
            if (hwm == null || eff > hwm.longValue()) {
                SharedPreferences.Editor ed = prefs().edit();
                writeClockGuard(ed, eff, false);
                ed.apply();
            }
        } catch (Throwable ignored) { }
    }

    /**
     * Repair/advance the guard from trusted server time
     * after a Server PRO re-check. A backwards repair
     * clears the Watch-Ads grant (see ProLogic); the
     * Server grant itself is re-verified by the check.
     */
    private void applyClockRepair(long serverNowMs) {
        if (serverNowMs <= 0) return;
        long effBefore = effectiveNowMs();
        Map<String, ?> all = allPrefs();
        int state = clockGuardState(all);
        if (effBefore < 0) {
            state = ProLogic.CLOCK_GUARD_TAMPERED;
        }
        long hwm = state == ProLogic.CLOCK_GUARD_OK
                ? ProLogic.clockStoredMs(
                        all.get("pro_clock_hwm_ms")).longValue()
                : 0L;
        long repair = ProLogic.clockRepairMs(serverNowMs,
                state, hwm, effBefore);
        if (repair < 0) return;
        boolean clears = ProLogic.clockRepairClearsWatch(
                serverNowMs, state, hwm, effBefore);
        SharedPreferences.Editor ed = prefs().edit();
        writeClockGuard(ed, repair, clears);
        if (clears) {
            ed.remove("pro_until_ms").remove("pro_hmac");
        }
        ed.apply();
    }

    /**
     * One-time clock-guard migration: seed the guard and
     * re-stamp legacy-domain time grants to the
     * guard-required v2 domains, so existing honest PRO
     * (Watch-Ads or Server, online or offline) keeps
     * working. Tampered guard: fail closed, no re-stamp.
     */
    private void migrateClockGuard() {
        try {
            if (effectiveNowMs() < 0) return;
            Map<String, ?> all = allPrefs();
            SharedPreferences.Editor ed = null;
            Long pu = ProLogic.clockStoredMs(
                    all.get("pro_until_ms"));
            Object ph = all.get("pro_hmac");
            if (pu != null && ph instanceof String
                    && !Security.proValidV2(pu.longValue(),
                            accountEmail(), (String) ph)
                    && Security.proValid(pu.longValue(),
                            accountEmail(), (String) ph)) {
                ed = prefs().edit().putString("pro_hmac",
                        Security.proTagV2(pu.longValue(),
                                accountEmail()));
            }
            Object em = all.get("server_pro_email");
            Long su = ProLogic.clockStoredMs(
                    all.get("server_pro_until_ms"));
            Object sh = all.get("server_pro_hmac");
            if (em instanceof String && su != null
                    && sh instanceof String
                    && ((String) em).equalsIgnoreCase(
                            accountEmail())
                    && !Security.serverProValidV2(su.longValue(),
                            (String) em, (String) sh)
                    && (Security.serverProValid(su.longValue(),
                                (String) em, (String) sh)
                            || Security.proValid(su.longValue(),
                                (String) em, (String) sh))) {
                if (ed == null) ed = prefs().edit();
                ed.putString("server_pro_hmac",
                        Security.serverProTagV2(su.longValue(),
                                (String) em));
            }
            if (ed != null) ed.apply();
        } catch (Throwable ignored) { }
    }

    /**
     * PRO = no ads only, tied to the logged-in account session
     * and a valid HMAC tag: editing prefs cannot grant PRO,
     * and logging out ends PRO until the account logs back in.
     * Time-based PRO is judged against effective (guarded)
     * time, never the raw wall clock; subscription PRO has
     * no local expiry and stays valid even if the clock
     * guard is tampered.
     */
    private boolean isPro() {
        SharedPreferences pf = prefs();
        boolean sub = Security.proSubValid(accountEmail(),
                pf.getString("pro_sub_tag", ""));
        long eff = effectiveNowMs();
        long rewarded = eff >= 0 ? validProUntil() : 0L;
        return ProLogic.isPro(isLoggedIn(), sub, rewarded,
                eff >= 0 ? eff : 0L)
                || (isLoggedIn() && serverProActive());
    }

    /** Free PRO granted by owner on Server (cached offline,
     *  HMAC-locked, bound to the granted email). v1.24: only
     *  for a verified email; unverified holds the grant
     *  (app, subscription and Watch-Ads PRO unaffected). */
    private boolean serverProActive() {
        Map<String, ?> all = allPrefs();
        Object emObj = all.get("server_pro_email");
        Long untilObj = ProLogic.clockStoredMs(
                all.get("server_pro_until_ms"));
        Object tagObj = all.get("server_pro_hmac");
        if (!(emObj instanceof String) || untilObj == null
                || !(tagObj instanceof String)) {
            return false;
        }
        String em = (String) emObj;
        if (em.isEmpty()
                || !em.equalsIgnoreCase(accountEmail())) {
            return false;
        }
        long until = untilObj.longValue();
        String tagHex = (String) tagObj;
        boolean v2 = Security.serverProValidV2(until, em, tagHex);
        boolean legacy = !v2
                && (Security.serverProValid(until, em, tagHex)
                        || Security.proValid(until, em, tagHex));
        if (!v2 && !legacy) return false;
        long eff = effectiveNowMs();
        if (eff < 0) return false; // guard tampered: fail closed
        if (legacy) {
            // Migration: re-stamp to guard-required domain.
            prefs().edit().putString("server_pro_hmac",
                    Security.serverProTagV2(until, em)).apply();
        }
        return ProLogic.serverGrantApplies(
                knownEmailVerified(), until, eff);
    }

    /** Verified as far as we know: live Firebase state when
     *  a server user is cached, else the last checked state
     *  bound to this account email (offline display/gate). */
    private boolean knownEmailVerified() {
        int state = ServerAuth.emailVerifiedState();
        if (state == ProLogic.VERIFY_VERIFIED) return true;
        if (state == ProLogic.VERIFY_UNVERIFIED) return false;
        SharedPreferences pf = prefs();
        return pf.getBoolean("email_verified", false)
                && accountEmail().equalsIgnoreCase(
                        pf.getString("email_verified_email", ""));
    }

    private void cacheEmailVerified(boolean verified) {
        String em = ServerAuth.currentEmail();
        if (em.isEmpty()) em = accountEmail();
        prefs().edit()
                .putBoolean("email_verified", verified)
                .putString("email_verified_email", em)
                .apply();
    }

    private boolean verifyDialogShowing;
    private long verifyResumeCheckedMs;

    /** RESEND: send the verification email again (60s gap). */
    private void resendVerification() {
        if (ServerAuth.currentEmail().isEmpty()) {
            toast(T("សូមចូលគណនី Server សិន ទើបផ្ទៀងផ្ទាត់អ៊ីមែលបាន"));
            return;
        }
        if (!hasInternet()) {
            toast(T("ត្រូវការ Internet"));
            return;
        }
        long wait = ProLogic.resendWaitSec(
                prefs().getLong("verify_sent_ms", 0L),
                System.currentTimeMillis());
        if (wait > 0) {
            toast(String.format(Locale.US,
                    T("សាកច្រើនដងពេក សូមរង់ចាំ %d វិនាទី"),
                    wait));
            return;
        }
        ServerAuth.sendVerificationEmail(new ServerAuth.Done() {
            @Override public void run(boolean ok, String error) {
                if (ok) {
                    prefs().edit().putLong("verify_sent_ms",
                            System.currentTimeMillis()).apply();
                    toast(T("បានផ្ញើអ៊ីមែលផ្ទៀងផ្ទាត់ហើយ សូមបើកអ៊ីមែល ហើយចុចតំណផ្ទៀងផ្ទាត់"));
                } else {
                    toast(T("ផ្ញើអ៊ីមែលផ្ទៀងផ្ទាត់មិនបានទេ សាកម្តងទៀត"));
                }
            }
        });
    }

    /** CHECK AGAIN: reload from Firebase (link tapped in
     *  the mail app counts, no re-login needed). */
    private void checkVerificationAgain(final boolean announce) {
        if (ServerAuth.currentEmail().isEmpty()) {
            if (announce) {
                toast(T("សូមចូលគណនី Server សិន ទើបផ្ទៀងផ្ទាត់អ៊ីមែលបាន"));
            }
            return;
        }
        if (!hasInternet()) {
            if (announce) toast(T("ត្រូវការ Internet"));
            return;
        }
        ServerAuth.reloadVerification(
                new ServerAuth.VerifyDone() {
            @Override public void run(boolean ok, int state,
                                      String error) {
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (state == ProLogic.VERIFY_VERIFIED) {
                            boolean was = knownEmailVerified();
                            cacheEmailVerified(true);
                            serverProCheckedMs = 0;
                            refreshServerPro();
                            updateProBadge();
                            if (announce || !was) {
                                toast(T("អ៊ីមែលបានផ្ទៀងផ្ទាត់ហើយ PRO ពី Server អាចបើកបាន"));
                            }
                            if ("settings".equals(currentOp)) {
                                showSettingsScreen();
                            }
                        } else if (state
                                == ProLogic.VERIFY_UNVERIFIED) {
                            cacheEmailVerified(false);
                            updateProBadge();
                            if (announce) {
                                toast(T("នៅមិនទាន់ផ្ទៀងផ្ទាត់ទេ សូមបើកអ៊ីមែល ហើយចុចតំណ រួចចុច ពិនិត្យម្តងទៀត"));
                            }
                        } else if (announce) {
                            toast(T("គណនី Server មិនបានទេ សាកម្តងទៀត"));
                        }
                    }
                });
            }
        });
    }

    /**
     * Unverified prompt: clear, dismissible, never locks
     * the app. Fresh login/register always prompts (existing
     * users at their next login); cached starts at most
     * once a day. RESEND + CHECK AGAIN + Later.
     */
    private void promptEmailVerification(boolean freshLogin,
                                         boolean justSent) {
        if (isFinishing() || isDestroyed()
                || verifyDialogShowing) return;
        // v1.27: a cached-start prompt must never land on
        // the launch path or over a work screen (Lyly could
        // not open work screens right after opening). Wait
        // for an idle moment on home; fresh login prompts
        // immediately as before.
        if (!freshLogin && (currentOp != null
                || System.currentTimeMillis() - launchMs < 6000)) {
            adsStartHandler.postDelayed(new Runnable() {
                @Override public void run() {
                    if (!isFinishing() && !isDestroyed()
                            && currentOp == null) {
                        promptEmailVerification(false, justSent);
                    }
                }
            }, 6000);
            return;
        }
        long now = System.currentTimeMillis();
        boolean hasServerUser =
                !ServerAuth.currentEmail().isEmpty();
        if (!ProLogic.verifyPromptDue(hasServerUser,
                knownEmailVerified(), freshLogin,
                prefs().getLong("verify_prompt_ms", 0L), now)) {
            return;
        }
        prefs().edit().putLong("verify_prompt_ms", now).apply();
        verifyDialogShowing = true;
        String body = (justSent
                ? T("បានផ្ញើអ៊ីមែលផ្ទៀងផ្ទាត់ហើយ សូមបើកអ៊ីមែល ហើយចុចតំណផ្ទៀងផ្ទាត់")
                        + "\n\n"
                : "")
                + T("អ៊ីមែលរបស់អ្នកមិនទាន់ផ្ទៀងផ្ទាត់ទេ។ PRO ពី Server នឹងបើកតែបន្ទាប់ពីផ្ទៀងផ្ទាត់អ៊ីមែល។ អ្នកនៅតែប្រើកម្មវិធីបានធម្មតា។");
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(T("សូមផ្ទៀងផ្ទាត់អ៊ីមែលរបស់អ្នក"))
                .setMessage(body)
                .setPositiveButton(
                        T("ផ្ញើអ៊ីមែលផ្ទៀងផ្ទាត់ម្តងទៀត"),
                        new android.content.DialogInterface
                                .OnClickListener() {
                    @Override public void onClick(
                            android.content.DialogInterface d,
                            int w) {
                        resendVerification();
                    }
                })
                .setNeutralButton(T("ពិនិត្យម្តងទៀត"),
                        new android.content.DialogInterface
                                .OnClickListener() {
                    @Override public void onClick(
                            android.content.DialogInterface d,
                            int w) {
                        checkVerificationAgain(true);
                    }
                })
                .setNegativeButton(T("ក្រោយ"), null)
                .create();
        dialog.setOnDismissListener(
                new android.content.DialogInterface
                        .OnDismissListener() {
            @Override public void onDismiss(
                    android.content.DialogInterface d) {
                verifyDialogShowing = false;
            }
        });
        dialog.show();
    }

    private long serverProCheckedMs;

    /** Check Server for a free PRO grant (login/start).
     *  Throttled; failure keeps the offline cache. */
    private void refreshServerPro() {
        if (!hasInternet()
                || ServerAuth.currentEmail().isEmpty()) return;
        long now = System.currentTimeMillis();
        if (now - serverProCheckedMs < 5L * 60 * 1000) return;
        serverProCheckedMs = now;
        final String em = ServerAuth.currentEmail()
                .trim().toLowerCase(Locale.US);
        ServerAuth.checkServerPro(new ServerAuth.ProDone() {
            @Override public void run(final long untilMs) {
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (untilMs == ProLogic
                                .SERVER_PRO_UNVERIFIED) {
                            // Grant held until the email is
                            // verified: drop any cached grant
                            // and prompt (never locks app).
                            cacheEmailVerified(false);
                            prefs().edit()
                                    .remove("server_pro_email")
                                    .remove("server_pro_until_ms")
                                    .remove("server_pro_hmac")
                                    .apply();
                            updateProBadge();
                            promptEmailVerification(false, false);
                            return;
                        }
                        if (untilMs < 0) return; // keep cache
                        cacheEmailVerified(true);
                        boolean was = isPro();
                        // Trusted server time repairs/advances
                        // the clock guard; expiry is then
                        // judged in effective time, so a
                        // clock set back cannot resurrect an
                        // expired grant. eff<0 (tampered guard,
                        // no trusted time): cache the grant
                        // but it stays inactive until repair.
                        applyClockRepair(
                                ServerAuth.lastServerNowMs());
                        long eff = effectiveNowMs();
                        SharedPreferences.Editor ed = prefs().edit();
                        if (untilMs > 0
                                && (eff < 0 || untilMs > eff)) {
                            ed.putString("server_pro_email", em)
                                    .putLong("server_pro_until_ms",
                                            untilMs)
                                    .putString("server_pro_hmac",
                                            Security.serverProTagV2(
                                                    untilMs, em));
                        } else {
                            ed.remove("server_pro_email")
                                    .remove("server_pro_until_ms")
                                    .remove("server_pro_hmac");
                        }
                        ed.apply();
                        updateProBadge();
                        scheduleProRefresh();
                        if (!was && isPro()) {
                            toast(T("PRO បើកហើយ"));
                        }
                    }
                });
            }
        });
    }

    /** Subscription PRO stored locally (before session check). */
    private boolean hasSubTag() {
        return Security.proSubValid(accountEmail(),
                prefs().getString("pro_sub_tag", ""));
    }

    /** Valid Watch-Ads PRO expiry (0 when missing, malformed,
     *  tag-invalid, or the clock guard is tampered). Legacy
     *  tags migrate to the guard-required v2 domain. */
    private long validProUntil() {
        Map<String, ?> all = allPrefs();
        Long untilObj = ProLogic.clockStoredMs(
                all.get("pro_until_ms"));
        Object tagObj = all.get("pro_hmac");
        if (untilObj == null || !(tagObj instanceof String)) {
            return 0L;
        }
        long until = untilObj.longValue();
        String tagHex = (String) tagObj;
        if (Security.proValidV2(until, accountEmail(), tagHex)) {
            return effectiveNowMs() >= 0 ? until : 0L;
        }
        if (Security.proValid(until, accountEmail(), tagHex)) {
            if (effectiveNowMs() < 0) return 0L;
            prefs().edit().putString("pro_hmac",
                    Security.proTagV2(until, accountEmail()))
                    .apply();
            return until;
        }
        return 0L;
    }

    private boolean accountIntegrityOk() {
        if (!hasAccount()) return true;
        SharedPreferences pf = prefs();
        return Security.accountValid2(pf.getString("acct_name", ""),
                pf.getString("acct_email", ""), pf.getString("acct_salt", ""),
                pf.getString("acct_hash", ""),
                pf.getString("acct_q", ""), pf.getString("acct_q_salt", ""),
                pf.getString("acct_q_hash", ""),
                pf.getString("acct_hmac", ""));
    }

    /** Stamp the account record, including recovery fields. */
    private SharedPreferences.Editor stampAccount(
            SharedPreferences.Editor ed, String name, String email,
            String salt, String hash) {
        SharedPreferences pf = prefs();
        return stampAccount(ed, name, email, salt, hash,
                pf.getString("acct_q", ""), pf.getString("acct_q_salt", ""),
                pf.getString("acct_q_hash", ""));
    }

    private SharedPreferences.Editor stampAccount(
            SharedPreferences.Editor ed, String name, String email,
            String salt, String hash, String question,
            String qSalt, String qHash) {
        return ed.putString("acct_hmac", Security.accountTag2(
                name, email, salt, hash, question, qSalt, qHash));
    }

    // ---- Login / recovery throttle (persisted, survives restart) ----
    private long loginLockSec() {
        SharedPreferences pf = prefs();
        return ProLogic.lockRemainingSec(pf.getInt("login_fails", 0),
                pf.getLong("login_last_fail_ms", 0L),
                System.currentTimeMillis());
    }

    /** True when locked out (toast already shown). */
    private boolean loginLocked() {
        long left = loginLockSec();
        if (left <= 0) return false;
        toast(String.format(Locale.US,
                T("សាកច្រើនដងពេក សូមរង់ចាំ %d វិនាទី"), left));
        return true;
    }

    private void loginFailed() {
        SharedPreferences pf = prefs();
        pf.edit().putInt("login_fails", pf.getInt("login_fails", 0) + 1)
                .putLong("login_last_fail_ms", System.currentTimeMillis())
                .apply();
    }

    private void loginSucceeded() {
        prefs().edit().remove("login_fails")
                .remove("login_last_fail_ms").apply();
    }

    /**
     * After a successful password check: migrate a legacy
     * single-round hash to PBKDF2 and re-stamp the account.
     */
    private void migratePasswordHash(String password) {
        SharedPreferences pf = prefs();
        String hash = pf.getString("acct_hash", "");
        if (!Account.needsUpgrade(hash)) {
            // Re-stamp with the v2 derived-key tag.
            stampAccount(pf.edit(), pf.getString("acct_name", ""),
                    pf.getString("acct_email", ""),
                    pf.getString("acct_salt", ""), hash).apply();
            return;
        }
        String salt = Account.newSalt();
        String newHash = Account.hashPassword(password, salt);
        stampAccount(pf.edit().putString("acct_salt", salt)
                        .putString("acct_hash", newHash),
                pf.getString("acct_name", ""), pf.getString("acct_email", ""),
                salt, newHash).apply();
    }

    /** Normalised recovery answer (trim + lower-case). */
    private static String normAnswer(String a) {
        return a == null ? "" : a.trim().toLowerCase(Locale.US);
    }

    /**
     * One-time migration from v1.10 plain flags to HMAC-tagged
     * storage, so existing PRO/account keep working once; after
     * that, hand-edited prefs are rejected.
     */
    private void migrateSecurity() {
        SharedPreferences pf = prefs();
        if (pf.getBoolean("sec_migrated_v11", false)) return;
        SharedPreferences.Editor ed = pf.edit();
        // Security 2027-01-01: untagged PRO is NOT stamped anymore.
        // The old v1.10 migration trusted a plain pro_until_ms value;
        // deleting sec_migrated_v11 let anyone forge PRO. Clear it:
        // real PRO re-grants via Play restore / server check / ads.
        if (pf.getString("pro_hmac", "").isEmpty()) {
            ed.remove("pro_until_ms");
        }
        // v1.12 release: local PRO test toggle removed.
        ed.remove("pro_unlocked_test");
        ed.remove("pro_test_tag");
        if (hasAccount() && pf.getString("acct_hmac", "").isEmpty()) {
            stampAccount(ed, pf.getString("acct_name", ""),
                    pf.getString("acct_email", ""), pf.getString("acct_salt", ""),
                    pf.getString("acct_hash", ""));
        }
        ed.putBoolean("sec_migrated_v11", true).apply();
    }

    /** SHA-256 hex of the running APK signing certificate. */
    private String signingCertSha256() {
        try {
            Signature[] sigs;
            if (Build.VERSION.SDK_INT >= 28) {
                PackageInfo pi = getPackageManager().getPackageInfo(
                        getPackageName(),
                        PackageManager.GET_SIGNING_CERTIFICATES);
                sigs = pi.signingInfo == null ? null
                        : pi.signingInfo.getApkContentsSigners();
            } else {
                @SuppressWarnings("deprecation")
                PackageInfo pi = getPackageManager().getPackageInfo(
                        getPackageName(), PackageManager.GET_SIGNATURES);
                sigs = pi.signatures;
            }
            if (sigs == null || sigs.length == 0) return "";
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(sigs[0].toByteArray());
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) sb.append(String.format("%02x", b & 0xff));
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private boolean looksRooted() {
        String[] paths = {"/system/bin/su", "/system/xbin/su",
                "/sbin/su", "/system/app/Superuser.apk",
                "/data/adb/magisk", "/system/bin/.ext/.su"};
        for (String path : paths) {
            if (new File(path).exists()) return true;
        }
        String tags = Build.TAGS;
        if (tags != null && tags.contains("test-keys")) return true;
        String[] pkgs = {"com.topjohnwu.magisk", "eu.chainfire.supersu",
                "com.koushikdutta.superuser"};
        for (String pkg : pkgs) {
            try {
                getPackageManager().getPackageInfo(pkg, 0);
                return true;
            } catch (Exception ignored) { }
        }
        return false;
    }

    /**
     * Hacker protection checks at launch. Known signing cert
     * (upload key, or Play App Signing key once configured in
     * Security) passes silently. An UNKNOWN cert warns once
     * and the app stays usable: Play re-signs uploads with
     * Google's key, so bricking on mismatch would lock out
     * every genuine Play Store install (audit issue 10).
     * Debugger/root also warn once.
     */
    private void runSecurityChecks() {
        StringBuilder warn = new StringBuilder();
        if (Security.certStatus(signingCertSha256())
                == Security.CERT_UNKNOWN
                && !prefs().getBoolean("sec_cert_warn_shown", false)) {
            warn.append(T("កម្មវិធីនេះមានហត្ថលេខាដែលមិនស្គាល់។ បើអ្នកទាញយកពី Play Store ឬពី Lyly វាមិនអីទេ តែបើមកពីកន្លែងផ្សេង សូមប្រយ័ត្ន។"));
        }
        if (!prefs().getBoolean("sec_warn_shown", false)) {
            if (Debug.isDebuggerConnected()
                    || Debug.waitingForDebugger()) {
                if (warn.length() > 0) warn.append("\n");
                warn.append(T("រកឃើញ Debugger — កម្មវិធីអាចមិនមានសុវត្ថិភាព។"));
            }
            if (looksRooted()) {
                if (warn.length() > 0) warn.append("\n");
                warn.append(T("ទូរស័ព្ទនេះអាចមាន Root — ទិន្នន័យគណនីអាចមិនមានសុវត្ថិភាព។"));
            }
        }
        // Security warnings once only; dismissal remembered.
        if (warn.length() > 0) {
            prefs().edit().putBoolean("sec_warn_shown", true)
                    .putBoolean("sec_cert_warn_shown", true).apply();
            new AlertDialog.Builder(this)
                    .setTitle(T("ការពារសុវត្ថិភាព"))
                    .setMessage(warn.toString())
                    .setPositiveButton(T("យល់ហើយ"),
                            new android.content.DialogInterface.OnClickListener() {
                        @Override public void onClick(
                                android.content.DialogInterface d, int w) {
                            prefs().edit()
                                    .putBoolean("sec_warn_shown", true)
                                    .putBoolean("sec_cert_warn_shown", true)
                                    .apply();
                        }
                    })
                    .show();
        }
    }

    private boolean isLoggedIn() {
        if (prefs().getBoolean("acct_logged_in", false)
                && prefs().getString("acct_email", "").length() > 0) {
            return true;
        }
        // Offline cached server login keeps the app usable.
        return prefs().getBoolean("server_logged_in", false)
                && prefs().getString("server_email", "").length() > 0;
    }

    /** Firebase caches the user on-device: adopt it at start
     *  so login survives offline and on a fresh install. */
    private void adoptCachedServerUser() {
        String em = ServerAuth.currentEmail();
        if (em.isEmpty()) return;
        SharedPreferences pf = prefs();
        SharedPreferences.Editor ed = pf.edit()
                .putString("server_email", em)
                .putString("server_linked", em)
                .putBoolean("server_logged_in", true);
        if (pf.getString("acct_email", "").isEmpty()) {
            ed.putString("acct_email", em)
                    .putBoolean("acct_logged_in", true);
            if (pf.getString("acct_name", "").isEmpty()) {
                ed.putString("acct_name",
                        em.contains("@")
                                ? em.substring(0, em.indexOf('@'))
                                : em);
            }
        }
        ed.apply();
        // Cache the verified state bound to this email too,
        // so a cached Server PRO grant still applies
        // offline (knownEmailVerified reads this cache when
        // no live Firebase user is present).
        cacheEmailVerified(ServerAuth.emailVerifiedState()
                == ProLogic.VERIFY_VERIFIED);
    }

    /**
     * v1.25 hardening migration: re-stamp a cached Server
     * PRO grant from the old shared pro_until HMAC domain
     * into the domain-separated server_pro_until tag, once,
     * only for the verified account email it is bound to.
     * After this, a Watch-Ads tag transplanted into the
     * server slot (or the reverse) never validates.
     */
    private void migrateServerProTag() {
        Map<String, ?> all = allPrefs();
        Object emObj = all.get("server_pro_email");
        Long untilObj = ProLogic.clockStoredMs(
                all.get("server_pro_until_ms"));
        Object tagObj = all.get("server_pro_hmac");
        if (!(emObj instanceof String) || untilObj == null
                || !(tagObj instanceof String)) {
            return;
        }
        String em = (String) emObj;
        long until = untilObj.longValue();
        String tagHex = (String) tagObj;
        long eff = effectiveNowMs();
        if (em.isEmpty() || eff < 0 || until <= eff
                || !em.equalsIgnoreCase(accountEmail())
                || !knownEmailVerified()
                || Security.serverProValidV2(until, em, tagHex)) {
            return;
        }
        if (Security.proValid(until, em, tagHex)
                || Security.serverProValid(until, em, tagHex)) {
            prefs().edit().putString("server_pro_hmac",
                    Security.serverProTagV2(until, em)).apply();
        }
    }

    /** After server register/login: mirror into the local
     *  record (PRO binding + offline local login), mark linked. */
    private void stampServerLocal(String name, String em, String pw) {
        SharedPreferences pf = prefs();
        boolean same = em.equalsIgnoreCase(
                pf.getString("acct_email", ""));
        String keepName = same
                && !pf.getString("acct_name", "").isEmpty()
                ? pf.getString("acct_name", "") : name;
        String salt = Account.newSalt();
        String hash = Account.hashPassword(pw, salt);
        String q = same ? pf.getString("acct_q", "") : "";
        String qSalt = same ? pf.getString("acct_q_salt", "") : "";
        String qHash = same ? pf.getString("acct_q_hash", "") : "";
        stampAccount(pf.edit()
                .putString("acct_name", keepName)
                .putString("acct_email", em)
                .putString("acct_salt", salt)
                .putString("acct_hash", hash)
                .putString("acct_q", q)
                .putString("acct_q_salt", qSalt)
                .putString("acct_q_hash", qHash)
                .putString("server_email", em)
                .putString("server_linked", em)
                .putBoolean("server_logged_in", true)
                .putBoolean("acct_logged_in", true),
                keepName, em, salt, hash, q, qSalt, qHash)
                .apply();
        loginSucceeded();
        cacheEmailVerified(ServerAuth.emailVerifiedState()
                == ProLogic.VERIFY_VERIFIED);
        serverProCheckedMs = 0;
        refreshServerPro();
    }

    private boolean serverLinked() {
        String em = accountEmail();
        return !em.isEmpty() && em.equalsIgnoreCase(
                prefs().getString("server_linked", ""));
    }

    /** Local account exists but no server account yet: offer
     *  migration once a day, never blocking the app. */
    private void maybePromptServerMigration() {
        // v1.27: never modal over home at launch / work.
        if (currentOp != null
                || System.currentTimeMillis() - launchMs < 6000) {
            adsStartHandler.postDelayed(new Runnable() {
                @Override public void run() {
                    if (!isFinishing() && !isDestroyed()
                            && currentOp == null) {
                        maybePromptServerMigration();
                    }
                }
            }, 6000);
            return;
        }
        if (!hasAccount() || serverLinked() || !hasInternet()
                || gateState() != Account.GATE_ENTER
                || isFinishing() || isDestroyed()) return;
        long last = prefs().getLong("server_prompt_ms", 0L);
        if (System.currentTimeMillis() - last < 24L * 3600 * 1000) {
            return;
        }
        prefs().edit().putLong("server_prompt_ms",
                System.currentTimeMillis()).apply();
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(10), dp(20), dp(6));
        box.addView(mutedLabel(T("គណនីចាស់របស់អ្នកនៅលើទូរស័ព្ទនេះ។ បង្កើតគណនី Server ដើម្បីចូលបានគ្រប់ទូរស័ព្ទ។")));
        final EditText pwField =
                passwordField(T("បញ្ចូលពាក្យសម្ងាត់"));
        box.addView(passwordRow(pwField));
        final String em = accountEmail();
        final String name = prefs().getString("acct_name", "");
        new AlertDialog.Builder(this)
                .setTitle(T("បង្កើតគណនី Server"))
                .setView(box)
                .setPositiveButton(T("បង្កើតគណនី Server"),
                        new android.content.DialogInterface
                                .OnClickListener() {
                    @Override public void onClick(
                            android.content.DialogInterface d, int w) {
                        final String pw =
                                pwField.getText().toString();
                        ServerAuth.register(em, pw,
                                new ServerAuth.Done() {
                            @Override public void run(
                                    boolean ok, String error) {
                                if (ok) {
                                    stampServerLocal(name, em, pw);
                                    boolean sent = error == null
                                            || error.isEmpty();
                                    if (sent) {
                                        prefs().edit().putLong(
                                                "verify_sent_ms",
                                                System.currentTimeMillis())
                                                .apply();
                                    }
                                    toast(sent
                                            ? T("បានផ្ញើអ៊ីមែលផ្ទៀងផ្ទាត់ហើយ សូមបើកអ៊ីមែល ហើយចុចតំណផ្ទៀងផ្ទាត់")
                                            : T("ផ្ញើអ៊ីមែលផ្ទៀងផ្ទាត់មិនបានទេ សាកម្តងទៀត"));
                                    promptEmailVerification(
                                            true, sent);
                                } else {
                                    // Maybe already registered:
                                    // try login with same password.
                                    ServerAuth.login(em, pw,
                                            new ServerAuth.Done() {
                                        @Override public void run(
                                                boolean ok2,
                                                String e2) {
                                            if (ok2) {
                                                stampServerLocal(
                                                        name, em, pw);
                                                toast(T("បានចូលគណនីហើយ"));
                                                promptEmailVerification(
                                                        true, false);
                                            } else {
                                                toast(T("គណនី Server មិនបានទេ សាកម្តងទៀត"));
                                            }
                                        }
                                    });
                                }
                            }
                        });
                    }
                })
                .setNegativeButton(T("ក្រោយ"), null)
                .show();
    }

    private boolean hasAccount() {
        return prefs().getString("acct_email", "").length() > 0
                && prefs().getString("acct_hash", "").length() > 0;
    }

    private int gateState() {
        return Account.gateState(hasAccount(), isLoggedIn());
    }

    private File outputsDir() {
        File base = getExternalFilesDir(null);
        if (base == null) base = getFilesDir();
        File d = new File(base, "outputs");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    // ------------------------------------------------------------------
    // Shell: header, subtitle, house-ad banner under the title,
    // content, bottom nav.
    // ------------------------------------------------------------------
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        launchMs = System.currentTimeMillis();
        migrateSecurity();
        migrateClockGuard();
        if (prefs().contains("app_language")) {
            Strings.lang = prefs().getInt("app_language", 0);
        } else {
            // First launch follows the device locale (Khmer fallback).
            Locale device = Locale.getDefault();
            Strings.lang = ProLogic.langForLocale(
                    device.getLanguage(), device.getCountry());
            prefs().edit().putInt("app_language", Strings.lang).apply();
        }
        if (Strings.lang < 0 || Strings.lang > 9) Strings.lang = 0;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(NAVY);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(16), dp(14), dp(16), dp(6));
        // Hamburger drawn as three bars (no glyph: menu/trigram
        // characters can render as tofu boxes on some phones).
        LinearLayout menuBtn = new LinearLayout(this);
        menuBtn.setOrientation(LinearLayout.VERTICAL);
        menuBtn.setGravity(Gravity.CENTER);
        menuBtn.setPadding(dp(4), dp(8), dp(16), dp(8));
        menuBtn.setMinimumWidth(dp(48));
        menuBtn.setMinimumHeight(dp(48));
        menuBtn.setContentDescription(T("ការកំណត់"));
        for (int i = 0; i < 3; i++) {
            View bar = new View(this);
            bar.setBackgroundColor(Color.WHITE);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(24), dp(3));
            blp.setMargins(0, dp(3), 0, dp(3));
            menuBtn.addView(bar, blp);
        }
        controlCount++;
        menuBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { busy(T("បើកផ្ទាំងការកំណត់")); showSettingsScreen(); }
        });
        header.addView(menuBtn);
        TextView title = new TextView(this);
        title.setText("Audio Editor");
        title.setTextColor(Color.WHITE);
        title.setTextSize(24);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        proBadge = new TextView(this);
        proBadge.setTextColor(0xFF3A2A00);
        proBadge.setTextSize(15);
        proBadge.setTypeface(Typeface.DEFAULT_BOLD);
        proBadge.setGravity(Gravity.CENTER);
        proBadge.setPadding(dp(14), dp(6), dp(14), dp(6));
        proBadge.setMinimumHeight(dp(48));
        proBadge.setContentDescription("PRO");
        GradientDrawable gold = new GradientDrawable();
        gold.setColor(GOLD);
        gold.setCornerRadius(dp(10));
        proBadge.setBackground(gold);
        controlCount++;
        proBadge.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { busy(T("បើក PRO")); showProScreen(); }
        });
        TextView langBtn = new TextView(this);
        langBtn.setText(Strings.CODES[Strings.lang].toUpperCase(Locale.US));
        langBtn.setTextColor(Color.WHITE);
        langBtn.setTextSize(14);
        langBtn.setTypeface(Typeface.DEFAULT_BOLD);
        langBtn.setGravity(Gravity.CENTER);
        langBtn.setPadding(dp(10), dp(6), dp(10), dp(6));
        langBtn.setMinimumWidth(dp(48));
        langBtn.setMinimumHeight(dp(48));
        langBtn.setContentDescription(T("ភាសា"));
        GradientDrawable langBg = new GradientDrawable();
        langBg.setColor(PANEL2);
        langBg.setCornerRadius(dp(10));
        langBg.setStroke(dp(1), CYAN);
        langBtn.setBackground(langBg);
        controlCount++;
        langBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { busy(T("បើកផ្ទាំងភាសា")); showLanguageScreen(); }
        });
        header.addView(langBtn);
        header.addView(proBadge);
        headerView = header;
        root.addView(header);

        TextView subtitle = new TextView(this);
        subtitle.setText(T("កម្មវិធីកែសម្លេង របស់ Lyly") + "  v1.29");
        subtitle.setTextColor(MUTED);
        subtitle.setTextSize(13);
        subtitle.setPadding(dp(16), 0, dp(16), dp(8));
        subtitleView = subtitle;
        // Tap version line: short ads diagnostics (banner
        // state + last error), UI stays clean otherwise.
        subtitle.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                toast("v1.29 tiles=" + homeTileCount() + " internet=" + hasInternet()
                        + " pro=" + isPro() + " "
                        + (ads == null ? "ads=none"
                                : ads.diagnostics()));
            }
        });
        root.addView(subtitle);

        bannerView = makeAdBanner();
        root.addView(bannerView);

        content = new FrameLayout(this);
        createView = buildCreateView();
        outputsView = buildOutputsView();
        FrameLayout.LayoutParams full = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT);
        content.addView(createView, full);
        content.addView(outputsView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        outputsView.setVisibility(View.GONE);
        root.addView(content, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        bottom.setBackgroundColor(PANEL);
        bottom.setPadding(dp(8), dp(6), dp(8), dp(10));
        navCreate = navButton(Strings.isEnglish()
                ? "Create" : T(" Create\nបង្កើត"));
        navOutputs = navButton(Strings.isEnglish()
                ? "Outputs" : T(" Outputs\nឯកសារ"));
        navCreate.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { busy(T("បើក Create បង្កើត")); goHome(); }
        });
        navOutputs.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { busy(T("បើក Outputs ឯកសារ")); showOutputs(); }
        });
        bottom.addView(navCreate, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        bottom.addView(navOutputs, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        bottomView = bottom;
        root.addView(bottom);

        // Edge-to-edge (Android 15): pad for system bars and
        // the keyboard so nothing hides under them.
        root.setOnApplyWindowInsetsListener(
                new View.OnApplyWindowInsetsListener() {
            @Override public WindowInsets onApplyWindowInsets(
                    View v, WindowInsets insets) {
                int l, t, r, b;
                if (Build.VERSION.SDK_INT >= 30) {
                    android.graphics.Insets bars = insets.getInsets(
                            WindowInsets.Type.systemBars());
                    android.graphics.Insets ime = insets.getInsets(
                            WindowInsets.Type.ime());
                    l = bars.left; t = bars.top; r = bars.right;
                    b = Math.max(bars.bottom, ime.bottom);
                } else {
                    l = insets.getSystemWindowInsetLeft();
                    t = insets.getSystemWindowInsetTop();
                    r = insets.getSystemWindowInsetRight();
                    b = insets.getSystemWindowInsetBottom();
                }
                // Large screens: keep a readable column width.
                int widthDp = (int) (getResources()
                        .getDisplayMetrics().widthPixels
                        / getResources().getDisplayMetrics().density);
                int side = widthDp > 700 ? dp((widthDp - 700) / 2) : 0;
                v.setPadding(l + side, t, r + side, b);
                return insets;
            }
        });
        try {
            getWindow().setStatusBarColor(NAVY);
            getWindow().setNavigationBarColor(NAVY);
        } catch (Exception ignored) { }
        setContentView(root);
        // v1.26 clean startup order: UI + home tiles FIRST.
        // Server/ads/billing/security init runs after the
        // first frame in the background and can never block
        // or blank the home screen (v1.25 empty-home report).
        try { ServerAuth.init(this); } catch (Throwable ignored) { }
        try { adoptCachedServerUser(); } catch (Throwable ignored) { }
        try { migrateServerProTag(); } catch (Throwable ignored) { }
        registerNoisyReceiver();
        registerPredictiveBack();
        restoreState(savedInstanceState);
        // Language change: return to the screen the user was on
        // (watch-ads progress / settings / tool preserved), and
        // toast in the NEW language.
        String langReturn = prefs().getString("lang_return_op", null);
        if (langReturn != null) {
            prefs().edit().remove("lang_return_op").apply();
            langReturnOp = langReturn;
            currentOp = langReturn.isEmpty() ? null : langReturn;
            toast(T("បានប្តូរភាសាហើយ"));
        }
        // Migration (v1.5/v1.6 account): stamp member-since if missing.
        if (hasAccount() && prefs().getLong("acct_created_ms", 0L) == 0L) {
            prefs().edit().putLong("acct_created_ms", System.currentTimeMillis()).apply();
        }
        if (gateState() != Account.GATE_ENTER) {
            // Must create an account (or log in) before entering the app.
            if ("language".equals(currentOp) && langFromAuth) {
                showLanguageScreen();
            } else {
                showAuthScreen(gateState() == Account.GATE_LOGIN);
            }
        } else if ("language".equals(currentOp)) {
            showLanguageScreen();
        } else if ("watchads".equals(currentOp)) {
            showWatchAdsScreen(true); // progress preserved
        } else if ("settings".equals(currentOp)) {
            showSettingsScreen();
        } else if (currentOp != null) {
            openTool(currentOp, true);
        } else {
            goHome();
            maybePromptServerMigration();
        }
        // v1.28: first frame + first tap own the main
        // thread. Only the cheap badge/home guard runs at
        // 400ms; server/security/cleanup/ads/billing are
        // deferred (scheduleBackgroundInit /
        // scheduleAdsAndBilling) until the user is working
        // or idle, so a tile tap before the banner pops
        // can never be swallowed by a background burst.
        root.postDelayed(new Runnable() {
            @Override public void run() {
                if (isFinishing() || isDestroyed()) return;
                try { updateProBadge(); } catch (Throwable ignored) { }
                ensureHomeTilesVisible();
            }
        }, 400);
        scheduleBackgroundInit();
        scheduleAdsAndBilling();
    }

    /** Count home feature tiles currently in the view tree. */
    private int homeTileCount() {
        return premiumTiles.size();
    }

    /**
     * v1.26 empty-home guard: if we should be on home but the
     * tile list is not visible (covered, scrolled away, alpha
     * dimmed, or detached), restore it. Home always shows tiles.
     */
    private void ensureHomeTilesVisible() {
        try {
            if (gateState() != Account.GATE_ENTER) return;
            if (currentOp != null) return;
            // v1.27: Outputs tab also has currentOp == null;
            // never bounce the user off it back home.
            if (outputsView != null
                    && outputsView.getVisibility()
                            == View.VISIBLE) return;
            if (createView == null || createView.getParent() == null
                    || premiumTiles.isEmpty()) {
                // Rebuild home from scratch as last resort.
                if (createView != null && createView.getParent() != null) {
                    content.removeView(createView);
                }
                premiumTiles.clear();
                createView = buildCreateView();
                content.addView(createView, 0,
                        new FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT));
            }
            if (toolView != null) {
                content.removeView(toolView);
                toolView = null;
            }
            outputsView.setVisibility(View.GONE);
            createView.setVisibility(View.VISIBLE);
            createView.setAlpha(1f);
            createView.bringToFront();
            refreshPremiumTiles();
        } catch (Throwable t) {
            Log.d("AudioEditorAds", "ensureHome failed: " + t);
        }
    }

    private Button navButton(String text) {
        controlCount++;
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(14);
        b.setMinimumHeight(dp(48));
        b.setBackgroundColor(Color.TRANSPARENT);
        return b;
    }

    private void setShellVisible(boolean visible) {
        shellVisible = visible;
        int vis = visible ? View.VISIBLE : View.GONE;
        if (headerView != null) headerView.setVisibility(vis);
        if (subtitleView != null) subtitleView.setVisibility(vis);
        if (bottomView != null) bottomView.setVisibility(vis);
        updateBannerVisibility();
    }

    /** Banner only in-app for Free users: never over auth. */
    private void updateBannerVisibility() {
        if (bannerView == null) return;
        boolean show = shellVisible && hasInternet()
                && gateState() == Account.GATE_ENTER && !isPro();
        // Banner waits for internet in background: slot stays
        // collapsed until an ad actually loads (AdsManager
        // makes it visible onAdLoaded). Never blocks app.
        if (!show) {
            bannerView.setVisibility(View.GONE);
            if (ads != null) ads.detachBanner();
        } else if (ads != null && bannerContainer != null) {
            ads.attachBanner(bannerContainer);
            ads.reloadBanner();
        }
    }

    /** Refresh PRO badge/banner when rewarded 24h expires. */
    private void scheduleProRefresh() {
        proHandler.removeCallbacks(proRefresh);
        long until = validProUntil();
        long eff = effectiveNowMs();
        long delay = 60L * 1000;
        if (eff >= 0 && until > eff) {
            delay = Math.min(delay, until - eff + 1000);
        }
        proHandler.postDelayed(proRefresh, Math.max(delay, 1000));
    }

    private void showLanguageScreen() {
        if (blockIfSaving()) return;
        // Remember where to return after a language change so
        // watch-ads progress / settings / tool state survive.
        if (!"language".equals(currentOp)) {
            langReturnOp = currentOp;
        }
        // While gated (no account / logged out) keep shell hidden so
        // header buttons cannot bypass the account gate.
        setShellVisible(gateState() == Account.GATE_ENTER);
        leaveMicTools("language");
        captureToolState();
        pausePlayer();
        if (toolView != null) { content.removeView(toolView); }
        currentOp = "language";
        createView.setVisibility(View.GONE);
        outputsView.setVisibility(View.GONE);
        ScrollView sv = new ScrollView(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(16), dp(8), dp(16), dp(16));
        sv.addView(col);
        TextView h = new TextView(this);
        h.setText(T("ជ្រើសភាសា"));
        h.setTextColor(Color.WHITE);
        h.setTextSize(22);
        h.setTypeface(Typeface.DEFAULT_BOLD);
        col.addView(h);
        TextView cur = new TextView(this);
        cur.setText(T("ភាសាបច្ចុប្បន្ន៖ ") + Strings.NATIVE[Strings.lang]
                + " (" + Strings.ENGLISH[Strings.lang] + ")");
        cur.setTextColor(MUTED);
        cur.setTextSize(13);
        cur.setPadding(0, dp(4), 0, dp(12));
        col.addView(cur);
        for (int i = 0; i < 10; i++) {
            final int idx = i;
            controlCount++;
            Button b = new Button(this);
            b.setText((idx == Strings.lang ? "> " : "") + Strings.NATIVE[idx]
                    + "  \u00B7  " + Strings.ENGLISH[idx]);
            b.setTextSize(17);
            b.setTextColor(idx == Strings.lang ? 0xFF06222E : Color.WHITE);
            b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(idx == Strings.lang ? CYAN : PANEL2);
            bg.setCornerRadius(dp(14));
            bg.setStroke(dp(1), CYAN);
            b.setBackground(bg);
            b.setPadding(dp(16), dp(14), dp(16), dp(14));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, dp(4), 0, dp(4));
            b.setLayoutParams(lp);
            b.setMinimumHeight(dp(48));
            b.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Strings.lang = idx;
                    // Persist return screen + watch-ads progress;
                    // onCreate routes back and toasts in the
                    // new language.
                    prefs().edit().putInt("app_language", idx)
                            .putString("lang_return_op",
                                    langReturnOp == null ? "" : langReturnOp)
                            .putInt("watch_progress_tmp", watchAdsWatched)
                            .apply();
                    recreate();
                }
            });
            col.addView(b);
        }
        toolView = sv;
        content.addView(toolView);
    }

    private void goHome() {
        if (blockIfSaving()) return;
        if (firstHomeMs == 0) {
            firstHomeMs = System.currentTimeMillis();
        }
        toolBuildGen++; // cancel a not-yet-built tool body
        leaveMicTools(null);
        cancelPendingInterstitial();
        setShellVisible(true);
        scheduleAdsAndBilling();
        scheduleBackgroundInit();
        langFromAuth = false;
        captureToolState();
        pausePlayer();
        busyViews.clear();
        currentOp = null;
        if (toolView != null) { content.removeView(toolView); toolView = null; }
        outputsView.setVisibility(View.GONE);
        createView.setVisibility(View.VISIBLE);
        createView.setAlpha(1f);
        createView.bringToFront();
        createView.scrollTo(0, 0);
        refreshPremiumTiles();
        ensureHomeTilesVisible();
        navCreate.setTextColor(CYAN);
        navOutputs.setTextColor(0xFF8A93B8);
    }

    private void showOutputs() {
        if (blockIfSaving()) return;
        leaveMicTools(null);
        cancelPendingInterstitial();
        setShellVisible(true);
        captureToolState();
        pausePlayer();
        busyViews.clear();
        if (toolView != null) { content.removeView(toolView); toolView = null; }
        currentOp = null;
        createView.setVisibility(View.GONE);
        outputsView.setVisibility(View.VISIBLE);
        navCreate.setTextColor(0xFF8A93B8);
        navOutputs.setTextColor(CYAN);
        refreshOutputs();
    }

    @Override
    public void onBackPressed() { handleBack(); }

    private void handleBack() {
        // Saving not finished: stay until it is done (v1.22).
        if (blockIfSaving()) return;
        if ("auth_create".equals(currentOp) || "auth_login".equals(currentOp)) {
            super.onBackPressed(); // cannot enter app without account
        } else if ("language".equals(currentOp) && langFromAuth
                && gateState() != Account.GATE_ENTER) {
            busy(T("ត្រឡប់ទៅទំព័រដើម"));
            showAuthScreen(gateState() == Account.GATE_LOGIN);
        } else if ("language".equals(currentOp)) {
            // Back returns to the screen language was opened from.
            String back = langReturnOp;
            if ("settings".equals(back)) showSettingsScreen();
            else if ("watchads".equals(back)) showWatchAdsScreen(true);
            else if (back != null && isToolOp(back)) openTool(back, true);
            else goHome();
        } else if ("watchads".equals(currentOp)) {
            busy(T("ត្រឡប់ទៅការកំណត់"));
            if (watchAdsWatched > 0
                    && watchAdsWatched < WatchAds.REQUIRED) {
                toast(String.format(Locale.US,
                        T("មើលបាន %d/5 Ads — មិនទាន់បាន PRO ទេ ត្រូវមើលឱ្យចប់ ៥ ដង"),
                        watchAdsWatched));
            }
            watchAdsWatched = 0;
            prefs().edit().remove("watch_progress_tmp").apply();
            showSettingsScreen();
        } else if (currentOp != null) {
            busy(T("ត្រឡប់ទៅទំព័រដើម"));
            goHome();
        } else if (outputsView.getVisibility() == View.VISIBLE) {
            goHome();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        persistClockGuard();
        if (interstitialShowing) pausedWhileInterstitial = true;
        if (ads != null) ads.bannerPause();
        // Picker / ad / home: pause only. Position and settings
        // are kept; the user taps Play to continue.
        captureToolState();
        pausePlayer();
        // Mic never keeps running in the background: finalize a
        // recording cleanly and cancel speech recognition.
        if (recording) finalizeRecording(true, false);
        stopRecognition();
        // TTS preview stops, but an in-progress save synthesis
        // is never orphaned: it finishes and reports saved.
        if (tts != null && !ttsSaving) {
            try { tts.stop(); } catch (Exception ignored) { }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Empty-home watchdog: returning to the app on the
        // home tab must always show the feature tiles.
        if (content != null) {
            content.postDelayed(new Runnable() {
                @Override public void run() {
                    ensureHomeTilesVisible();
                }
            }, 300);
        }
        // Resumed while a save ad was pending => no fullscreen
        // ad covers us any more. Give the dismiss callback a
        // short grace, then run the pending save anyway so a
        // lost callback cannot latch saving.
        if (interstitialShown && ProLogic.resumeRecoveryDue(
                interstitialShowing, pausedWhileInterstitial)) {
            final int gen = interstitialGen;
            interstitialHandler.postDelayed(new Runnable() {
                @Override public void run() {
                    if (gen == interstitialGen
                            && interstitialShowing
                            && !isFinishing() && !isDestroyed()) {
                        Log.d("AudioEditorAds",
                                "resume recovery: ad done, count it");
                        saveAdClosed(gen);
                    }
                }
            }, 600);
        }
        pausedWhileInterstitial = false;
        refreshPremiumTiles();
        if (ads != null) ads.bannerResume();
        if (live != null) startLivePolling();
        updateProBadge();
        scheduleProRefresh();
        // v1.28: resume must not burst server/ads work onto
        // the main thread either; everything rechecks in
        // the deferred background steps (throttled inside).
        if (gateState() == Account.GATE_ENTER) {
            scheduleAdsAndBilling();
            scheduleBackgroundInit();
            if (billing != null) billing.refreshOwnership();
        }
    }

    @Override
    protected void onDestroy() {
        proHandler.removeCallbacks(proRefresh);
        adsStartHandler.removeCallbacksAndMessages(null);
        deferredAdsStart = null;
        deferredBackgroundInit = null;
        deferredBillingStart = null;
        toolBuildGen++;
        if (noisyReceiver != null) {
            try { unregisterReceiver(noisyReceiver); }
            catch (Exception ignored) { }
            noisyReceiver = null;
        }
        if (ads != null) ads.bannerDestroy();
        if (billing != null) billing.end();
        // Rotation / finish: finalize a recording (stop, rename
        // from .part, copy queued) instead of corrupting it.
        if (recording) finalizeRecording(false);
        stopRecognition();
        stopPlayer();
        heavy.shutdownNow();
        io.shutdown(); // queued MediaStore copies still finish
        if (tts != null) { try { tts.shutdown(); } catch (Exception ignored) { } tts = null; }
        if (recognizer != null) { try { recognizer.destroy(); } catch (Exception ignored) { } recognizer = null; }
        recHandler.removeCallbacksAndMessages(null);
        if (recorder != null) {
            try { recorder.release(); } catch (Exception ignored) { }
            recorder = null;
        }
        super.onDestroy();
    }

    /** Headphone unplug: pause instead of blasting the speaker. */
    private void registerNoisyReceiver() {
        noisyReceiver = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                pausePlayer();
                if (tts != null && !ttsSaving) {
                    try { tts.stop(); } catch (Exception ignored) { }
                }
            }
        };
        try {
            registerReceiver(noisyReceiver, new android.content
                    .IntentFilter(AudioManager
                            .ACTION_AUDIO_BECOMING_NOISY));
        } catch (Exception ignored) { noisyReceiver = null; }
    }

    /** Predictive back (Android 13+): same handling as the
     *  classic back button, registered with the dispatcher. */
    private void registerPredictiveBack() {
        if (Build.VERSION.SDK_INT < 33) return;
        try {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher
                            .PRIORITY_DEFAULT,
                    new android.window.OnBackInvokedCallback() {
                @Override public void onBackInvoked() { handleBack(); }
            });
        } catch (Exception ignored) { }
    }

    /**
     * Leaving Recorder / Speech-to-Text (or the app) stops the
     * mic cleanly: a recording is finalized and saved, speech
     * recognition is cancelled. Never background mic.
     */
    private void leaveMicTools(String nextOp) {
        if (!OP_REC.equals(nextOp) && recording) {
            finalizeRecording(true, false);
        }
        if (!OP_STT.equals(nextOp) && sttListening) {
            stopRecognition();
        }
        if (!OP_TTS.equals(nextOp) && tts != null && !ttsSaving) {
            try { tts.stop(); } catch (Exception ignored) { }
        }
    }

    private void stopRecognition() {
        if (sttListening) abandonAudioFocus();
        sttListening = false;
        if (recognizer != null) {
            try { recognizer.cancel(); } catch (Exception ignored) { }
            try { recognizer.destroy(); } catch (Exception ignored) { }
            recognizer = null;
        }
    }

    /**
     * Startup cleanup: temp/partial files from a killed process
     * (job temps, TTS temps, interrupted .part recordings) are
     * removed off the UI thread, never listed as results.
     */
    private void cleanupTempFilesAsync() {
        safeIo(new Runnable() {
            @Override public void run() {
                boolean interruptedRec = false;
                try {
                    File[] all = outputsDir().listFiles();
                    if (all != null) {
                        for (File f : all) {
                            if (f.isFile() && FileLogic
                                    .isTempFile(f.getName())) {
                                if (f.getName().startsWith("rec-")) {
                                    interruptedRec = true;
                                }
                                f.delete();
                            }
                        }
                    }
                } catch (Exception ignored) { }
                if (interruptedRec) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (!isFinishing() && !isDestroyed()) {
                                toast(T("ការថតមុនត្រូវបានកាត់ផ្តាច់ មិនបានរក្សាទុកទេ"));
                            }
                        }
                    });
                }
            }
        });
    }

    /** Runtime mic permission with Khmer explanation; runs action when granted. */
    private void ensureMicPermission(Runnable action) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED) {
            action.run();
            return;
        }
        pendingMicAction = action;
        // Permanently denied: the system dialog will not show
        // again, so offer a direct Open Settings button.
        if (prefs().getBoolean("mic_asked", false)
                && !shouldShowRequestPermissionRationale(
                        Manifest.permission.RECORD_AUDIO)) {
            new AlertDialog.Builder(this)
                    .setTitle(T("ត្រូវការអនុញ្ញាតប្រើមីក្រូហ្វូន"))
                    .setMessage(T("មីក្រូហ្វូនត្រូវបានបិទ។ បើកក្នុង Settings។"))
                    .setPositiveButton(T("បើក Settings"),
                            new android.content.DialogInterface
                                    .OnClickListener() {
                        @Override public void onClick(
                                android.content.DialogInterface d, int w) {
                            try {
                                Intent i = new Intent(Settings
                                        .ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.parse("package:"
                                                + getPackageName()));
                                startActivity(i);
                            } catch (Exception ignored) { }
                        }
                    })
                    .setNegativeButton(T("បោះបង់"), null)
                    .show();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(T("ត្រូវការអនុញ្ញាតប្រើមីក្រូហ្វូន"))
                .setMessage(T("មុខងារនេះត្រូវថតសម្លេងពីមីក្រូហ្វូន។ សូមចុចអនុញ្ញាត (Allow) ")
                        + T("នៅផ្ទាំងបន្ទាប់។ សម្លេងនៅលើទូរស័ព្ទរបស់ Lyly ប៉ុណ្ណោះ។"))
                .setPositiveButton(T("យល់ហើយ"), new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        prefs().edit().putBoolean("mic_asked", true).apply();
                        requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
                    }
                })
                .setNegativeButton(T("បោះបង់"), null)
                .show();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_MIC) return;
        if (grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            toast(T("អនុញ្ញាតមីក្រូហ្វូនហើយ"));
            Runnable a = pendingMicAction;
            pendingMicAction = null;
            if (a != null) a.run();
        } else {
            pendingMicAction = null;
            toast(T("មិនបានអនុញ្ញាតមីក្រូហ្វូនទេ — មុខងារថតប្រើមិនបាន។ អាចបើកក្នុង Settings > Apps > Audio Editor > Permissions។"));
        }
    }

    private void updateProBadge() {
        // v1.28: badge only, cheap, safe on any path. It
        // used to attach/reload the banner too, and it is
        // called at launch/resume/PRO changes - exactly
        // when a tile tap must never wait. Banner show/hide
        // lives in scheduleAdsAndBilling/updateBanner-
        // Visibility; only hiding for a fresh PRO grant
        // (cheap detach) happens here.
        if (proBadge != null) {
            proBadge.setText(isPro() ? "PRO ON" : "PRO");
        }
        refreshPremiumTiles();
        if (isPro() && bannerView != null) {
            bannerView.setVisibility(View.GONE);
            if (ads != null) ads.detachBanner();
        }
    }

    /** Earliest moment background bursts may start: 3s
     *  after the first work screen opened (user already
     *  working, his rule), else 8s after launch idle. */
    private long backgroundEarliestMs() {
        long idle = Math.max(launchMs, firstHomeMs) + 8000;
        if (firstWorkOpenedMs > 0) {
            return Math.min(idle, firstWorkOpenedMs + 3000);
        }
        return idle;
    }

    /** Server PRO recheck, security checks, temp cleanup,
     *  verify recheck: deferred + coalesced, never on the
     *  launch/resume/tile-tap path. */
    private void scheduleBackgroundInit() {
        if (deferredBackgroundInit != null
                && firstWorkOpenedMs == 0) return;
        if (deferredBackgroundInit != null) {
            // Work opened: move the step earlier (3s after
            // entry), still never on the tap itself.
            adsStartHandler.removeCallbacks(
                    deferredBackgroundInit);
            deferredBackgroundInit = null;
        }
        long delay = Math.max(0,
                backgroundEarliestMs()
                        - System.currentTimeMillis());
        deferredBackgroundInit = new Runnable() {
            @Override public void run() {
                deferredBackgroundInit = null;
                if (isFinishing() || isDestroyed()) return;
                if (gateState() != Account.GATE_ENTER) return;
                boolean first = !backgroundInitDone;
                backgroundInitDone = true;
                try { refreshServerPro(); }
                catch (Throwable ignored) { }
                if (first) {
                    try { cleanupTempFilesAsync(); }
                    catch (Throwable ignored) { }
                    try { runSecurityChecks(); }
                    catch (Throwable ignored) { }
                }
                // Back from the mail app after tapping the
                // verify link: recheck silently (throttled).
                long nowMs = System.currentTimeMillis();
                if (!knownEmailVerified()
                        && !ServerAuth.currentEmail().isEmpty()
                        && nowMs - verifyResumeCheckedMs
                                > 30000L) {
                    verifyResumeCheckedMs = nowMs;
                    checkVerificationAgain(false);
                }
            }
        };
        adsStartHandler.postDelayed(deferredBackgroundInit,
                delay);
    }

    /**
     * UMP consent + AdMob init + Billing connect (in-app only).
     * Consent refusal is retryable; billing ownership is
     * re-queried so cancel/refund ends subscription PRO.
     */
    /** Background ads/billing start, delayed off the launch
     *  path and coalesced: home tiles and work screens open
     *  immediately, ads prepare behind them. If ads already
     *  initialised, only the cheap banner reload runs now. */
    private void scheduleAdsAndBilling() {
        if (ads != null && ads.isInitialized()) {
            try {
                if (bannerContainer != null && !isPro()) {
                    ads.attachBanner(bannerContainer);
                }
                ads.reloadBanner();
            } catch (Throwable ignored) { }
            return;
        }
        if (deferredAdsStart != null
                && firstWorkOpenedMs == 0) return;
        if (deferredAdsStart != null) {
            adsStartHandler.removeCallbacks(deferredAdsStart);
            deferredAdsStart = null;
        }
        // v1.28: first start waits for backgroundEarliestMs
        // (working or idle), retries keep 10s spacing.
        long delay = adsStartRetries == 0
                ? Math.max(0, backgroundEarliestMs()
                        - System.currentTimeMillis())
                : 10000;
        deferredAdsStart = new Runnable() {
            @Override public void run() {
                deferredAdsStart = null;
                if (isFinishing() || isDestroyed()) return;
                ensureAdsAndBilling();
                // Offline at launch (or consent still pending):
                // keep retrying quietly in the background so
                // the banner/ads arrive when internet does,
                // without ever blocking the work screens.
                if ((ads == null || !ads.isInitialized())
                        && gateState() == Account.GATE_ENTER
                        && adsStartRetries < 18) {
                    adsStartRetries++;
                    scheduleAdsAndBilling();
                }
            }
        };
        adsStartHandler.postDelayed(deferredAdsStart, delay);
    }

    private void ensureAdsAndBilling() {
        ensureAdsAndBilling(false);
    }

    /** userDemand=true only when the user tapped Save /
     *  Watch Ads: only then may a consent form appear. */
    private void ensureAdsAndBilling(boolean userDemand) {
        try {
            ensureAdsAndBillingInner(userDemand);
        } catch (Throwable t) {
            // Ads/billing trouble must never block the app.
            Log.d("AudioEditorAds", "ads/billing init failed: " + t);
        }
    }

    private void ensureAdsAndBillingInner(boolean userDemand) {
        if (gateState() != Account.GATE_ENTER) return;
        if (!hasInternet()) return; // retry when online
        if (ads == null) ads = new AdsManager(this);
        if (bannerContainer != null && !isPro()) {
            ads.attachBanner(bannerContainer);
        }
        // v1.22: do NOT latch "started" before consent/init
        // succeeds — one consent failure used to mean ads
        // (and the banner) never retried all session.
        // AdsManager throttles consent retries itself.
        if (!ads.isInitialized()) {
            ads.init(userDemand, new AdsManager.Ready() {
                @Override public void run(boolean adsAllowed) {
                    updateProBadge();
                    if (ads != null) ads.reloadBanner();
                }
            });
        } else {
            ads.reloadBanner();
        }
        if (adsBillingStarted) return; // billing starts once
        // v1.28: Billing connects in its own later step,
        // never in the same main-thread burst as ads init
        // (that burst ate tile taps on the Vivo). Explicit
        // demand (PRO screen / Save) starts it at once via
        // startBillingNow().
        if (!userDemand) {
            if (deferredBillingStart == null) {
                deferredBillingStart = new Runnable() {
                    @Override public void run() {
                        deferredBillingStart = null;
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        startBillingNow();
                    }
                };
                adsStartHandler.postDelayed(
                        deferredBillingStart, 6000);
            }
            return;
        }
        startBillingNow();
    }

    private void startBillingNow() {
        if (adsBillingStarted) return;
        adsBillingStarted = true;
        if (billing == null) {
            billing = new BillingManager(this, new BillingManager.Listener() {
                @Override public void onOwnership(boolean owned,
                        boolean pending, boolean userAction) {
                    int action = ProLogic.ownershipAction(owned, pending);
                    boolean was = isPro();
                    if (action == ProLogic.OWN_GRANT) {
                        grantProSubscription();
                        if (userAction) {
                            toast(T(was ? "បានស្តារ PRO ហើយ"
                                    : "អរគុណ! PRO ជាវប្រចាំខែបើកហើយ"));
                        }
                    } else if (action == ProLogic.OWN_CLEAR) {
                        // Cancel/refund: subscription PRO ends.
                        // A valid rewarded 24h is kept.
                        clearProSubscription();
                        if (userAction) {
                            toast(T("រកមិនឃើញ PRO ដែលបានទិញទេ"));
                        }
                    } else if (userAction && pending) {
                        toast(T("Google Play មិនទាន់រួចទេ សូមសាកម្តងទៀត"));
                    }
                }
                @Override public void onPrice(String price) {
                    proPrice = price;
                    if (proPriceView != null) {
                        proPriceView.setText("\n" + String.format(
                                Locale.US, T("តម្លៃ PRO៖ %s / ខែ"), price));
                    }
                }
                @Override public void onError(boolean userAction) {
                    // Query errors never clear PRO (offline-safe).
                    if (userAction) {
                        toast(T("ទិញមិនបានទេ — សូមសាកម្តងទៀត"));
                    }
                }
                @Override public void onCancelled() {
                    // User cancelled the sheet: nothing changes.
                }
            });
        }
        billing.start();
    }

    /** PRO subscription owned: store HMAC-locked, hide ads. */
    private void grantProSubscription() {
        prefs().edit().putString("pro_sub_tag",
                Security.proSubTag(accountEmail())).apply();
        updateProBadge();
    }

    /** Subscription ended: clear tag, keep rewarded 24h. */
    private void clearProSubscription() {
        if (hasSubTag()) {
            prefs().edit().remove("pro_sub_tag").apply();
        }
        updateProBadge();
        scheduleProRefresh();
        scheduleAdsAndBilling(); // banner returns
    }

    /** Watch Ads reward: PRO (no ads) 24h, HMAC-locked,
     *  stacked from effective (guarded) time so a clock
     *  set back cannot stretch it. Tampered guard: no
     *  stacking, guard re-seeded at the re-earn moment
     *  and the cached Server grant cleared for re-verify;
     *  the reward is then exactly 24h of real elapsed
     *  time. */
    private void grantPro24h() {
        long eff = effectiveNowMs();
        int state = eff >= 0 ? ProLogic.CLOCK_GUARD_OK
                : ProLogic.CLOCK_GUARD_TAMPERED;
        long base = ProLogic.watchGrantBaseMs(eff,
                eff >= 0 ? validProUntil() : 0L,
                System.currentTimeMillis(), state);
        long until = base + 24L * 60 * 60 * 1000;
        SharedPreferences.Editor ed = prefs().edit();
        writeClockGuard(ed, eff >= 0 ? eff : base, eff < 0);
        if (eff < 0) {
            ed.remove("server_pro_email")
                    .remove("server_pro_until_ms")
                    .remove("server_pro_hmac");
        }
        ed.putLong("pro_until_ms", until)
                .putString("pro_hmac",
                        Security.proTagV2(until, accountEmail()))
                .apply();
        updateProBadge();
        scheduleProRefresh();
    }

    /**
     * Privacy-options entry (Settings / PRO / Watch Ads):
     * shows the UMP form when required; otherwise retries
     * consent and reports the current ads state.
     */
    private void openPrivacyOptions() {
        ensureAdsAndBilling();
        if (ads == null) return;
        if (ads.privacyOptionsRequired()) {
            ads.showPrivacyOptions(new AdsManager.Ready() {
                @Override public void run(boolean adsAllowed) {
                    updateProBadge();
                    if (!adsAllowed) {
                        toast(T("Ads មិនទាន់អនុញ្ញាតទេ។ បើកជម្រើសឯកជនភាព Ads ដើម្បីអនុញ្ញាត។"));
                    }
                }
            });
        } else {
            ads.init(true, new AdsManager.Ready() {
                @Override public void run(boolean adsAllowed) {
                    updateProBadge();
                    toast(adsAllowed ? adsNoteText()
                            : T("Ads មិនទាន់អនុញ្ញាតទេ។ បើកជម្រើសឯកជនភាព Ads ដើម្បីអនុញ្ញាត។"));
                }
            });
        }
    }

    /** Short honest ads note: test build vs real ads. */
    private String adsNoteText() {
        return AdsConfig.usingTestIds()
                ? T("Ads សាកល្បងក្នុងជំនាន់នេះ — គ្មានចំណូលទេ")
                : T("Ads ពិតពី Google AdMob — PRO គ្មាន Ads ទេ។");
    }

    /**
     * AdMob adaptive banner at the top (Free only; hidden for
     * PRO and on auth). Attached once, not reloaded per visit.
     */
    private View makeAdBanner() {
        // Lyly: banner was blocking the app. Fixed-height
        // slot in the layout column (never an overlay),
        // clipped, never clickable: touches outside the
        // 50dp strip always reach the tiles below.
        bannerContainer = new FrameLayout(this);
        bannerContainer.setClickable(false);
        bannerContainer.setFocusable(false);
        bannerContainer.setClipChildren(true);
        bannerContainer.setClipToPadding(true);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(50));
        blp.setMargins(0, dp(2), 0, dp(6));
        bannerContainer.setLayoutParams(blp);
        bannerContainer.setVisibility(View.GONE); // collapsed until loaded; app never waits for banner
        return bannerContainer;
    }

    // ------------------------------------------------------------------
    // Home (Create tab)
    // ------------------------------------------------------------------
    private ScrollView buildCreateView() {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setBackgroundColor(NAVY);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(16), dp(4), dp(16), dp(16));
        sv.addView(col, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        col.addView(sectionTitle(T("Audio Editing  •  កែសម្លេង")));
        col.addView(tileRow(new View[]{
                tile("TR", "Trim", T("កាត់ខ្លី"), 0xFF0E5E8A, 0xFF123A7A, OP_TRIM, false),
                tile("MT", "Multi-track Edit", T("ច្រើនបទ"), 0xFF6B3A2A, 0xFF4A2A3A, OP_MULTI, true),
        }));
        col.addView(tileRow(new View[]{
                tile("MG", "Merge", T("ភ្ជាប់គ្នា"), 0xFF0E4A4A, 0xFF123A5A, OP_MERGE, false),
                tile("MX", "Mix", T("លាយសម្លេង"), 0xFF3A1B6B, 0xFF2A1B5A, OP_MIX, false),
                tile("SP", "Split", T("បំបែក"), 0xFF0E4A6B, 0xFF123A6B, OP_SPLIT, true),
        }));
        col.addView(tileRow(new View[]{
                tile("IN", "Insert", T("បញ្ចូល"), 0xFF123A6B, 0xFF0E3A5A, OP_INSERT, false),
                tile("VOL", "Volume Booster", T("បង្កើនសម្លេង"), 0xFF0E4A3A, 0xFF123A4A, OP_VOLUME, true),
                spacer(),
        }));
        col.addView(sectionTitle(T("Audio Processing  •  ដំណើរការ")));
        col.addView(tileRow(new View[]{
                tile("MP3", "Video to MP3", T("វីដេអូ → សម្លេង"), 0xFF4A1B5A, 0xFF3A1B6B, OP_V2MP3, false),
                tile("MP4", "MP3 to Video", T("សម្លេង → វីដេអូ"), 0xFF6B4A1B, 0xFF5A3A2A, OP_MP32V, true),
                tile("NR", "Noise Remover", T("ដកសម្លេងរំខាន"), 0xFF0E5A4A, 0xFF0E4A5A, OP_NOISE, true),
        }));
        col.addView(tileRow(new View[]{
                tile("WAV", "Convert to WAV", T("ប្តូរទៅ WAV"), 0xFF0E5A3A, 0xFF123A5A, OP_WAV, true),
                tile("SM", "Sound Mastering", T("កែសម្លេងចុងក្រោយ"), 0xFF6B3A1B, 0xFF4A2A5A, OP_MASTER, true),
                spacer(),
        }));
        col.addView(sectionTitle(T("Creative  •  ច្នៃប្រឌិត")));
        col.addView(tileRow(new View[]{
                tile("EQ", "Equalizer", T("កែតាមប្រេកង់"), 0xFF6B4A1B, 0xFF4A2A3A, OP_EQ, false),
                tile("TXT", "Text to Audio", T("អត្ថបទ→សម្លេង"), 0xFF5A1B4A, 0xFF3A1B6B, OP_TTS, true),
                tile("STT", "Speech to Text", T("សម្លេង→អត្ថបទ"), 0xFF0E4A6B, 0xFF123A5A, OP_STT, true),
        }));
        col.addView(tileRow(new View[]{
                tile("VC", "Voice Changer", T("ប្តូរសម្លេង"), 0xFF0E5A4A, 0xFF0E3A5A, OP_VOICE, true),
                tile("REC", "Recorder", T("ថតសម្លេង"), 0xFF6B2A1B, 0xFF4A1B3A, OP_REC, false),
                spacer(),
        }));
        TextView note = new TextView(this);
        note.setText(T("មុខងារទាំងអស់ឥតគិតថ្លៃ។ PRO = គ្មាន Ads។"));
        note.setTextColor(0xFF8A93B8);
        note.setTextSize(12);
        note.setPadding(0, dp(10), 0, 0);
        col.addView(note);
        return sv;
    }

    private TextView sectionTitle(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(0xFFC7D2FF);
        t.setTextSize(17);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, dp(14), 0, dp(10));
        return t;
    }

    private LinearLayout tileRow(View[] tiles) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (View t : tiles) {
            // Wrap height (min 118dp on the tile) so long
            // translations grow instead of clipping.
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMargins(dp(4), dp(4), dp(4), dp(4));
            row.addView(t, lp);
        }
        return row;
    }

    private View spacer() { return new View(this); }

    /** True when a network is connected (Wi-Fi/mobile). */
    private boolean hasInternet() {
        try {
            android.net.ConnectivityManager cm =
                    (android.net.ConnectivityManager)
                    getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            if (Build.VERSION.SDK_INT >= 23) {
                android.net.Network n = cm.getActiveNetwork();
                if (n == null) return false;
                android.net.NetworkCapabilities c =
                        cm.getNetworkCapabilities(n);
                // VPN counts too (Lyly may use one): an active
                // network with INTERNET capability is online,
                // whatever the transport.
                return c != null && (c.hasCapability(
                        android.net.NetworkCapabilities
                                .NET_CAPABILITY_INTERNET)
                        || c.hasTransport(
                        android.net.NetworkCapabilities.TRANSPORT_WIFI)
                        || c.hasTransport(
                        android.net.NetworkCapabilities.TRANSPORT_CELLULAR)
                        || c.hasTransport(
                        android.net.NetworkCapabilities.TRANSPORT_ETHERNET)
                        || c.hasTransport(
                        android.net.NetworkCapabilities.TRANSPORT_VPN));
            }
            android.net.NetworkInfo info = cm.getActiveNetworkInfo();
            return info != null && info.isConnected();
        } catch (Exception e) {
            return false;
        }
    }

    /** Any active network at all, even before its
     *  capabilities validate (launch on slow internet).
     *  Opening a work screen must not dead-tap while the
     *  network state is still settling; the Save ad gate
     *  still checks hasInternet() strictly. */
    private boolean hasAnyNetwork() {
        try {
            android.net.ConnectivityManager cm =
                    (android.net.ConnectivityManager)
                    getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            if (Build.VERSION.SDK_INT >= 23) {
                return cm.getActiveNetwork() != null;
            }
            android.net.NetworkInfo info =
                    cm.getActiveNetworkInfo();
            return info != null;
        } catch (Exception e) {
            return false;
        }
    }

    /** Dim PRO tiles only while offline AND not PRO: a
     *  cached PRO grant keeps PRO work screens open and
     *  undimmed offline (v1.25 login-once rule). */
    private void refreshPremiumTiles() {
        float a = (hasInternet() || isPro()) ? 1f : 0.45f;
        for (View t : premiumTiles) t.setAlpha(a);
    }

    private View tile(String icon, String name, String khmer, int c1, int c2,
                      final String op, boolean premium) {
        // PRO feature (Lyly red-checked): small PRO badge.
        // Still opens immediately for everyone; Free saving
        // from it watches 3 ads, non-PRO features 1 ad.
        controlCount++;
        FrameLayout frame = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR, new int[]{c1, c2});
        bg.setCornerRadius(dp(18));
        frame.setBackground(bg);
        frame.setClickable(true);
        frame.setFocusable(true);
        frame.setMinimumHeight(dp(118));
        frame.setContentDescription(name);
        LinearLayout inner = new LinearLayout(this);
        inner.setOrientation(LinearLayout.VERTICAL);
        inner.setGravity(Gravity.CENTER);
        // Children must never intercept the tile tap.
        inner.setClickable(false);
        inner.setFocusable(false);
        // Letter badge (e.g. AI / EQ / WAV): plain ASCII text always
        // renders; emoji/symbol glyphs can show as tofu boxes on some
        // phones (Vivo Y21), so no symbol icons anywhere in the UI.
        TextView ic = new TextView(this);
        ic.setText(icon);
        ic.setTextColor(Color.WHITE);
        ic.setTextSize(icon.length() >= 3 ? 17 : 20);
        ic.setTypeface(Typeface.DEFAULT_BOLD);
        ic.setGravity(Gravity.CENTER);
        ic.setPadding(dp(12), dp(5), dp(12), dp(5));
        GradientDrawable icBg = new GradientDrawable();
        icBg.setColor(0x55000000);
        icBg.setCornerRadius(dp(999));
        icBg.setStroke(dp(1), 0x66FFFFFF);
        ic.setBackground(icBg);
        LinearLayout.LayoutParams icLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        icLp.gravity = Gravity.CENTER_HORIZONTAL;
        icLp.setMargins(0, 0, 0, dp(6));
        inner.addView(ic, icLp);
        TextView nm = new TextView(this);
        nm.setText(name);
        nm.setTextColor(Color.WHITE);
        nm.setTextSize(15);
        nm.setTypeface(Typeface.DEFAULT_BOLD);
        nm.setGravity(Gravity.CENTER);
        nm.setPadding(dp(6), 0, dp(6), 0);
        nm.setMaxLines(2);
        inner.addView(nm);
        // Subtitle only when it adds information (in English
        // it would duplicate the tile name, e.g. Trim/Trim).
        if (khmer != null && !khmer.equalsIgnoreCase(name)) {
            TextView kh = new TextView(this);
            kh.setText(khmer);
            kh.setTextColor(0xFFBFD0FF);
            kh.setTextSize(12);
            kh.setGravity(Gravity.CENTER);
            kh.setPadding(dp(6), 0, dp(6), dp(4));
            kh.setMaxLines(2);
            inner.addView(kh);
        }
        for (int i = 0; i < inner.getChildCount(); i++) {
            inner.getChildAt(i).setClickable(false);
            inner.getChildAt(i).setFocusable(false);
        }
        frame.addView(inner, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if (premium) {
            TextView pro = new TextView(this);
            pro.setText("PRO");
            pro.setTextColor(0xFF06222E);
            pro.setTextSize(10);
            pro.setTypeface(Typeface.DEFAULT_BOLD);
            pro.setPadding(dp(6), dp(2), dp(6), dp(2));
            GradientDrawable proBg = new GradientDrawable();
            proBg.setColor(0xFFFFC94D);
            proBg.setCornerRadius(dp(999));
            pro.setBackground(proBg);
            FrameLayout.LayoutParams proLp =
                    new FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            Gravity.TOP | Gravity.END);
            proLp.setMargins(0, dp(6), dp(6), 0);
            frame.addView(pro, proLp);
        }
        if (premium) premiumTiles.add(frame);
        frame.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(final View v) {
                if (!ProLogic.tileOpensOffline(premium,
                        hasInternet() || hasAnyNetwork(),
                        isPro())) {
                    // Free + PRO feature + offline: clear
                    // message, never silent nothing. Cached
                    // PRO opens the screen offline (v1.25).
                    toast(T("ត្រូវការ Internet"));
                    refreshPremiumTiles();
                    return;
                }
                v.setAlpha(0.55f);
                v.postDelayed(new Runnable() {
                    @Override public void run() { v.setAlpha(1f); refreshPremiumTiles(); }
                }, 350);
                busy(T("បើកផ្ទាំង ") + opName(op));
                // v1.19 (Lyly): work screen first, immediately.
                // No ad before entry; slow internet never
                // blocks work. The interstitial preloads in
                // the background while working, for Save.
                openToolSafe(op, false);
                // v1.20: NO ads/billing work on the tile-tap
                // path. The save interstitial preloads from
                // goHome/onResume instead, so nothing can
                // stall or overlay the work screen opening.
            }
        });
        return frame;
    }

    // ------------------------------------------------------------------
    // Shared UI helpers (no working panel/toast, user request v1.16)
    // ------------------------------------------------------------------
    private void busy(String actionKhmer) {
        // User request v1.16: no working panel/toast anywhere.
    }

    /** Register a button to grey out while a heavy job runs. */
    private <T extends View> T registerBusyView(T v) {
        busyViews.add(v);
        v.setEnabled(!jobRunning.get());
        v.setAlpha(jobRunning.get() ? 0.45f : 1f);
        return v;
    }

    private void setBusyUi(boolean busyNow) {
        for (View v : busyViews) {
            v.setEnabled(!busyNow);
            v.setAlpha(busyNow ? 0.45f : 1f);
        }
    }

    /** Acquire the single heavy-job slot; false = already running
     *  (double tap is ignored silently, no panel/toast). */
    private boolean acquireJob() {
        if (!jobRunning.compareAndSet(false, true)) return false;
        setBusyUi(true);
        return true;
    }

    private void releaseJob() {
        jobRunning.set(false);
        runOnUiThread(new Runnable() {
            @Override public void run() { setBusyUi(false); }
        });
    }

    /** True (with a short toast) while a save is running:
     *  back/exit/tile navigation waits until saving ends. */
    private boolean blockIfSaving() {
        if (!FileLogic.saveBlocksNavigation(saveInProgress)) {
            return false;
        }
        toast(T("កំពុងរក្សាទុក"));
        return true;
    }

    /** Start the save progress dialog (UI thread). Shown
     *  continuously, not cancelable, until endSaveProgress. */
    private void beginSaveProgress() {
        saveInProgress = true;
        saveProgressShown = FileLogic.SAVE_PROGRESS_INDETERMINATE;
        saveProgressLastUiMs = 0;
        if (isFinishing() || isDestroyed()) return;
        try {
            if (saveProgressDialog != null
                    && saveProgressDialog.isShowing()) {
                updateSaveProgressUi();
                return;
            }
            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding(dp(20), dp(8), dp(20), dp(16));
            saveProgressText = new TextView(this);
            saveProgressText.setText(T("កំពុងរក្សាទុក"));
            saveProgressText.setTextSize(16);
            saveProgressText.setGravity(Gravity.CENTER);
            box.addView(saveProgressText);
            saveProgressBar = new ProgressBar(this, null,
                    android.R.attr.progressBarStyleHorizontal);
            saveProgressBar.setMax(100);
            saveProgressBar.setIndeterminate(true);
            saveProgressBar.setContentDescription("Save progress");
            LinearLayout.LayoutParams lp =
                    new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, dp(12), 0, 0);
            box.addView(saveProgressBar, lp);
            saveProgressDialog = new AlertDialog.Builder(this)
                    .setTitle(T("កំពុងរក្សាទុក"))
                    .setView(box)
                    .setCancelable(false)
                    .create();
            saveProgressDialog.setCanceledOnTouchOutside(false);
            saveProgressDialog.show();
        } catch (Throwable t) {
            // Dialog failure must not lose the save itself;
            // navigation stays blocked by saveInProgress.
            Log.d("AudioEditorSave", "progress dialog: " + t);
        }
    }

    /** Real percent update from any thread (monotonic). */
    private void updateSaveProgressPercent(int pct) {
        int next = FileLogic.saveProgressMonotonic(
                saveProgressShown, pct);
        if (next == saveProgressShown) return;
        saveProgressShown = next;
        long now = System.currentTimeMillis();
        if (now - saveProgressLastUiMs < 100) {
            // Still refresh shortly after, so the last percent
            // of a burst is never lost from the screen.
            interstitialHandler.postDelayed(new Runnable() {
                @Override public void run() {
                    updateSaveProgressUi();
                }
            }, 120);
            return;
        }
        saveProgressLastUiMs = now;
        runOnUiThread(new Runnable() {
            @Override public void run() { updateSaveProgressUi(); }
        });
    }

    /** Phase progress: done/total mapped to [startPct,endPct]. */
    private void updateSaveProgressPhase(int startPct, int endPct,
                                         long done, long total) {
        updateSaveProgressPercent(FileLogic.savePhasePercent(
                startPct, endPct, done, total));
    }

    private AudioEngine.ProgressListener saveProgressListener(
            final int startPct, final int endPct) {
        return new AudioEngine.ProgressListener() {
            @Override public void onProgress(long done, long total) {
                updateSaveProgressPhase(startPct, endPct, done, total);
            }
        };
    }

    private void updateSaveProgressUi() {
        if (saveProgressBar == null || saveProgressText == null) {
            return;
        }
        int pct = saveProgressShown;
        if (pct < 0) {
            saveProgressBar.setIndeterminate(true);
            saveProgressText.setText(T("កំពុងរក្សាទុក"));
        } else {
            saveProgressBar.setIndeterminate(false);
            saveProgressBar.setProgress(pct);
            saveProgressText.setText(T("កំពុងរក្សាទុក")
                    + "  " + pct + "%");
        }
    }

    /** Save finished or failed: unblock leaving, hide dialog. */
    private void endSaveProgress() {
        saveInProgress = false;
        runOnUiThread(new Runnable() {
            @Override public void run() {
                if (saveProgressDialog != null) {
                    try { saveProgressDialog.dismiss(); }
                    catch (Exception ignored) { }
                    saveProgressDialog = null;
                }
                saveProgressBar = null;
                saveProgressText = null;
            }
        });
    }

    /**
     * Finished panel (v1.22, Lyly): after saving completes,
     * title «រក្សាទុករួច», the finished file(s) below (tap to
     * play/open), and an Exit button «ចាកចេញ» — the way out.
     * Not cancelable: during saving progress cannot exit, and
     * this panel is left only via Exit (back to home).
     */
    private void showSavedPanel(final List<File> done) {
        if (isFinishing() || isDestroyed()) return;
        // Result plays immediately (audio only).
        if (done != null && !done.isEmpty()
                && FileLogic.shouldAutoplay(done.get(0).getName())) {
            playPreview(SimpleFileProvider.uriFor(done.get(0)), 0);
        }
        LinearLayout rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        rows.setPadding(dp(20), dp(8), dp(20), dp(8));
        if (done != null) for (final File f : done) {
            final boolean audio =
                    FileLogic.shouldAutoplay(f.getName());
            Button row = smallBtn(
                    (audio ? T("ចាក់") + "  " : "") + f.getName(),
                    f.getName(),
                    new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (audio) {
                        playPreview(SimpleFileProvider.uriFor(f), 0);
                    } else {
                        try {
                            Intent i = new Intent(Intent.ACTION_VIEW);
                            i.setDataAndType(
                                    SimpleFileProvider.uriFor(f),
                                    mimeFor(f));
                            i.addFlags(Intent
                                    .FLAG_GRANT_READ_URI_PERMISSION);
                            startActivity(i);
                        } catch (Exception e) {
                            toast(f.getName());
                        }
                    }
                }
            });
            row.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            rows.addView(row);
        }
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(T("រក្សាទុករួច"))
                .setView(rows)
                .setCancelable(false)
                .setPositiveButton(T("ចាកចេញ"),
                        new android.content.DialogInterface
                                .OnClickListener() {
                    @Override public void onClick(
                            android.content.DialogInterface d, int w) {
                        goHome();
                    }
                })
                .create();
        dialog.setCanceledOnTouchOutside(false);
        dialog.show();
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
    }

    private Button actionButton(String text, final String busyText,
                                final View.OnClickListener action) {
        controlCount++;
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(15);
        b.setTextColor(Color.WHITE);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(PANEL2);
        bg.setCornerRadius(dp(14));
        bg.setStroke(dp(1), CYAN);
        b.setBackground(bg);
        b.setPadding(dp(12), dp(10), dp(12), dp(10));
        b.setMinimumHeight(dp(48));
        b.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                busy(busyText);
                if (action != null) action.onClick(v);
            }
        });
        return b;
    }

    /** Small compact Save button (v1.19, Lyly: small button). */
    private Button smallSaveButton(String text,
                                   View.OnClickListener action) {
        controlCount++;
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(14);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(0xFF06222E);
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0xFF35C4FF, 0xFF2EE6A8});
        bg.setCornerRadius(dp(12));
        b.setBackground(bg);
        b.setPadding(dp(10), dp(6), dp(10), dp(6));
        b.setMinimumHeight(dp(40));
        b.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                saveWaitButton = (Button) v;
                saveWaitButtonText = ((Button) v).getText().toString();
                if (action != null) action.onClick(v);
            }
        });
        return b;
    }

    private Button saveButton(String text, View.OnClickListener action) {
        controlCount++;
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(17);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(0xFF06222E);
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0xFF35C4FF, 0xFF2EE6A8});
        bg.setCornerRadius(dp(16));
        b.setBackground(bg);
        b.setPadding(dp(16), dp(14), dp(16), dp(14));
        b.setMinimumHeight(dp(48));
        b.setOnClickListener(action);
        return b;
    }


    /** Save-as format action: format is "mp3" or "wav". */
    private interface FormatAction { void start(String format); }

    private String extFor(String format) {
        return "mp3".equals(format) ? ".mp3" : ".wav";
    }

    /**
     * Write PCM to f's name atomically: temp file first, then
     * rename to a unique name — never overwrites an existing
     * file, and a failed export never deletes a previous good
     * file. Returns the actual file written.
     */
    private File writeFormat(final AudioEngine.Pcm pcm, File f,
                             final String format) throws Exception {
        return OutputNames.writeUnique(f, new OutputNames.Writer() {
            @Override public void write(File temp) throws Exception {
                if ("mp3".equals(format)) {
                    // Native LAME is one call: no honest percent,
                    // the bar stays indeterminate until done.
                    Mp3Encoder.encode(pcm, temp);
                } else {
                    AudioEngine.writeWav(pcm, temp,
                            saveProgressListener(5, 90));
                }
            }
        });
    }

    /**
     * Two small save buttons below the tool controls (v1.19):
     * MP3 / WAV. Tapping one finishes the work: Free users
     * watch one interstitial first (wait for ad), then saving
     * proceeds automatically via runJob's save gate.
     */
    private View saveFormatButtons(final FormatAction action) {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        TextView lab = label(T("រក្សាទុកជា៖"));
        lab.setPadding(0, dp(12), 0, dp(6));
        wrap.addView(lab);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Button mp3 = registerBusyView(smallSaveButton("MP3", new View.OnClickListener() {
            @Override public void onClick(View v) {
                busy(T("រក្សាទុកជា MP3"));
                action.start("mp3");
            }
        }));
        Button wav = registerBusyView(smallSaveButton("WAV", new View.OnClickListener() {
            @Override public void onClick(View v) {
                busy(T("រក្សាទុកជា WAV"));
                action.start("wav");
            }
        }));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(0, 0, dp(6), 0);
        row.addView(mp3, lp);
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp2.setMargins(dp(6), 0, 0, 0);
        row.addView(wav, lp2);
        wrap.addView(row);
        return wrap;
    }

    /** Single Save-as-WAV button (Convert to WAV screen: an MP3
     *  button there would be misleading). */
    private View saveWavButton(final FormatAction action) {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        TextView lab = label(T("រក្សាទុកជា៖"));
        lab.setPadding(0, dp(12), 0, dp(6));
        wrap.addView(lab);
        wrap.addView(registerBusyView(smallSaveButton("WAV",
                new View.OnClickListener() {
            @Override public void onClick(View v) {
                busy(T("រក្សាទុកជា WAV"));
                action.start("wav");
            }
        })));
        return wrap;
    }

    private Button smallBtn(String text, final String busyText,
                            final View.OnClickListener action) {
        controlCount++;
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(13);
        b.setTextColor(CYAN);
        b.setMinimumWidth(dp(48));
        b.setMinimumHeight(dp(48));
        b.setBackgroundColor(Color.TRANSPARENT);
        b.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                busy(busyText);
                if (action != null) action.onClick(v);
            }
        });
        return b;
    }

    private LinearLayout card(String title) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(14), dp(12), dp(14), dp(12));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(PANEL);
        bg.setCornerRadius(dp(16));
        c.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(6), 0, dp(6));
        c.setLayoutParams(lp);
        if (title != null) {
            TextView t = new TextView(this);
            t.setText(title);
            t.setTextColor(0xFFC7D2FF);
            t.setTextSize(15);
            t.setTypeface(Typeface.DEFAULT_BOLD);
            t.setPadding(0, 0, 0, dp(8));
            c.addView(t);
        }
        return c;
    }


    /** Pretty gradient card (Watch Ads / Plan / Upgrade). */
    private LinearLayout gradientCard(int[] colors, int strokeColor) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(18), dp(16), dp(18), dp(16));
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR, colors);
        bg.setCornerRadius(dp(22));
        if (strokeColor != 0) bg.setStroke(dp(1), strokeColor);
        c.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(7), 0, dp(7));
        c.setLayoutParams(lp);
        return c;
    }

    /** Small rounded pill badge, e.g. reward / FREE / PRO. */
    private TextView pillBadge(String text, int bgColor, int fgColor) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(fgColor);
        t.setTextSize(12);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(12), dp(5), dp(12), dp(5));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(bgColor);
        bg.setCornerRadius(dp(999));
        t.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(4), dp(8), dp(4));
        t.setLayoutParams(lp);
        return t;
    }

    /** Round badge bubble with short ASCII text (AD / PRO / FREE / UP).
     *  Text badges only: symbol/emoji glyphs can render as tofu boxes. */
    private TextView iconBubble(String symbol, int bgColor, int fgColor) {
        TextView t = new TextView(this);
        t.setText(symbol);
        t.setTextColor(fgColor);
        t.setTextSize(symbol.length() >= 4 ? 13
                : symbol.length() == 3 ? 16 : 19);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(bgColor);
        t.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(52), dp(52));
        lp.setMargins(0, 0, dp(12), 0);
        t.setLayoutParams(lp);
        return t;
    }

    private LinearLayout hRow() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        return r;
    }

    private View dividerLine() {
        View v = new View(this);
        v.setBackgroundColor(0x33FFFFFF);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        lp.setMargins(0, dp(10), 0, dp(10));
        v.setLayoutParams(lp);
        return v;
    }

    private TextView label(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(Color.WHITE);
        t.setTextSize(14);
        t.setPadding(0, dp(6), 0, dp(4));
        return t;
    }

    private TextView mutedLabel(String text) {
        TextView t = label(text);
        t.setTextColor(MUTED);
        t.setTextSize(13);
        return t;
    }

    private EditText numberField(String value) {
        controlCount++;
        EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        e.setText(value);
        e.setTextColor(Color.WHITE);
        e.setSingleLine(true);
        e.setMinimumHeight(dp(48));
        return e;
    }

    private EditText textField(String hint) {
        controlCount++;
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setHintTextColor(0xFF6E7BB0);
        e.setTextColor(Color.WHITE);
        e.setSingleLine(true);
        e.setMinimumHeight(dp(48));
        return e;
    }

    private CheckBox toggle(String text, boolean checked) {
        controlCount++;
        CheckBox c = new CheckBox(this);
        c.setText(text);
        c.setTextColor(Color.WHITE);
        c.setTextSize(14);
        c.setMinimumHeight(dp(48));
        c.setChecked(checked);
        c.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { }
        });
        return c;
    }

    /** Slider with live label; value shown via format with %d placeholder. */
    private SeekBar slider(LinearLayout parent, final String labelFmt,
                           int max, int progress) {
        controlCount++;
        final TextView lab = label(String.format(Locale.US, labelFmt, progress));
        parent.addView(lab);
        SeekBar sb = new SeekBar(this);
        sb.setMax(max);
        sb.setProgress(progress);
        sb.setTag(new Object[]{lab, labelFmt});
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                lab.setText(String.format(Locale.US, labelFmt, p));
            }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { }
        });
        parent.addView(sb);
        return sb;
    }

    private RadioGroup radioChoice(LinearLayout parent, String[] options, int checkedIndex) {
        RadioGroup rg = new RadioGroup(this);
        rg.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < options.length; i++) {
            controlCount++;
            RadioButton rb = new RadioButton(this);
            rb.setText(options[i]);
            rb.setTextColor(Color.WHITE);
            rb.setTextSize(14);
            rb.setMinimumHeight(dp(48));
            rb.setId(i + 1);
            rg.addView(rb);
        }
        rg.check(checkedIndex + 1);
        rg.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(RadioGroup g, int id) { }
        });
        parent.addView(rg);
        return rg;
    }

    private double parseNum(EditText e, double fallback) {
        try {
            return Double.parseDouble(e.getText().toString().trim());
        } catch (Exception ex) {
            return fallback;
        }
    }

    /**
     * Duration for time sliders: probed duration, or a generous
     * cap (15:00, the decode limit) when probing fails — never
     * 1 s, which would cap the slider and truncate the tail.
     * Export clamps to the real duration after decoding.
     */
    private double sliderDurationSec(Uri uri) {
        if (uri == null) return 60;
        double dur = probeDur(uri);
        return dur > 0 ? dur : AudioEngine.MAX_DURATION_SEC;
    }

    /**
     * Cached probe {durationSec, sampleRate, channels}, or
     * {-1,-1,-1} while loading. Probing (extractor/retriever)
     * runs on the io executor, never the UI thread; when it
     * lands, the current tool screen rebuilds once (settings,
     * text and scroll preserved, time sliders rescaled) so
     * durations/rates become truthful. Generation + op + slot
     * checks keep stale results from touching a new screen.
     */
    private double[] probeInfo(Uri uri) {
        if (uri == null) return new double[]{-1, -1, -1};
        double[] info = probeCache.get(uri.toString());
        if (info != null) return info;
        requestProbe(uri);
        return new double[]{-1, -1, -1};
    }

    /** Blocking probe for background threads (export jobs). */
    private double[] probeInfoBlocking(Uri uri) {
        if (uri == null) return new double[]{-1, -1, -1};
        String key = uri.toString();
        double[] info = probeCache.get(key);
        if (info == null) {
            info = new double[]{
                    AudioEngine.probeDurationSec(this, uri),
                    AudioEngine.probeSampleRate(this, uri),
                    AudioEngine.probeChannels(this, uri)};
            if (probeCache.size() > 64) probeCache.clear();
            probeCache.put(key, info);
        }
        return info;
    }

    private void requestProbe(final Uri uri) {
        final String key = uri.toString();
        if (!probePending.add(key)) return;
        final String opAtStart = currentOp;
        final int gen = probeGeneration.get();
        safeIo(new Runnable() {
            @Override public void run() {
                probeInfoBlocking(uri);
                probePending.remove(key);
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        if (gen != probeGeneration.get()) return;
                        if (opAtStart == null
                                || !opAtStart.equals(currentOp)) return;
                        if (!isToolOp(currentOp)) return;
                        boolean stillChosen = false;
                        for (Uri u : files) {
                            if (uri.equals(u)) stillChosen = true;
                        }
                        if (!stillChosen) return;
                        restoreScaleSliders = true;
                        try { openTool(currentOp, true); }
                        finally { restoreScaleSliders = false; }
                    }
                });
            }
        });
    }

    private double probeDur(Uri uri) { return probeInfo(uri)[0]; }
    private int probeRate(Uri uri) { return (int) probeInfo(uri)[1]; }
    private int probeCh(Uri uri) { return (int) probeInfo(uri)[2]; }

    /** Slider steps (x0.1 s) covering dur without truncating the
     *  tail: ceil, so the last partial 0.1 s is reachable. */
    private int sliderSteps(double dur) {
        return LiveDsp.sliderSteps(dur);
    }

    /**
     * Two-way bind a seconds number field to a x0.1 s slider:
     * typing applies immediately (no extra button), dragging the
     * slider updates the field. Preview sync reads the slider,
     * so both stay truthful.
     */
    private void bindSecondsField(final EditText field, final SeekBar sb) {
        final boolean[] updating = new boolean[1];
        final Object[] tag = (Object[]) sb.getTag();
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p,
                                                  boolean fromUser) {
                if (tag != null) {
                    ((TextView) tag[0]).setText(String.format(
                            Locale.US, (String) tag[1], p));
                }
                if (!updating[0] && !restoringState) {
                    updating[0] = true;
                    field.setText(String.format(Locale.US, "%.1f", p / 10.0));
                    updating[0] = false;
                }
            }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { }
        });
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence c,
                    int a, int b, int d) { }
            @Override public void onTextChanged(CharSequence c,
                    int a, int b, int d) { }
            @Override public void afterTextChanged(Editable e) {
                if (updating[0] || restoringState) return;
                try {
                    double sec = Double.parseDouble(e.toString().trim());
                    if (Double.isNaN(sec) || Double.isInfinite(sec)) return;
                    int progress = (int) Math.round(sec * 10);
                    progress = Math.max(0, Math.min(sb.getMax(), progress));
                    if (progress != sb.getProgress()) {
                        updating[0] = true;
                        sb.setProgress(progress);
                        updating[0] = false;
                    }
                } catch (Exception ignored) {
                    // Partial typing ("1.") — wait for a full number.
                }
            }
        });
    }

    /** Display name from cache, else a placeholder segment;
     *  the provider query runs off the UI thread. */
    private String fileName(Uri uri) {
        if (uri == null) return T("មិនទាន់ជ្រើស");
        String cached = nameCache.get(uri.toString());
        if (cached != null) return cached;
        requestFileName(uri, null, null);
        String seg = uri.getLastPathSegment();
        return seg != null ? seg : T("ឯកសារ");
    }

    /** Fill label (prefix + name) when the query returns, only
     *  if that label is still on the current screen. */
    private void requestFileName(final Uri uri,
            final TextView label, final String prefix) {
        final String key = uri.toString();
        if (nameCache.containsKey(key)) {
            if (label != null) {
                label.setText(prefix + nameCache.get(key));
            }
            return;
        }
        final String opAtStart = currentOp;
        safeIo(new Runnable() {
            @Override public void run() {
                String name = null;
                Cursor c = null;
                try {
                    c = getContentResolver().query(uri,
                            new String[]{OpenableColumns.DISPLAY_NAME},
                            null, null, null);
                    if (c != null && c.moveToFirst()) {
                        int idx = c.getColumnIndex(
                                OpenableColumns.DISPLAY_NAME);
                        if (idx >= 0) name = c.getString(idx);
                    }
                } catch (Exception ignored) {
                } finally {
                    if (c != null) c.close();
                }
                if (name == null || name.isEmpty()) {
                    String seg = uri.getLastPathSegment();
                    name = seg != null ? seg : T("ឯកសារ");
                }
                if (nameCache.size() > 128) nameCache.clear();
                nameCache.put(key, name);
                if (label == null) return;
                final String done = name;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        if (opAtStart == null
                                ? currentOp != null
                                : !opAtStart.equals(currentOp)) return;
                        label.setText(prefix + done);
                    }
                });
            }
        });
    }

    private String fmtSec(double sec) {
        if (sec < 0) return "?";
        int m = (int) (sec / 60);
        double s = sec - m * 60;
        return m > 0 ? String.format(Locale.US, "%d:%04.1f", m, s)
                : String.format(Locale.US, T("%.1f វិនាទី"), sec);
    }

    /** The isolated slot list for one tool. */
    private List<Uri> slotsFor(String op) {
        return toolFiles.slotsFor(op);
    }

    private Uri fileAt(int slot) {
        return (slot >= 0 && slot < files.size()) ? files.get(slot) : null;
    }

    private void setFileAt(int slot, Uri uri) {
        while (files.size() <= slot) files.add(null);
        files.set(slot, uri);
    }

    private int pickedCount() {
        int n = 0;
        for (Uri u : files) if (u != null) n++;
        return n;
    }

    /**
     * File slot row: name + pick button. Name/duration load
     * async (no UI blocking); picking rebuilds the screen with
     * sliders/text/scroll preserved. A short All-files button
     * covers files the mime filter greys out.
     */
    private View fileSlotRow(final int slot, String slotLabel, final String mime,
                             final String pickTitle) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        Uri uri = fileAt(slot);
        TextView name = label(slotLabel + T("៖ ") + fileName(uri));
        row.addView(name);
        if (uri != null) {
            requestFileName(uri, name, slotLabel + T("៖ "));
        }
        if (uri != null && !mime.startsWith("image")) {
            double dur = probeDur(uri); // async; rebuilds when ready
            if (dur > 0) row.addView(mutedLabel(T("រយៈពេល៖ ") + fmtSec(dur)));
        }
        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        Button pick = actionButton(uri == null ? T("ជ្រើសឯកសារ") : T("ប្តូរឯកសារ"),
                T("បើកជ្រើស ") + slotLabel, new View.OnClickListener() {
            @Override public void onClick(View v) {
                pendingPickSlot = slot;
                pickFile(mime, pickTitle);
            }
        });
        btns.addView(pick, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        btns.addView(smallBtn(T("ឯកសារទាំងអស់"), T("ឯកសារទាំងអស់"),
                new View.OnClickListener() {
            @Override public void onClick(View v) {
                pendingPickSlot = slot;
                pickAllFiles(pickTitle);
            }
        }), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        row.addView(btns);
        return row;
    }

    /** Unfiltered picker: valid files are never greyed out. */
    private void pickAllFiles(String title) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            startActivityForResult(Intent.createChooser(i, title), REQ_PICK);
        } catch (Exception e) {
            toast(T("បើកជ្រើសឯកសារមិនបានទេ"));
        }
    }

    private void pickFile(String type, String title) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType(type);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        if ("*/*".equals(type)) {
            // Trim/WAV: audio + video, nothing greyed that plays.
            i.putExtra(Intent.EXTRA_MIME_TYPES,
                    new String[]{"audio/*", "video/*"});
        }
        try {
            startActivityForResult(Intent.createChooser(i, title), REQ_PICK);
        } catch (Exception e) {
            toast(T("បើកជ្រើសឯកសារមិនបានទេ"));
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_SAVE_AS) {
            final File src = pendingSaveAs;
            pendingSaveAs = null;
            if (resultCode != RESULT_OK || data == null
                    || data.getData() == null || src == null) return;
            final Uri dest = data.getData();
            takePersistable(data);
            safeIo(new Runnable() {
                @Override public void run() {
                    boolean ok = false;
                    InputStream in = null;
                    OutputStream out = null;
                    try {
                        in = new FileInputStream(src);
                        out = getContentResolver()
                                .openOutputStream(dest, "wt");
                        if (out == null) throw new java.io.IOException();
                        byte[] buf = new byte[65536];
                        int n;
                        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                        out.flush();
                        ok = true;
                    } catch (Exception ignored) {
                    } finally {
                        if (in != null) try { in.close(); } catch (Exception ignored) { }
                        if (out != null) try { out.close(); } catch (Exception ignored) { }
                    }
                    final boolean done = ok;
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            toast(done ? T("រក្សាទុកទៅឯកសាររួចហើយ")
                                    : T("រក្សាទុកទៅឯកសារមិនបានទេ"));
                        }
                    });
                }
            });
            return;
        }
        if (requestCode != REQ_PICK) return;
        if (resultCode != RESULT_OK || data == null || data.getData() == null) {
            toast(T("មិនបានជ្រើសឯកសារទេ"));
            return;
        }
        takePersistable(data);
        if (pendingPickSlot >= 0) setFileAt(pendingPickSlot, data.getData());
        pendingPickSlot = -1;
        toast(T("ជ្រើសឯកសារហើយ ") + fileName(data.getData()));
        // Rebuild with sliders/text/scroll preserved (snapshot).
        // Merge: go to the top so the picked file's name in the
        // list is visible at once (Lyly v1.29).
        if (OP_MERGE.equals(currentOp)) scrollTopOnNextOpen = true;
        if (currentOp != null) openTool(currentOp, true);
    }

    /** Take the persistable grant only when the provider
     *  offered it, with exactly the flags it granted, so picked
     *  files stay readable after reboot/process death. */
    private void takePersistable(Intent data) {
        try {
            int flags = data.getFlags()
                    & (Intent.FLAG_GRANT_READ_URI_PERMISSION
                            | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            if ((data.getFlags()
                    & Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION) != 0
                    && flags != 0 && data.getData() != null) {
                getContentResolver().takePersistableUriPermission(
                        data.getData(), flags);
            }
        } catch (Exception ignored) { }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        captureToolState();
        outState.putString("currentOp", currentOp);
        outState.putString("filesOp", "language".equals(currentOp)
                && langReturnOp != null ? langReturnOp : currentOp);
        ArrayList<String> uris = new ArrayList<String>();
        for (Uri u : files) uris.add(u == null ? "" : u.toString());
        outState.putStringArrayList("files", uris);
        outState.putInt("pendingPickSlot", pendingPickSlot);
        outState.putBoolean("langFromAuth", langFromAuth);
        outState.putString("langReturnOp", langReturnOp);
        outState.putInt("watchAdsWatched", watchAdsWatched);
        // Tool/settings snapshots survive language recreate.
        ArrayList<String> snapOps = new ArrayList<String>();
        for (Map.Entry<String, List<int[]>> e : snapControls.entrySet()) {
            StringBuilder sb = new StringBuilder(e.getKey());
            for (int[] a : e.getValue()) {
                sb.append('|').append(a[0]).append(',')
                        .append(a[1]).append(',').append(a[2]);
            }
            snapOps.add(sb.toString());
            List<String> texts = snapTexts.get(e.getKey());
            outState.putStringArrayList("snapTexts_" + e.getKey(),
                    texts == null ? new ArrayList<String>()
                            : new ArrayList<String>(texts));
        }
        outState.putStringArrayList("snapOps", snapOps);
        // Scroll positions + recorder state survive rotation /
        // process death (text/sliders ride the snapshots above).
        ArrayList<String> scrolls = new ArrayList<String>();
        for (Map.Entry<String, Integer> e : scrollByOp.entrySet()) {
            scrolls.add(e.getKey() + "|" + e.getValue());
        }
        outState.putStringArrayList("scrolls", scrolls);
        outState.putBoolean("wasRecording", recording);
        outState.putString("recPartName",
                recFile == null ? null : recFile.getName());
    }

    private void restoreState(Bundle saved) {
        if (saved == null) return;
        currentOp = saved.getString("currentOp");
        ArrayList<String> uris = saved.getStringArrayList("files");
        String filesOp = saved.getString("filesOp");
        if (uris != null && filesOp != null) {
            List<Uri> slots = slotsFor(filesOp);
            slots.clear();
            for (String u : uris) slots.add(u == null || u.isEmpty() ? null : Uri.parse(u));
            files = slots;
        }
        pendingPickSlot = saved.getInt("pendingPickSlot", -1);
        langFromAuth = saved.getBoolean("langFromAuth", false);
        langReturnOp = saved.getString("langReturnOp");
        watchAdsWatched = WatchAds.clampWatched(
                saved.getInt("watchAdsWatched", 0));
        ArrayList<String> snapOps = saved.getStringArrayList("snapOps");
        if (snapOps != null) {
            for (String line : snapOps) {
                String[] parts = line.split("\\|");
                if (parts.length == 0) continue;
                List<int[]> snap = new ArrayList<int[]>();
                for (int i = 1; i < parts.length; i++) {
                    String[] n = parts[i].split(",");
                    if (n.length == 3) {
                        try {
                            snap.add(new int[]{Integer.parseInt(n[0]),
                                    Integer.parseInt(n[1]),
                                    Integer.parseInt(n[2])});
                        } catch (Exception ignored) { }
                    }
                }
                snapControls.put(parts[0], snap);
                ArrayList<String> texts =
                        saved.getStringArrayList("snapTexts_" + parts[0]);
                if (texts != null) snapTexts.put(parts[0], texts);
            }
        }
        ArrayList<String> scrolls = saved.getStringArrayList("scrolls");
        if (scrolls != null) {
            for (String line : scrolls) {
                int bar = line.lastIndexOf('|');
                if (bar > 0) {
                    try {
                        scrollByOp.put(line.substring(0, bar),
                                Integer.parseInt(line.substring(bar + 1)));
                    } catch (Exception ignored) { }
                }
            }
        }
        // wasRecording: onDestroy finalized the file before
        // rotation; after process death the .part file is
        // cleaned at startup with a message. Nothing to resume
        // silently here.
    }

    // ---- Preview playback ----
    private boolean isToolOp(String op) {
        return op != null && !op.startsWith("auth_")
                && !"language".equals(op) && !"watchads".equals(op)
                && !"settings".equals(op) && !"pro".equals(op);
    }

    /** Snapshot slider/checkbox/radio/text state of the current
     *  tool screen so a rebuild (picker, ad, navigation) restores
     *  the user's settings instead of resetting them. */
    private void captureToolState() {
        if (currentOp != null && toolView != null) {
            scrollByOp.put(currentOp, toolView.getScrollY());
        }
        if ((!isToolOp(currentOp) && !"settings".equals(currentOp)
                && !(currentOp != null
                        && currentOp.startsWith("auth_")))
                || toolView == null) return;
        List<View> controls = new ArrayList<View>();
        collectControls(toolView, controls);
        List<int[]> snap = new ArrayList<int[]>();
        List<String> texts = new ArrayList<String>();
        for (View v : controls) {
            if (v instanceof SeekBar) {
                SeekBar sb = (SeekBar) v;
                snap.add(new int[]{0, sb.getProgress(), sb.getMax()});
            } else if (v instanceof CheckBox) {
                snap.add(new int[]{1, ((CheckBox) v).isChecked() ? 1 : 0, 0});
            } else if (v instanceof RadioGroup) {
                snap.add(new int[]{2,
                        ((RadioGroup) v).getCheckedRadioButtonId(), 0});
            } else if (v instanceof EditText) {
                snap.add(new int[]{3, texts.size(), 0});
                EditText et = (EditText) v;
                boolean password = (et.getInputType()
                        & InputType.TYPE_TEXT_VARIATION_PASSWORD) != 0
                        || (et.getInputType()
                        & InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)
                        != 0;
                // Never snapshot passwords.
                texts.add(password ? "" : et.getText().toString());
            }
        }
        snapControls.put(currentOp, snap);
        snapTexts.put(currentOp, texts);
    }

    private void collectControls(View v, List<View> out) {
        if (v instanceof SeekBar || v instanceof CheckBox
                || v instanceof RadioGroup || v instanceof EditText) {
            out.add(v);
            if (v instanceof RadioGroup) return; // children are buttons
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++)
                collectControls(g.getChildAt(i), out);
        }
    }

    private void restoreToolState(String op) {
        List<int[]> snap = snapControls.get(op);
        if (snap == null || toolView == null) return;
        List<View> controls = new ArrayList<View>();
        collectControls(toolView, controls);
        if (controls.size() != snap.size()) return; // layout changed
        List<String> texts = snapTexts.get(op);
        restoringState = true;
        try {
            for (int i = 0; i < controls.size(); i++) {
                View v = controls.get(i);
                int[] s = snap.get(i);
                if (s[0] == 0 && v instanceof SeekBar) {
                    SeekBar sb = (SeekBar) v;
                    if (sb.getMax() == s[2]) {
                        sb.setProgress(s[1]);
                    } else if (restoreScaleSliders && s[2] > 0) {
                        // Probe landed: rescale time sliders so
                        // the chosen fraction (end = full) stays.
                        sb.setProgress((int) Math.round(
                                (double) s[1] * sb.getMax() / s[2]));
                    }
                    // Else range changed with a new file: keep
                    // the new screen's defaults.
                } else if (s[0] == 1 && v instanceof CheckBox) {
                    ((CheckBox) v).setChecked(s[1] == 1);
                } else if (s[0] == 2 && v instanceof RadioGroup) {
                    if (s[1] > 0) ((RadioGroup) v).check(s[1]);
                } else if (s[0] == 3 && v instanceof EditText
                        && texts != null && s[1] < texts.size()) {
                    ((EditText) v).setText(texts.get(s[1]));
                }
            }
        } finally {
            restoringState = false;
        }
    }

    /** Cancel a queued/in-flight preview load: it must never start
     *  playing after the user has moved on. */
    private void cancelPendingLive() {
        liveGeneration++;
        liveLoadingKey = null;
    }

    private void stopLive() {
        cancelPendingLive();
        masterPendingSig = "";
        liveHandler.removeCallbacksAndMessages(null);
        if (live != null) {
            if (liveKey != null) {
                savedLiveKey = liveKey;
                savedLivePosSec = live.positionSec();
            }
            live.stop();
            live = null;
        }
        liveSync = null; liveKey = null; liveParams = null;
    }

    /** Pause preview + media player, keeping position/settings. */
    private void pausePlayer() {
        liveHandler.removeCallbacksAndMessages(null);
        masterPendingSig = "";
        if (live != null) live.pause();
        if (player != null) {
            try {
                if (player.isPlaying()) player.pause();
            } catch (Exception ignored) { }
        }
    }

    private void stopPlayer() {
        stopLive();
        releasePlayer();
    }

    private void releasePlayer() {
        playerGeneration.incrementAndGet();
        if (player != null) {
            try { player.stop(); } catch (Exception ignored) { }
            try { player.release(); } catch (Exception ignored) { }
            player = null;
        }
        abandonAudioFocus();
    }

    private void requestAudioFocus() {
        if (focusHeld) return;
        try {
            if (audioManager == null)
                audioManager = (AudioManager)
                        getSystemService(Context.AUDIO_SERVICE);
            if (audioManager == null) return;
            AudioManager.OnAudioFocusChangeListener change =
                    new AudioManager.OnAudioFocusChangeListener() {
                @Override public void onAudioFocusChange(int focusChange) {
                    if (focusChange == AudioManager.AUDIOFOCUS_LOSS
                            || focusChange
                                    == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
                            || focusChange == AudioManager
                                    .AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
                        focusHeld = false;
                        // Call / other app: pause playback and TTS
                        // preview; a recording finalizes cleanly.
                        if (recording) finalizeRecording(true, false);
                        pausePlayer();
                        if (tts != null && !ttsSaving) {
                            try { tts.stop(); } catch (Exception ignored) { }
                        }
                    }
                }
            };
            int result;
            if (Build.VERSION.SDK_INT >= 26) {
                focusRequest = new AudioFocusRequest.Builder(
                        AudioManager.AUDIOFOCUS_GAIN)
                        .setAudioAttributes(new AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(
                                        AudioAttributes.CONTENT_TYPE_MUSIC)
                                .build())
                        .setOnAudioFocusChangeListener(change)
                        .build();
                result = audioManager.requestAudioFocus(focusRequest);
            } else {
                result = audioManager.requestAudioFocus(change,
                        AudioManager.STREAM_MUSIC,
                        AudioManager.AUDIOFOCUS_GAIN);
            }
            focusHeld = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        } catch (Exception ignored) {
        }
    }

    private void abandonAudioFocus() {
        if (audioManager == null || !focusHeld) return;
        try {
            if (Build.VERSION.SDK_INT >= 26 && focusRequest != null)
                audioManager.abandonAudioFocusRequest(focusRequest);
            else
                audioManager.abandonAudioFocus(null);
        } catch (Exception ignored) {
        }
        focusHeld = false;
    }

    /**
     * Play a file/result immediately, prepareAsync so the UI
     * never blocks. Generation token: a stale prepare never
     * starts after Stop / navigation / a newer play. Completion
     * and error both release the player and audio focus.
     */
    private void playPreview(Uri uri, final double fromSec) {
        cancelPendingLive();
        if (live != null) stopLive();
        releasePlayer();
        if (uri == null) { toast(T("ជ្រើសឯកសារសិន")); return; }
        final int gen = playerGeneration.incrementAndGet();
        try {
            requestAudioFocus();
            final MediaPlayer mp = new MediaPlayer();
            player = mp;
            mp.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build());
            mp.setDataSource(this, uri);
            mp.setOnCompletionListener(
                    new MediaPlayer.OnCompletionListener() {
                @Override public void onCompletion(MediaPlayer m) {
                    if (gen == playerGeneration.get()) releasePlayer();
                }
            });
            mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override public boolean onError(MediaPlayer m,
                        int what, int extra) {
                    if (gen == playerGeneration.get()) {
                        releasePlayer();
                        if (!isFinishing() && !isDestroyed()) {
                            toast(T("ចាក់មិនបានទេ"));
                        }
                    }
                    return true;
                }
            });
            mp.setOnPreparedListener(
                    new MediaPlayer.OnPreparedListener() {
                @Override public void onPrepared(MediaPlayer m) {
                    if (gen != playerGeneration.get()
                            || isFinishing() || isDestroyed()) {
                        try { m.release(); } catch (Exception ignored) { }
                        return;
                    }
                    try {
                        if (fromSec > 0) {
                            m.seekTo((int) (fromSec * 1000));
                        }
                        m.start();
                    } catch (Exception e) {
                        releasePlayer();
                    }
                }
            });
            mp.prepareAsync();
        } catch (Exception e) {
            toast(T("ចាក់មិនបានទេ៖ ") + e.getMessage());
            releasePlayer();
        }
    }

    private View previewRow(final int slot, final double fromSec) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.addView(smallBtn(T("ចាក់សាក"), T("ចាក់សាក"), new View.OnClickListener() {
            @Override public void onClick(View v) { playPreview(fileAt(slot), fromSec); }
        }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(smallBtn(T("|| ឈប់"), T("ឈប់ចាក់"), new View.OnClickListener() {
            @Override public void onClick(View v) { stopPlayer(); }
        }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return row;
    }

    /** Preview applies the same measured-peak normalize as export
     *  when the toggle is on (default off everywhere). */
    private void wireNormalize(CheckBox normalize,
                               final LiveDsp.Params lp) {
        lp.normalizeOn = normalize.isChecked();
        normalize.setOnCheckedChangeListener(
                new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(
                    android.widget.CompoundButton b, boolean checked) {
                lp.normalizeOn = checked;
            }
        });
    }

    private String liveKeyFor(int[] slots) {
        StringBuilder kb = new StringBuilder();
        for (int sl : slots)
            kb.append(sl).append('=').append(fileAt(sl)).append(';');
        return kb.toString();
    }

    /**
     * Live preview row: Play/Pause + Stop + A/B effect toggle +
     * seek. Controls write into params via sync (polled while the
     * preview exists), so changes are heard immediately during
     * playback, position never resets. If a preview for the same
     * files already exists (picker/ad/navigation return), it is
     * adopted with its position instead of reloading.
     */
    private View liveRow(final int[] slots, final LiveDsp.Params params,
                         final Runnable sync) {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        String key = liveKeyFor(slots);
        boolean adopted = false;
        if (live != null && key.equals(liveKey)) {
            live.setParams(params);
            liveParams = params;
            liveSync = sync;
            adopted = true;
        } else if (live != null) {
            stopLive(); // different files/tool: release old preview
        }
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        final Button playBtn = smallBtn(T("ចាក់សាក"), T("ចាក់សាក"),
                new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (live != null && live.isPlaying()
                        && params == liveParams) {
                    live.pause(); return;
                }
                startLive(slots, params, sync, -1);
            }
        });
        row.addView(playBtn, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(smallBtn(T("|| ឈប់"), T("ឈប់ចាក់"),
                new View.OnClickListener() {
            @Override public void onClick(View v) {
                stopLive();
                savedLivePosSec = -1;
            }
        }), new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final CheckBox ab = toggle(T("បើក Effect (A/B)"), !params.bypass);
        ab.setOnCheckedChangeListener(
                new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(
                    android.widget.CompoundButton b, boolean checked) {
                params.bypass = !checked;
            }
        });
        row.addView(ab, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        wrap.addView(row);
        final SeekBar seek = new SeekBar(this);
        seek.setMax(1000);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int pr,
                                                  boolean fromUser) {
                if (fromUser && live != null && params == liveParams)
                    live.seekSec(live.durationSec() * pr / 1000.0);
            }
            @Override public void onStartTrackingTouch(SeekBar sb) { }
            @Override public void onStopTrackingTouch(SeekBar sb) { }
        });
        wrap.addView(seek);
        LinearLayout posRow = new LinearLayout(this);
        posRow.setOrientation(LinearLayout.HORIZONTAL);
        final TextView pos = mutedLabel("0:00 / 0:00");
        posRow.addView(pos, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        // Short cap label: preview plays at most the first 8:00
        // (less per track when several tracks are loaded).
        posRow.addView(mutedLabel("Preview max 8:00"));
        wrap.addView(posRow);
        liveSeek = seek; livePos = pos;
        if (adopted) startLivePolling();
        return wrap;
    }

    private void startLivePolling() {
        liveHandler.removeCallbacksAndMessages(null);
        liveHandler.post(new Runnable() {
            @Override public void run() {
                LivePreview cur = live;
                if (cur == null || cur.isDisposed()) return;
                if (liveSync != null) liveSync.run();
                cur.maybeRemeasure();
                if (liveSeek != null && livePos != null) {
                    double d = cur.durationSec(), at = cur.positionSec();
                    if (d > 0) liveSeek.setProgress((int) (1000 * at / d));
                    livePos.setText(fmtSec(at) + " / " + fmtSec(d));
                }
                // Poll only while playing: paused/ended previews
                // do not spin the UI thread forever. Play paths
                // restart polling and re-sync settings first.
                if (cur.isPlaying()) {
                    liveHandler.postDelayed(this, 50);
                }
            }
        });
    }

    /** Per-track preview decode cap: 8:00 for one track, less when
     *  several tracks share the preview memory budget. */
    private double previewCapSec(int trackCount) {
        return Math.min(LivePreview.MAX_MINUTES * 60,
                720.0 / Math.max(1, trackCount));
    }

    /**
     * Reload the preview in a new format (Convert target changed,
     * Multi mute changed the best format), preserving position.
     * If it was paused, just release it: the next Play loads the
     * new format at the saved position.
     */
    private void reloadLive(int[] slots, LiveDsp.Params params,
                            Runnable sync) {
        if (live == null || liveParams != params) return;
        double pos = live.positionSec();
        boolean wasPlaying = live.isPlaying();
        stopLive();
        if (wasPlaying) {
            savedLivePosSec = -1;
            startLive(slots, params, sync, pos);
        }
    }

    private void startLive(final int[] slots, final LiveDsp.Params params,
                           final Runnable sync, final double fromSec) {
        boolean any = false;
        for (int sl : slots) if (fileAt(sl) != null) any = true;
        if (!any) { toast(T("ជ្រើសឯកសារសិន")); return; }
        final String key = liveKeyFor(slots);
        if (live != null && params == liveParams && key.equals(liveKey)) {
            liveSync = sync;
            if (sync != null) sync.run();
            if (fromSec >= 0) live.seekSec(fromSec);
            live.play();
            startLivePolling();
            return;
        }
        if (key.equals(liveLoadingKey)) return; // double tap: one load
        if (sync != null) sync.run();
        final int gen = ++liveGeneration;
        liveLoadingKey = key;
        final String opAtStart = currentOp;
        final double capSec = previewCapSec(slots.length);
        safeHeavy(new Runnable() {
            @Override public void run() {
                try {
                    if (live != null && key.equals(liveKey)) {
                        runOnUiThread(new Runnable() {
                            @Override public void run() {
                                if (gen == liveGeneration)
                                    liveLoadingKey = null;
                                if (live != null) {
                                    live.setParams(params);
                                    liveParams = params;
                                    liveSync = sync;
                                    if (sync != null) sync.run();
                                    live.play();
                                    startLivePolling();
                                }
                            }
                        });
                        return;
                    }
                    java.util.List<AudioEngine.Pcm> pcms =
                            new java.util.ArrayList<AudioEngine.Pcm>();
                    java.util.List<Integer> slotList =
                            new java.util.ArrayList<Integer>();
                    for (int sl : slots) {
                        Uri u = fileAt(sl);
                        if (u == null) continue;
                        // Cap applied during decode: the rest of a
                        // long file is never decoded for preview.
                        pcms.add(AudioEngine.decodeLimited(
                                MainActivity.this, u, capSec));
                        slotList.add(sl);
                    }
                    final AudioEngine.Pcm[] arr =
                            pcms.toArray(new AudioEngine.Pcm[0]);
                    final int[] slotArr = new int[slotList.size()];
                    for (int i = 0; i < slotArr.length; i++)
                        slotArr[i] = slotList.get(i);
                    finishLiveLoad(gen, key, opAtStart, arr, slotArr,
                            params, sync, fromSec);
                } catch (final Throwable t) {
                    liveLoadFailed(gen, t);
                }
            }
        });
    }

    /** Start preview from already-decoded PCM (Auto: single decode). */
    private void startLiveWithPcm(final int[] slots,
            final AudioEngine.Pcm[] arr, final int[] slotArr,
            final LiveDsp.Params params, final Runnable sync,
            final double fromSec) {
        final String key = liveKeyFor(slots);
        if (live != null && key.equals(liveKey)) {
            live.setParams(params);
            liveParams = params;
            liveSync = sync;
            if (sync != null) sync.run();
            if (fromSec >= 0) live.seekSec(fromSec);
            live.play();
            startLivePolling();
            return;
        }
        if (key.equals(liveLoadingKey)) return;
        if (sync != null) sync.run();
        final int gen = ++liveGeneration;
        liveLoadingKey = key;
        final String opAtStart = currentOp;
        safeHeavy(new Runnable() {
            @Override public void run() {
                try {
                    finishLiveLoad(gen, key, opAtStart, arr, slotArr,
                            params, sync, fromSec);
                } catch (final Throwable t) {
                    liveLoadFailed(gen, t);
                }
            }
        });
    }

    /** Background part of preview load: build player, measure the
     *  mastering plan excerpt, then hand over on the UI thread if
     *  this load is still the current one. */
    private void finishLiveLoad(final int gen, final String key,
            final String opAtStart, AudioEngine.Pcm[] arr, int[] slotArr,
            final LiveDsp.Params params, final Runnable sync,
            final double fromSec) {
        final LivePreview preview =
                new LivePreview(this, arr, slotArr, params);
        preview.setListener(new LivePreview.Listener() {
            @Override public void onError(final String message) {
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (live == preview)
                            toast(T("ចាក់មិនបានទេ៖ ") + message);
                    }
                });
            }
        });
        if (params.masterOn) applyExcerptMasterPlan(arr[0], params);
        runOnUiThread(new Runnable() {
            @Override public void run() {
                if (gen == liveGeneration) liveLoadingKey = null;
                if (gen != liveGeneration || isFinishing() || isDestroyed()
                        || (opAtStart != null
                                && !opAtStart.equals(currentOp))) {
                    preview.stop(); // stale: never start playing
                    return;
                }
                if (live != null && live != preview) live.stop();
                releasePlayer();
                live = preview;
                liveParams = params;
                liveSync = sync;
                liveKey = key;
                if (sync != null) sync.run();
                if (fromSec >= 0) live.seekSec(fromSec);
                else if (key.equals(savedLiveKey) && savedLivePosSec > 0)
                    live.seekSec(savedLivePosSec);
                else if (params.loopStartSec >= 0 && !params.bypass)
                    live.seekSec(params.loopStartSec);
                live.play();
                startLivePolling();
                if (params.masterOn) scheduleMasterPlan(params);
            }
        });
    }

    private void liveLoadFailed(final int gen, final Throwable t) {
        runOnUiThread(new Runnable() {
            @Override public void run() {
                if (gen != liveGeneration) return;
                liveLoadingKey = null;
                if (!isFinishing() && !isDestroyed())
                    toast(T("ចាក់មិនបានទេ៖ ") + t.getMessage());
            }
        });
    }

    // ---- Sound Mastering measured plan (preview = export) ----
    private String masterSig(LiveDsp.Params p) {
        return String.format(Locale.US,
                "%.1f/%.1f/%.2f/%.1f/%.2f/%.2f",
                p.masterBassDb, p.masterTrebDb, p.masterWidth,
                p.masterCeilingDb, p.masterComp, p.masterDeEss);
    }

    /** Fast plan from a middle excerpt so playback starts at the
     *  right level immediately; the full plan refines it after. */
    private void applyExcerptMasterPlan(AudioEngine.Pcm pcm,
                                        LiveDsp.Params p) {
        try {
            AudioEngine.Pcm excerpt = pcm;
            double dur = pcm.durationSec();
            if (dur > 12) {
                double start = (dur - 12) / 2;
                excerpt = AudioEngine.trim(pcm, start, start + 12);
            }
            AudioEngine.MasterPlan plan = AudioEngine.masteringPlan(
                    excerpt, p.masterBassDb, p.masterTrebDb, p.masterWidth,
                    p.masterTargetDb, p.masterCeilingDb,
                    p.masterComp, p.masterDeEss);
            masterPlanGain = plan.gainDb;
            masterPlanCorrection = plan.correctionDb;
            masterPlanTarget = p.masterTargetDb;
            masterPlanSig = masterSig(p) + ":excerpt";
            p.masterGainDb = plan.gainDb;
            p.masterCorrectionDb = plan.correctionDb;
        } catch (Throwable ignored) {
        }
    }

    /** Debounced full-file plan after settings settle. */
    private void scheduleMasterPlan(final LiveDsp.Params p) {
        if (live == null || liveParams != p || !p.masterOn) return;
        final String sig = masterSig(p);
        if (sig.equals(masterPlanSig) || sig.equals(masterPendingSig))
            return;
        masterPendingSig = sig;
        final AudioEngine.Pcm pcm = live.trackPcm(0);
        final double bass = p.masterBassDb, treb = p.masterTrebDb;
        final double width = p.masterWidth, ceil = p.masterCeilingDb;
        final double comp = p.masterComp, deEss = p.masterDeEss;
        final double target = p.masterTargetDb;
        final int gen = ++masterPlanGen;
        if (masterPlanRunnable != null)
            liveHandler.removeCallbacks(masterPlanRunnable);
        masterPlanRunnable = new Runnable() {
            @Override public void run() {
                safeHeavy(new Runnable() {
                    @Override public void run() {
                        try {
                            final AudioEngine.MasterPlan plan =
                                    AudioEngine.masteringPlan(pcm, bass,
                                            treb, width, target, ceil,
                                            comp, deEss);
                            runOnUiThread(new Runnable() {
                                @Override public void run() {
                                    if (gen != masterPlanGen
                                            || liveParams != p) return;
                                    masterPlanGain = plan.gainDb;
                                    masterPlanCorrection =
                                            plan.correctionDb;
                                    masterPlanTarget = target;
                                    masterPlanSig = sig;
                                    masterPendingSig = "";
                                    p.masterGainDb = plan.gainDb
                                            + (p.masterTargetDb - target);
                                    p.masterCorrectionDb =
                                            plan.correctionDb;
                                }
                            });
                        } catch (Throwable ignored) {
                        }
                    }
                });
            }
        };
        liveHandler.postDelayed(masterPlanRunnable, 500);
    }


    private ProgressDialog showProgress(String msg) {
        // User request v1.16: never show a working panel.
        return null;
    }

    private void dismissProgress(ProgressDialog pd) {
        if (pd != null) {
            try { pd.dismiss(); } catch (Exception ignored) { }
        }
    }

    // ------------------------------------------------------------------
    // Outputs tab
    // ------------------------------------------------------------------
    private ScrollView buildOutputsView() {
        ScrollView sv = new ScrollView(this);
        outputsList = new LinearLayout(this);
        outputsList.setOrientation(LinearLayout.VERTICAL);
        outputsList.setPadding(dp(16), dp(8), dp(16), dp(16));
        sv.addView(outputsList);
        return sv;
    }

    /** List outputs off the UI thread; temp/partial files are
     *  never listed. Generation token drops stale refreshes. */
    private void refreshOutputs() {
        final int gen = outputsGeneration.incrementAndGet();
        safeIo(new Runnable() {
            @Override public void run() {
                File[] all = outputsDir().listFiles();
                final List<File> fileList = new ArrayList<File>();
                final List<long[]> meta = new ArrayList<long[]>();
                if (all != null) {
                    for (File f : all) {
                        if (f.isFile() && !FileLogic
                                .isTempFile(f.getName())) {
                            fileList.add(f);
                        }
                    }
                }
                Collections.sort(fileList, new Comparator<File>() {
                    @Override public int compare(File a, File b) {
                        return Long.compare(b.lastModified(),
                                a.lastModified());
                    }
                });
                for (File f : fileList) {
                    meta.add(new long[]{f.length(), f.lastModified()});
                    // Backfill: every existing output must also
                    // live in public Music/Movies/Download.
                    if (prefs().getString("ms_uri_" + f.getName(),
                            null) == null) {
                        copyToMediaStore(f);
                    }
                }
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (gen != outputsGeneration.get()
                                || isFinishing() || isDestroyed()) return;
                        buildOutputsRows(fileList, meta);
                    }
                });
            }
        });
    }

    private void buildOutputsRows(List<File> fileList,
            List<long[]> meta) {
        outputsList.removeAllViews();
        outputsList.addView(sectionTitle(Strings.isEnglish()
                ? "Outputs" : T("Outputs  •  ឯកសារដែលបង្កើតហើយ")));
        // Short honest label where outputs are listed.
        outputsList.addView(mutedLabel(
                "Music / Movies / Download \u00B7 AudioEditor"));
        if (fileList.isEmpty()) {
            outputsList.addView(mutedLabel(T("មិនទាន់មានឯកសារទេ។ ទៅ Create ហើយបង្កើតមួយសិន។")));
            return;
        }
        File[] filesArr = fileList.toArray(new File[0]);
        SimpleDateFormat fmt = new SimpleDateFormat("dd/MM/yyyy HH:mm",
                Strings.locale(Strings.lang));
        for (int fi = 0; fi < filesArr.length; fi++) {
            final File f = filesArr[fi];
            final long[] m = meta.get(fi);
            // Vertical row: file info full width, buttons below
            // at equal width so long languages never squeeze.
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(dp(12), dp(10), dp(12), dp(10));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(PANEL);
            bg.setCornerRadius(dp(14));
            row.setBackground(bg);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, dp(4), 0, dp(4));
            row.setLayoutParams(lp);
            TextView info = new TextView(this);
            info.setText(f.getName() + "\n" + (m[0] / 1024) + " KB • "
                    + fmt.format(new Date(m[1])));
            info.setTextColor(Color.WHITE);
            info.setTextSize(13);
            row.addView(info);
            LinearLayout btns = new LinearLayout(this);
            btns.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            btns.addView(smallBtn(T("ចាក់"), T("ចាក់ ") + f.getName(), new View.OnClickListener() {
                @Override public void onClick(View v) { playFile(f); }
            }), blp);
            btns.addView(smallBtn(T("ចែករំលែក"), T("ចែករំលែក ") + f.getName(), new View.OnClickListener() {
                @Override public void onClick(View v) { shareFile(f); }
            }), new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            btns.addView(smallBtn(T("រក្សាទុកទៅ..."), T("រក្សាទុកទៅ..."),
                    new View.OnClickListener() {
                @Override public void onClick(View v) { saveAsFile(f); }
            }), new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            btns.addView(smallBtn(T("លុប"), T("លុប ") + f.getName(), new View.OnClickListener() {
                @Override public void onClick(View v) { confirmDeleteOutput(f); }
            }), new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(btns);
            outputsList.addView(row);
        }
    }

    /** Delete an output only after confirmation; the
     *  Music/Movies MediaStore copy is deleted too (no ghost). */
    private void confirmDeleteOutput(final File f) {
        new AlertDialog.Builder(this)
                .setTitle(T("លុប"))
                .setMessage(f.getName() + "\n"
                        + T("លុបឯកសារនេះមែនទេ? ច្បាប់ចម្លងក្នុង Music/Movies ក៏ត្រូវលុបដែរ។"))
                .setPositiveButton(T("លុប"),
                        new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(
                            android.content.DialogInterface d, int w) {
                        if (recording && recFile != null
                                && f.getName().equals(
                                        FileLogic.recordingFinalName(
                                                recFile.getName()))) {
                            toast(T("កំពុងថតហើយ"));
                            return;
                        }
                        // Both copies deleted off the UI thread.
                        safeIo(new Runnable() {
                            @Override public void run() {
                                boolean copyGone =
                                        deleteMediaStoreCopy(f);
                                boolean fileGone = !f.exists()
                                        || f.delete();
                                final boolean cg = copyGone;
                                final boolean fg = fileGone;
                                runOnUiThread(new Runnable() {
                                    @Override public void run() {
                                        if (fg && cg) toast(T("លុបហើយ"));
                                        else if (fg) {
                                            toast(T("លុបហើយ តែច្បាប់ចម្លងក្នុង Music/Movies លុបមិនបានទេ"));
                                        } else toast(T("លុបមិនបានទេ"));
                                        refreshOutputs();
                                    }
                                });
                            }
                        });
                    }
                })
                .setNegativeButton(T("បោះបង់"), null)
                .show();
    }

    /**
     * Delete our MediaStore copy of f (Music/AudioEditor or
     * Movies/AudioEditor). Uses the Uri stored at copy time,
     * else queries by display name inside our folder only.
     * True when no copy remains (or none existed).
     */
    private boolean deleteMediaStoreCopy(File f) {
        boolean ok = true;
        String stored = prefs().getString("ms_uri_" + f.getName(), null);
        if (stored != null) {
            try {
                getContentResolver().delete(Uri.parse(stored), null, null);
            } catch (Exception e) {
                ok = false;
            }
            prefs().edit().remove("ms_uri_" + f.getName()).apply();
            if (ok) return true;
        }
        Uri[] collections = Build.VERSION.SDK_INT >= 29
                ? new Uri[]{
                        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                        MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                        MediaStore.Downloads.EXTERNAL_CONTENT_URI}
                : new Uri[]{
                        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                        MediaStore.Video.Media.EXTERNAL_CONTENT_URI};
        for (Uri collection : collections) {
            Cursor c = null;
            try {
                String[] proj = new String[]{MediaStore.MediaColumns._ID};
                String sel;
                String[] args;
                if (Build.VERSION.SDK_INT >= 29) {
                    sel = MediaStore.MediaColumns.DISPLAY_NAME + "=? AND "
                            + MediaStore.MediaColumns.RELATIVE_PATH
                            + " LIKE ?";
                    args = new String[]{f.getName(), "%AudioEditor%"};
                } else {
                    sel = MediaStore.MediaColumns.DISPLAY_NAME + "=? AND "
                            + MediaStore.MediaColumns.DATA + " LIKE ?";
                    args = new String[]{f.getName(), "%AudioEditor%"};
                }
                c = getContentResolver().query(collection, proj, sel, args, null);
                if (c != null) {
                    while (c.moveToNext()) {
                        Uri uri = Uri.withAppendedPath(collection,
                                String.valueOf(c.getLong(0)));
                        try {
                            getContentResolver().delete(uri, null, null);
                        } catch (Exception e) {
                            ok = false;
                        }
                    }
                }
            } catch (Exception e) {
                ok = false;
            } finally {
                if (c != null) c.close();
            }
        }
        return ok;
    }

    private void playFile(File f) {
        Intent i = new Intent(Intent.ACTION_VIEW);
        String type = mimeFor(f);
        Uri uri = SimpleFileProvider.uriFor(f);
        i.setDataAndType(uri, type);
        i.setClipData(ClipData.newUri(getContentResolver(),
                f.getName(), uri));
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { startActivity(i); } catch (Exception e) { toast(T("គ្មានកម្មវិធីចាក់ឯកសារនេះទេ")); }
    }

    private String mimeFor(File f) {
        return FileLogic.mimeForName(f.getName());
    }

    /** SAF save-as: copy survives uninstall, user picks place. */
    private void saveAsFile(File f) {
        pendingSaveAs = f;
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType(mimeFor(f));
        i.putExtra(Intent.EXTRA_TITLE, f.getName());
        i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            startActivityForResult(i, REQ_SAVE_AS);
        } catch (Exception e) {
            pendingSaveAs = null;
            toast(T("រក្សាទុកទៅឯកសារមិនបានទេ"));
        }
    }

    private void shareFile(File f) {
        if (f == null || !f.exists()) {
            toast(T("ចែករំលែកមិនបានទេ"));
            return;
        }
        Uri uri = SimpleFileProvider.uriFor(f);
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType(mimeFor(f));
        i.putExtra(Intent.EXTRA_STREAM, uri);
        // ClipData carries the grant to the chooser target.
        i.setClipData(ClipData.newUri(getContentResolver(),
                f.getName(), uri));
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { startActivity(Intent.createChooser(i, T("ចែករំលែក"))); }
        catch (Exception e) { toast(T("ចែករំលែកមិនបានទេ")); }
    }


    // ------------------------------------------------------------------
    // Account gate (v1.7): create account before entering the app.
    // Account kept locally (salted SHA-256 hash) and visible in Settings.
    // ------------------------------------------------------------------
    private void showAuthScreen(final boolean loginMode) {
        leaveMicTools(null);
        stopPlayer();
        setShellVisible(false);
        currentOp = loginMode ? "auth_login" : "auth_create";
        if (toolView != null) { content.removeView(toolView); toolView = null; }
        createView.setVisibility(View.GONE);
        outputsView.setVisibility(View.GONE);
        final SharedPreferences pf = prefs();
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(NAVY);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(20), dp(28), dp(20), dp(24));
        sv.addView(col);

        LinearLayout logoRow = new LinearLayout(this);
        logoRow.setOrientation(LinearLayout.VERTICAL);
        logoRow.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView logo = iconBubble("AE", CYAN, 0xFF06222E);
        logo.setTextSize(26);
        logo.setLayoutParams(new LinearLayout.LayoutParams(dp(76), dp(76)));
        logoRow.addView(logo);
        TextView appName = new TextView(this);
        appName.setText("Audio Editor");
        appName.setTextColor(Color.WHITE);
        appName.setTextSize(30);
        appName.setTypeface(Typeface.DEFAULT_BOLD);
        appName.setGravity(Gravity.CENTER);
        appName.setPadding(0, dp(10), 0, 0);
        logoRow.addView(appName);
        TextView welcome = mutedLabel(T("សូមស្វាគមន៍មកកាន់ Audio Editor"));
        welcome.setGravity(Gravity.CENTER);
        logoRow.addView(welcome);
        col.addView(logoRow);

        LinearLayout form = card(loginMode ? T("ចូលគណនី") : T("បង្កើតគណនី"));
        final EditText nameField;
        if (!loginMode) {
            form.addView(label(T("ឈ្មោះ")));
            nameField = textField(T("ដាក់ឈ្មោះរបស់អ្នក"));
            form.addView(nameField);
        } else {
            nameField = null;
        }
        form.addView(label(T("អ៊ីមែល (Email)")));
        final EditText email = textField(T("បញ្ចូលអ៊ីមែល"));
        email.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        if (loginMode) email.setText(pf.getString("acct_email", ""));
        form.addView(email);
        form.addView(label(T("ពាក្យសម្ងាត់ (Password)")));
        final EditText pass = passwordField(T("បញ្ចូលពាក្យសម្ងាត់"));
        form.addView(passwordRow(pass));
        final EditText confirm;
        final EditText recQ;
        final EditText recA;
        if (!loginMode) {
            form.addView(label(T("បញ្ជាក់ពាក្យសម្ងាត់ម្តងទៀត")));
            confirm = passwordField(T("បញ្ជាក់ពាក្យសម្ងាត់ម្តងទៀត"));
            form.addView(passwordRow(confirm));
            form.addView(label(T("សំណួរស្តារគណនី (មិនចាំបាច់)")));
            recQ = textField(T("សំណួរស្តារ"));
            form.addView(recQ);
            recA = passwordField(T("ចម្លើយស្តារគណនី"));
            form.addView(passwordRow(recA));
        } else {
            confirm = null;
            recQ = null;
            recA = null;
        }
        form.addView(saveButton(loginMode ? T("ចូលគណនី (Log in)") : T("បង្កើតគណនី"),
                new View.OnClickListener() {
            @Override public void onClick(View v) {
                busy(loginMode ? T("ចូលគណនី") : T("បង្កើតគណនី"));
                String em = email.getText().toString().trim();
                String pw = pass.getText().toString();
                if (loginMode) {
                    if (loginLocked()) return;
                    final boolean localOk = hasAccount()
                            && accountIntegrityOk()
                            && em.equalsIgnoreCase(
                                    pf.getString("acct_email", ""))
                            && Account.verify(pw,
                                    pf.getString("acct_salt", ""),
                                    pf.getString("acct_hash", ""));
                    if (!hasInternet()) {
                        // Offline: cached/local login only.
                        if (!localOk) {
                            loginFailed();
                            toast(T("អ៊ីមែល ឬពាក្យសម្ងាត់មិនត្រឹមត្រូវទេ។"));
                            return;
                        }
                        loginSucceeded();
                        migratePasswordHash(pw);
                        pf.edit().putBoolean("acct_logged_in", true)
                                .apply();
                        toast(T("បានចូលគណនីហើយ"));
                        updateProBadge();
                        goHome();
                        return;
                    }
                    // Server account first (any phone), local
                    // record as fallback if the server rejects
                    // but this phone's account matches.
                    ServerAuth.login(em, pw, new ServerAuth.Done() {
                        @Override public void run(boolean ok,
                                                  String error) {
                            if (ok) {
                                stampServerLocal(
                                        pf.getString("acct_name", ""),
                                        em, pw);
                                toast(T("បានចូលគណនីហើយ"));
                                updateProBadge();
                                goHome();
                                promptEmailVerification(true, false);
                            } else if (localOk) {
                                loginSucceeded();
                                migratePasswordHash(pw);
                                pf.edit().putBoolean(
                                        "acct_logged_in", true).apply();
                                toast(T("បានចូលគណនីហើយ"));
                                updateProBadge();
                                goHome();
                                maybePromptServerMigration();
                            } else {
                                loginFailed();
                                toast(T("អ៊ីមែល ឬពាក្យសម្ងាត់មិនត្រឹមត្រូវទេ។"));
                            }
                        }
                    });
                    return;
                }
                if (hasAccount()) {
                    toast(T("គណនីមានរួចហើយ សូមចូលគណនី។"));
                    showAuthScreen(true);
                    return;
                }
                String name = nameField.getText().toString().trim();
                if (name.isEmpty()) { toast(T("សូមបញ្ចូលឈ្មោះសិន។")); return; }
                if (!Account.isValidEmail(em)) {
                    toast(T("អ៊ីមែលមិនត្រឹមត្រូវទេ សូមពិនិត្យម្តងទៀត។")); return;
                }
                if (!Account.isValidPassword(pw)) {
                    toast(T("ពាក្យសម្ងាត់ត្រូវមានយ៉ាងតិច ៨ តួអក្សរ។")); return;
                }
                if (!pw.equals(confirm.getText().toString())) {
                    toast(T("ពាក្យសម្ងាត់ទាំងពីរមិនដូចគ្នាទេ។")); return;
                }
                String q = recQ.getText().toString().trim();
                String a = normAnswer(recA.getText().toString());
                if (q.isEmpty() != a.isEmpty()) {
                    toast(T("សូមបំពេញសំណួរ និងចម្លើយទាំងពីរ ឬទុកទទេទាំងពីរ"));
                    return;
                }
                final String qF = q;
                final String aF = a;
                final Runnable localRegister = new Runnable() {
                    @Override public void run() {
                        String salt = Account.newSalt();
                        String hash = Account.hashPassword(pw, salt);
                        String qSalt = qF.isEmpty() ? ""
                                : Account.newSalt();
                        String qHash = qF.isEmpty() ? ""
                                : Account.hashPassword(aF, qSalt);
                        stampAccount(pf.edit()
                                .putString("acct_name", name)
                                .putString("acct_email", em)
                                .putString("acct_salt", salt)
                                .putString("acct_hash", hash)
                                .putString("acct_q", qF)
                                .putString("acct_q_salt", qSalt)
                                .putString("acct_q_hash", qHash)
                                .putLong("acct_created_ms",
                                        System.currentTimeMillis())
                                .putBoolean("acct_logged_in", true),
                                name, em, salt, hash, qF, qSalt, qHash)
                                .apply();
                        loginSucceeded();
                        toast(T("បានបង្កើតគណនីហើយ សូមស្វាគមន៍!"));
                        goHome();
                    }
                };
                if (!hasInternet()) {
                    // Offline: local now, server migration later.
                    localRegister.run();
                    return;
                }
                ServerAuth.register(em, pw, new ServerAuth.Done() {
                    @Override public void run(boolean ok,
                                              String error) {
                        if (ok) {
                            stampServerLocal(name, em, pw);
                            prefs().edit().putLong("acct_created_ms",
                                    System.currentTimeMillis()).apply();
                            boolean sent = error == null
                                    || error.isEmpty();
                            if (sent) {
                                prefs().edit().putLong(
                                        "verify_sent_ms",
                                        System.currentTimeMillis())
                                        .apply();
                            }
                            toast(sent
                                    ? T("បានផ្ញើអ៊ីមែលផ្ទៀងផ្ទាត់ហើយ សូមបើកអ៊ីមែល ហើយចុចតំណផ្ទៀងផ្ទាត់")
                                    : T("ផ្ញើអ៊ីមែលផ្ទៀងផ្ទាត់មិនបានទេ សាកម្តងទៀត"));
                            goHome();
                            promptEmailVerification(true, sent);
                        } else if (error != null && error
                                .toLowerCase(java.util.Locale.US)
                                .contains("already")) {
                            toast(T("គណនីមានរួចហើយ សូមចូលគណនី។"));
                            showAuthScreen(true);
                        } else {
                            toast(T("គណនី Server មិនបានទេ សាកម្តងទៀត"));
                        }
                    }
                });
            }
        }));
        if (!hasAccount()) {
            form.addView(actionButton(
                    loginMode ? T("មិនទាន់មានគណនី? បង្កើតគណនី")
                              : T("មានគណនីរួចហើយ? ចូលគណនី"),
                    loginMode ? T("បើកផ្ទាំងបង្កើតគណនី") : T("បើកផ្ទាំងចូលគណនី"),
                    new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            showAuthScreen(!loginMode);
                        }
                    }));
        }
        form.addView(actionButton(
                T("ភាសា") + " : " + Strings.NATIVE[Strings.lang],
                T("បើកផ្ទាំងភាសា"), new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        langFromAuth = true;
                        showLanguageScreen();
                    }
                }));
        if (loginMode) {
            form.addView(actionButton(T("ភ្លេចពាក្យសម្ងាត់?"),
                    T("ភ្លេចពាក្យសម្ងាត់?"), new View.OnClickListener() {
                @Override public void onClick(View v) {
                    String em = email.getText().toString().trim();
                    if (hasInternet()
                            && Account.isValidEmail(em)) {
                        ServerAuth.resetPassword(em,
                                new ServerAuth.Done() {
                            @Override public void run(boolean ok,
                                                      String error) {
                                toast(ok
                                        ? T("ផ្ញើអ៊ីមែលកំណត់ពាក្យសម្ងាត់ថ្មីហើយ")
                                        : T("គណនី Server មិនបានទេ សាកម្តងទៀត"));
                            }
                        });
                    } else if (hasAccount()) {
                        showForgotPassword();
                    } else {
                        toast(T("អ៊ីមែលមិនត្រឹមត្រូវទេ សូមពិនិត្យម្តងទៀត។"));
                    }
                }
            }));
        }
        form.addView(mutedLabel(T("គណនី Server — ចូលបានគ្រប់ទូរស័ព្ទ")));
        col.addView(form);
        toolView = sv;
        content.addView(toolView);
        // Typed name/email/question survive rotation; passwords
        // are never snapshotted.
        restoreToolState(currentOp);
    }

    /**
     * Forgot password (local account, no server): answer the
     * recovery question if one was set, else reset the local
     * account with a clear warning. Existing users without a
     * question always have the reset path. Files stay; a PRO
     * subscription in Google Play keeps billing.
     */
    private void showForgotPassword() {
        final SharedPreferences pf = prefs();
        final String question = pf.getString("acct_q", "");
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(20), dp(10), dp(20), dp(6));
        final EditText answer;
        final EditText newPass;
        final EditText confirm;
        if (!question.trim().isEmpty()) {
            col.addView(mutedLabel(T("ឆ្លើយសំណួរស្តារ ដើម្បីដាក់ពាក្យសម្ងាត់ថ្មី")));
            col.addView(label(question));
            answer = passwordField(T("ចម្លើយស្តារគណនី"));
            col.addView(passwordRow(answer));
            col.addView(label(T("ពាក្យសម្ងាត់ថ្មី")));
            newPass = passwordField(T("ពាក្យសម្ងាត់ថ្មី"));
            col.addView(passwordRow(newPass));
            confirm = passwordField(T("បញ្ជាក់ពាក្យសម្ងាត់ម្តងទៀត"));
            col.addView(passwordRow(confirm));
        } else {
            col.addView(mutedLabel(
                    T("គណនីនេះគ្មានសំណួរស្តារទេ។ កំណត់គណនីឡើងវិញដើម្បីចាប់ផ្តើមថ្មី។")));
            answer = null;
            newPass = null;
            confirm = null;
        }
        col.addView(mutedLabel(T("គណនីក្នុងទូរស័ព្ទនឹងត្រូវលុប។ ឯកសារនៅដដែល។ ការជាវ PRO ក្នុង Google Play នៅតែគិតលុយដដែល។")));
        ScrollView sv = new ScrollView(this);
        sv.addView(col);
        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle(T("ភ្លេចពាក្យសម្ងាត់?"))
                .setView(sv)
                .setNegativeButton(T("បោះបង់"), null);
        if (answer != null) {
            b.setPositiveButton(T("ប្តូរពាក្យសម្ងាត់"), null);
            b.setNeutralButton(T("កំណត់គណនីឡើងវិញ"), null);
        } else {
            b.setPositiveButton(T("កំណត់គណនីឡើងវិញ"), null);
        }
        final AlertDialog dialog = b.create();
        dialog.show();
        // Keep the dialog open on a wrong answer / bad password.
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (answer == null) {
                    dialog.dismiss();
                    resetLocalAccount();
                    return;
                }
                if (loginLocked()) return;
                String a = normAnswer(answer.getText().toString());
                boolean ok = accountIntegrityOk() && Account.verify(a,
                        pf.getString("acct_q_salt", ""),
                        pf.getString("acct_q_hash", ""));
                if (!ok) {
                    loginFailed();
                    toast(T("ចម្លើយមិនត្រឹមត្រូវទេ"));
                    return;
                }
                String pw = newPass.getText().toString();
                if (!Account.isValidPassword(pw)) {
                    toast(T("ពាក្យសម្ងាត់ត្រូវមានយ៉ាងតិច ៨ តួអក្សរ។"));
                    return;
                }
                if (!pw.equals(confirm.getText().toString())) {
                    toast(T("ពាក្យសម្ងាត់ទាំងពីរមិនដូចគ្នាទេ។"));
                    return;
                }
                String salt = Account.newSalt();
                String hash = Account.hashPassword(pw, salt);
                stampAccount(pf.edit()
                                .putString("acct_salt", salt)
                                .putString("acct_hash", hash)
                                .putBoolean("acct_logged_in", true),
                        pf.getString("acct_name", ""),
                        pf.getString("acct_email", ""), salt, hash)
                        .apply();
                loginSucceeded();
                dialog.dismiss();
                toast(T("បានប្តូរពាក្យសម្ងាត់ហើយ"));
                updateProBadge();
                goHome();
            }
        });
        if (answer != null) {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
                    .setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    dialog.dismiss();
                    resetLocalAccount();
                }
            });
        }
    }

    /** Delete the local account record + local PRO; files stay. */
    private void resetLocalAccount() {
        ServerAuth.signOut();
        prefs().edit()
                .remove("server_email").remove("server_linked")
                .putBoolean("server_logged_in", false)
                .remove("acct_name").remove("acct_email")
                .remove("acct_salt").remove("acct_hash")
                .remove("acct_hmac").remove("acct_q")
                .remove("acct_q_salt").remove("acct_q_hash")
                .remove("pro_until_ms").remove("pro_hmac")
                .remove("server_pro_email")
                .remove("server_pro_until_ms")
                .remove("server_pro_hmac")
                .remove("email_verified")
                .remove("email_verified_email")
                .remove("verify_prompt_ms")
                .remove("verify_sent_ms")
                .remove("pro_test_tag").remove("pro_sub_tag")
                .remove("acct_created_ms")
                .putBoolean("acct_logged_in", false)
                .apply();
        loginSucceeded();
        watchAdsWatched = 0;
        updateProBadge();
        toast(T("បានលុបគណនីហើយ"));
        showAuthScreen(false);
    }

    // ------------------------------------------------------------------
    // Settings screen (top-left hamburger): name, account, email,
    // password, watch ads. Account is local-only (PBKDF2 hash).
    // ------------------------------------------------------------------
    private EditText passwordField(String hint) {
        EditText e = textField(hint);
        e.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        return e;
    }

    /** Password field + show/hide eye button row. */
    private View passwordRow(final EditText field) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(field, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final Button eye = smallBtn(T("បង្ហាញ"), T("បង្ហាញពាក្យសម្ងាត់"), null);
        eye.setContentDescription(T("បង្ហាញពាក្យសម្ងាត់"));
        eye.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean hidden = (field.getInputType()
                        & InputType.TYPE_MASK_VARIATION)
                        == InputType.TYPE_TEXT_VARIATION_PASSWORD;
                busy(hidden ? T("បង្ហាញពាក្យសម្ងាត់") : T("លាក់ពាក្យសម្ងាត់"));
                eye.setText(hidden ? T("លាក់") : T("បង្ហាញ"));
                eye.setContentDescription(hidden
                        ? T("លាក់ពាក្យសម្ងាត់") : T("បង្ហាញពាក្យសម្ងាត់"));
                field.setInputType(InputType.TYPE_CLASS_TEXT | (hidden
                        ? InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                        : InputType.TYPE_TEXT_VARIATION_PASSWORD));
                field.setSelection(field.getText().length());
            }
        });
        row.addView(eye);
        return row;
    }

    private LinearLayout screenShell(String titleText) {
        return screenShell(titleText, null);
    }

    /** Screen shell; backAction null = back goes home. */
    private LinearLayout screenShell(String titleText,
                                     final Runnable backAction) {
        leaveMicTools(null);
        captureToolState();
        pausePlayer();
        busyViews.clear();
        if (toolView != null) { content.removeView(toolView); toolView = null; }
        createView.setVisibility(View.GONE);
        outputsView.setVisibility(View.GONE);
        navCreate.setTextColor(CYAN);
        navOutputs.setTextColor(0xFF8A93B8);
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(NAVY);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(16), dp(8), dp(16), dp(20));
        sv.addView(col);
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        Button backBtn = smallBtn(T("‹ ត្រឡប់"), T("ត្រឡប់ទៅទំព័រដើម"),
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        if (backAction != null) backAction.run();
                        else goHome();
                    }
                });
        backBtn.setContentDescription(T("ត្រឡប់ទៅទំព័រដើម"));
        head.addView(backBtn);
        TextView t = new TextView(this);
        t.setText(titleText);
        t.setTextColor(Color.WHITE);
        t.setTextSize(20);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(dp(8), 0, 0, 0);
        head.addView(t);
        col.addView(head);
        toolView = sv;
        content.addView(toolView);
        return col;
    }

    private void showSettingsScreen() {
        if (blockIfSaving()) return;
        currentOp = "settings";
        LinearLayout col = screenShell(T("ការកំណត់"));
        final SharedPreferences pf = prefs();
        String savedName = pf.getString("acct_name", "");
        String savedEmail = pf.getString("acct_email", "");
        boolean hasAccount = savedEmail.length() > 0;
        boolean loggedIn = isLoggedIn();

        // --- Profile header: avatar initial + editable name ---
        LinearLayout profile = card(T("គណនីរបស់ខ្ញុំ"));
        LinearLayout prow = new LinearLayout(this);
        prow.setOrientation(LinearLayout.HORIZONTAL);
        prow.setGravity(Gravity.CENTER_VERTICAL);
        TextView avatar = new TextView(this);
        String initial = savedName.trim().length() > 0
                ? savedName.trim().substring(0, 1).toUpperCase(Locale.US) : "L";
        avatar.setText(initial);
        avatar.setTextColor(0xFF06222E);
        avatar.setTextSize(26);
        avatar.setTypeface(Typeface.DEFAULT_BOLD);
        avatar.setGravity(Gravity.CENTER);
        GradientDrawable avBg = new GradientDrawable();
        avBg.setShape(GradientDrawable.OVAL);
        avBg.setColor(CYAN);
        avatar.setBackground(avBg);
        prow.addView(avatar, new LinearLayout.LayoutParams(dp(58), dp(58)));
        TextView status = new TextView(this);
        status.setText(loggedIn
                ? String.format(Locale.US, T("ចូលគណនីជា៖ %s"), savedEmail)
                : T("មិនទាន់ចូលគណនីទេ"));
        status.setTextColor(loggedIn ? 0xFF2EE6A8 : MUTED);
        status.setTextSize(14);
        status.setPadding(dp(12), 0, 0, 0);
        prow.addView(status, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        profile.addView(prow);
        if (hasAccount()) {
            long createdMs = pf.getLong("acct_created_ms", 0L);
            if (createdMs > 0) {
                String since = new SimpleDateFormat("dd/MM/yyyy",
                        Strings.locale(Strings.lang))
                        .format(new Date(createdMs));
                profile.addView(mutedLabel(String.format(Locale.US,
                        T("សមាជិកតាំងពី៖ %s"), since)));
            }
        }
        profile.addView(label(T("ឈ្មោះ")));
        final EditText nameField = textField(T("ដាក់ឈ្មោះរបស់អ្នក"));
        nameField.setText(savedName);
        profile.addView(nameField);
        profile.addView(actionButton(T("រក្សាទុកឈ្មោះ"), T("រក្សាទុកឈ្មោះ"),
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        String n = nameField.getText().toString().trim();
                        if (n.isEmpty()) { toast(T("សូមបញ្ចូលឈ្មោះសិន។")); return; }
                        stampAccount(pf.edit().putString("acct_name", n),
                                n, pf.getString("acct_email", ""),
                                pf.getString("acct_salt", ""),
                                pf.getString("acct_hash", "")).apply();
                        toast(T("បានរក្សាទុកឈ្មោះហើយ"));
                        showSettingsScreen();
                    }
                }));
        col.addView(profile);

        // --- Account: email + password (local only, hashed) ---
        LinearLayout acct = card(T("ពាក្យសម្ងាត់ (Password)"));
        // --- v1.24 email verification status + actions ---
        if (hasAccount) {
            boolean verified = knownEmailVerified();
            TextView verifyStatus = label(verified
                    ? T("អ៊ីមែលបានផ្ទៀងផ្ទាត់ហើយ")
                    : T("អ៊ីមែលមិនទាន់ផ្ទៀងផ្ទាត់ទេ"));
            verifyStatus.setTextColor(verified
                    ? 0xFF2EE6A8 : 0xFFFFC94D);
            verifyStatus.setContentDescription(verified
                    ? T("អ៊ីមែលបានផ្ទៀងផ្ទាត់ហើយ")
                    : T("អ៊ីមែលមិនទាន់ផ្ទៀងផ្ទាត់ទេ"));
            acct.addView(verifyStatus);
            if (!verified) {
                acct.addView(mutedLabel(T("អ៊ីមែលរបស់អ្នកមិនទាន់ផ្ទៀងផ្ទាត់ទេ។ PRO ពី Server នឹងបើកតែបន្ទាប់ពីផ្ទៀងផ្ទាត់អ៊ីមែល។ អ្នកនៅតែប្រើកម្មវិធីបានធម្មតា។")));
                Button resendBtn = actionButton(
                        T("ផ្ញើអ៊ីមែលផ្ទៀងផ្ទាត់ម្តងទៀត"),
                        T("ផ្ញើអ៊ីមែលផ្ទៀងផ្ទាត់ម្តងទៀត"),
                        new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        resendVerification();
                    }
                });
                resendBtn.setContentDescription(
                        T("ផ្ញើអ៊ីមែលផ្ទៀងផ្ទាត់ម្តងទៀត"));
                acct.addView(resendBtn);
                Button checkBtn = actionButton(
                        T("ពិនិត្យម្តងទៀត"),
                        T("ពិនិត្យម្តងទៀត"),
                        new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        checkVerificationAgain(true);
                    }
                });
                checkBtn.setContentDescription(
                        T("ពិនិត្យម្តងទៀត"));
                acct.addView(checkBtn);
            }
        }
        if (!hasAccount) {
            acct.addView(label(T("អ៊ីមែល (Email)")));
            final EditText email = textField(T("បញ្ចូលអ៊ីមែល"));
            email.setInputType(InputType.TYPE_CLASS_TEXT
                    | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
            acct.addView(email);
            acct.addView(label(T("ពាក្យសម្ងាត់ (Password)")));
            final EditText pass = passwordField(T("បញ្ចូលពាក្យសម្ងាត់"));
            acct.addView(passwordRow(pass));
            acct.addView(label(T("បញ្ជាក់ពាក្យសម្ងាត់ម្តងទៀត")));
            final EditText confirm = passwordField(T("បញ្ជាក់ពាក្យសម្ងាត់ម្តងទៀត"));
            acct.addView(passwordRow(confirm));
            acct.addView(label(T("សំណួរស្តារគណនី (មិនចាំបាច់)")));
            final EditText recQ = textField(T("សំណួរស្តារ"));
            acct.addView(recQ);
            final EditText recA = passwordField(T("ចម្លើយស្តារគណនី"));
            acct.addView(passwordRow(recA));
            acct.addView(saveButton(T("រក្សាទុកគណនី"), new View.OnClickListener() {
                @Override public void onClick(View v) {
                    busy(T("រក្សាទុកគណនី"));
                    String em = email.getText().toString().trim();
                    String pw = pass.getText().toString();
                    if (!Account.isValidEmail(em)) {
                        toast(T("អ៊ីមែលមិនត្រឹមត្រូវទេ សូមពិនិត្យម្តងទៀត។")); return;
                    }
                    if (!Account.isValidPassword(pw)) {
                        toast(T("ពាក្យសម្ងាត់ត្រូវមានយ៉ាងតិច ៨ តួអក្សរ។")); return;
                    }
                    if (!pw.equals(confirm.getText().toString())) {
                        toast(T("ពាក្យសម្ងាត់ទាំងពីរមិនដូចគ្នាទេ។")); return;
                    }
                    String q = recQ.getText().toString().trim();
                    String a = normAnswer(recA.getText().toString());
                    if (q.isEmpty() != a.isEmpty()) {
                        toast(T("សូមបំពេញសំណួរ និងចម្លើយទាំងពីរ ឬទុកទទេទាំងពីរ"));
                        return;
                    }
                    String salt = Account.newSalt();
                    String hash = Account.hashPassword(pw, salt);
                    String qSalt = q.isEmpty() ? "" : Account.newSalt();
                    String qHash = q.isEmpty() ? ""
                            : Account.hashPassword(a, qSalt);
                    String nm = pf.getString("acct_name", "");
                    stampAccount(pf.edit()
                            .putString("acct_email", em)
                            .putString("acct_salt", salt)
                            .putString("acct_hash", hash)
                            .putString("acct_q", q)
                            .putString("acct_q_salt", qSalt)
                            .putString("acct_q_hash", qHash)
                            .putLong("acct_created_ms", System.currentTimeMillis())
                            .putBoolean("acct_logged_in", true),
                            nm, em, salt, hash, q, qSalt, qHash)
                            .apply();
                    loginSucceeded();
                    toast(T("បានរក្សាទុកគណនីហើយ"));
                    showSettingsScreen();
                }
            }));
        } else if (!loggedIn) {
            acct.addView(label(T("អ៊ីមែល (Email)")));
            final EditText email = textField(T("បញ្ចូលអ៊ីមែល"));
            email.setInputType(InputType.TYPE_CLASS_TEXT
                    | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
            email.setText(savedEmail);
            acct.addView(email);
            acct.addView(label(T("ពាក្យសម្ងាត់ (Password)")));
            final EditText pass = passwordField(T("បញ្ចូលពាក្យសម្ងាត់"));
            acct.addView(passwordRow(pass));
            acct.addView(saveButton(T("ចូលគណនី (Log in)"), new View.OnClickListener() {
                @Override public void onClick(View v) {
                    busy(T("ចូលគណនី (Log in)"));
                    if (loginLocked()) return;
                    String em = email.getText().toString().trim();
                    String pw = pass.getText().toString();
                    boolean ok = accountIntegrityOk()
                            && em.equalsIgnoreCase(pf.getString("acct_email", ""))
                            && Account.verify(pw, pf.getString("acct_salt", ""),
                                    pf.getString("acct_hash", ""));
                    if (!ok) {
                        loginFailed();
                        toast(T("អ៊ីមែល ឬពាក្យសម្ងាត់មិនត្រឹមត្រូវទេ។")); return;
                    }
                    loginSucceeded();
                    migratePasswordHash(pw);
                    pf.edit().putBoolean("acct_logged_in", true).apply();
                    toast(T("បានចូលគណនីហើយ"));
                    updateProBadge();
                    showSettingsScreen();
                }
            }));
            acct.addView(actionButton(T("ភ្លេចពាក្យសម្ងាត់?"),
                    T("ភ្លេចពាក្យសម្ងាត់?"), new View.OnClickListener() {
                @Override public void onClick(View v) {
                    showForgotPassword();
                }
            }));
        } else {
            acct.addView(label(T("ប្តូរពាក្យសម្ងាត់")));
            final EditText oldPass = passwordField(T("ពាក្យសម្ងាត់ចាស់"));
            acct.addView(passwordRow(oldPass));
            final EditText newPass = passwordField(T("ពាក្យសម្ងាត់ថ្មី"));
            acct.addView(passwordRow(newPass));
            final EditText confirm = passwordField(T("បញ្ជាក់ពាក្យសម្ងាត់ម្តងទៀត"));
            acct.addView(passwordRow(confirm));
            acct.addView(actionButton(T("ប្តូរពាក្យសម្ងាត់"), T("ប្តូរពាក្យសម្ងាត់"),
                    new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            if (!Account.verify(oldPass.getText().toString(),
                                    pf.getString("acct_salt", ""),
                                    pf.getString("acct_hash", ""))) {
                                toast(T("ពាក្យសម្ងាត់ចាស់មិនត្រឹមត្រូវទេ។")); return;
                            }
                            String pw = newPass.getText().toString();
                            if (!Account.isValidPassword(pw)) {
                                toast(T("ពាក្យសម្ងាត់ត្រូវមានយ៉ាងតិច ៨ តួអក្សរ។")); return;
                            }
                            if (!pw.equals(confirm.getText().toString())) {
                                toast(T("ពាក្យសម្ងាត់ទាំងពីរមិនដូចគ្នាទេ។")); return;
                            }
                            String salt = Account.newSalt();
                            String hash = Account.hashPassword(pw, salt);
                            stampAccount(pf.edit()
                                    .putString("acct_salt", salt)
                                    .putString("acct_hash", hash),
                                    pf.getString("acct_name", ""),
                                    pf.getString("acct_email", ""), salt, hash)
                                    .apply();
                            toast(T("បានប្តូរពាក្យសម្ងាត់ហើយ"));
                            showSettingsScreen();
                        }
                    }));
            acct.addView(label(T("សំណួរស្តារគណនី (មិនចាំបាច់)")));
            final EditText recQ = textField(T("សំណួរស្តារ"));
            recQ.setText(pf.getString("acct_q", ""));
            acct.addView(recQ);
            final EditText recA = passwordField(T("ចម្លើយស្តារគណនី"));
            acct.addView(passwordRow(recA));
            acct.addView(actionButton(T("រក្សាទុកសំណួរស្តារ"),
                    T("រក្សាទុកសំណួរស្តារ"), new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            if (!Account.verify(oldPass.getText().toString(),
                                    pf.getString("acct_salt", ""),
                                    pf.getString("acct_hash", ""))) {
                                toast(T("ពាក្យសម្ងាត់ចាស់មិនត្រឹមត្រូវទេ។"));
                                return;
                            }
                            String q = recQ.getText().toString().trim();
                            String a = normAnswer(
                                    recA.getText().toString());
                            if (q.isEmpty() != a.isEmpty()) {
                                toast(T("សូមបំពេញសំណួរ និងចម្លើយទាំងពីរ ឬទុកទទេទាំងពីរ"));
                                return;
                            }
                            String qSalt = q.isEmpty() ? ""
                                    : Account.newSalt();
                            String qHash = q.isEmpty() ? ""
                                    : Account.hashPassword(a, qSalt);
                            stampAccount(pf.edit()
                                            .putString("acct_q", q)
                                            .putString("acct_q_salt", qSalt)
                                            .putString("acct_q_hash", qHash),
                                    pf.getString("acct_name", ""),
                                    pf.getString("acct_email", ""),
                                    pf.getString("acct_salt", ""),
                                    pf.getString("acct_hash", ""),
                                    q, qSalt, qHash)
                                    .apply();
                            toast(T("បានរក្សាទុកសំណួរស្តារហើយ"));
                            showSettingsScreen();
                        }
                    }));
            acct.addView(actionButton(T("ចេញពីគណនី (Log out)"),
                    T("ចេញពីគណនី (Log out)"), new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            ServerAuth.signOut();
                            // Keep email_verified cache (bound
                            // to the account email): it is a
                            // verified fact, not a session, and
                            // lets a cached Server PRO grant
                            // apply again after a local
                            // offline re-login (v1.25).
                            pf.edit().putBoolean("acct_logged_in", false)
                                    .putBoolean("server_logged_in", false)
                                    .remove("verify_prompt_ms")
                                    .apply();
                            toast(T("បានចេញពីគណនីហើយ"));
                            updateProBadge();
                            showAuthScreen(true);
                        }
                    }));
        }
        if (hasAccount()) {
            acct.addView(actionButton(T("លុបគណនី"), T("លុបគណនី"),
                    new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            LinearLayout box = new LinearLayout(
                                    MainActivity.this);
                            box.setOrientation(LinearLayout.VERTICAL);
                            box.setPadding(dp(20), dp(10), dp(20), dp(6));
                            box.addView(mutedLabel(T("បញ្ចូលពាក្យសម្ងាត់ដើម្បីលុប។ ឯកសារនៅដដែល។ ការជាវ PRO ក្នុង Google Play នៅតែគិតលុយ — បោះបង់ក្នុង Play។")));
                            final EditText delPass =
                                    passwordField(T("ពាក្យសម្ងាត់បច្ចុប្បន្ន"));
                            box.addView(passwordRow(delPass));
                            final AlertDialog dialog =
                                    new AlertDialog.Builder(MainActivity.this)
                                    .setTitle(T("លុបគណនី"))
                                    .setView(box)
                                    .setPositiveButton(T("លុបគណនី"), null)
                                    .setNegativeButton(T("បោះបង់"), null)
                                    .create();
                            dialog.show();
                            dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                                    .setOnClickListener(
                                            new View.OnClickListener() {
                                @Override public void onClick(View vv) {
                                    if (loginLocked()) return;
                                    boolean ok = accountIntegrityOk()
                                            && Account.verify(
                                            delPass.getText().toString(),
                                            pf.getString("acct_salt", ""),
                                            pf.getString("acct_hash", ""));
                                    if (!ok) {
                                        loginFailed();
                                        toast(T("ពាក្យសម្ងាត់ចាស់មិនត្រឹមត្រូវទេ។"));
                                        return;
                                    }
                                    final String delPw = delPass
                                            .getText().toString();
                                    dialog.dismiss();
                                    // Play: delete the Firebase
                                    // server account too, not
                                    // only the local record.
                                    ServerAuth.deleteAccount(delPw,
                                            new ServerAuth.Done() {
                                        @Override public void run(
                                                boolean ok,
                                                String error) {
                                            if (ok) {
                                                resetLocalAccount();
                                            } else {
                                                toast(T("គណនី Server មិនបានទេ សាកម្តងទៀត"));
                                            }
                                        }
                                    });
                                }
                            });
                        }
                    }));
        }
        acct.addView(mutedLabel(T("គណនី Server — ចូលបានគ្រប់ទូរស័ព្ទ")));
        col.addView(acct);

        // --- Watch Ads: 3 rewarded ads -> PRO 24h ---
        long proUntil = validProUntil();
        long proEffNow = effectiveNowMs();
        boolean proActive = isPro();
        LinearLayout adsCard = gradientCard(
                new int[]{0xFF123A5E, 0xFF0E5E63, 0xFF123A5E}, 0xFF35C4FF);
        LinearLayout adsHead = hRow();
        adsHead.addView(iconBubble("AD", 0xFF35C4FF, 0xFF06222E));
        LinearLayout adsTitles = new LinearLayout(this);
        adsTitles.setOrientation(LinearLayout.VERTICAL);
        TextView adsTitle = label(T("មើល Ads (Watch Ads)"));
        adsTitle.setTextSize(18);
        adsTitle.setTypeface(Typeface.DEFAULT_BOLD);
        adsTitles.addView(adsTitle);
        adsTitles.addView(mutedLabel(T("មើល Ads ៥ ដង បាន PRO គ្មាន Ads ២៤ ម៉ោង")));
        adsHead.addView(adsTitles, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        adsCard.addView(adsHead);
        LinearLayout adsBadges = hRow();
        adsBadges.addView(pillBadge(T("រង្វាន់៖ PRO គ្មាន Ads ២៤ ម៉ោង"), GOLD, 0xFF3A2A00));
        if (proEffNow >= 0 && proUntil > proEffNow) {
            String when = new SimpleDateFormat("dd/MM/yyyy HH:mm",
                    Strings.locale(Strings.lang))
                    .format(new Date(proUntil));
            adsBadges.addView(pillBadge(String.format(Locale.US,
                    T("PRO បើកដល់៖ %s"), when), 0xFF2EE6A8, 0xFF06281C));
        }
        adsCard.addView(adsBadges);
        adsCard.addView(saveButton(T("មើល Ads ឥឡូវ"), new View.OnClickListener() {
            @Override public void onClick(View v) {
                busy(T("មើល Ads (Watch Ads)"));
                showWatchAdsScreen();
            }
        }));
        adsCard.addView(mutedLabel(adsNoteText()));
        col.addView(adsCard);

        // --- Plan: Free plan card + Upgrade below it ---
        LinearLayout plan = gradientCard(proActive
                ? new int[]{0xFF3A2A5E, 0xFF5E3A12, 0xFF2A1B4A}
                : new int[]{0xFF0E4A3A, 0xFF123A5E, 0xFF0A2A4A},
                proActive ? GOLD : 0xFF2EE6A8);
        LinearLayout planHead = hRow();
        planHead.addView(iconBubble(proActive ? "PRO" : "FREE",
                proActive ? GOLD : 0xFF2EE6A8, 0xFF06222E));
        LinearLayout planTitles = new LinearLayout(this);
        planTitles.setOrientation(LinearLayout.VERTICAL);
        TextView planSmall = mutedLabel(T("គំរោងបច្ចុប្បន្ន"));
        planTitles.addView(planSmall);
        TextView planName = label(proActive
                ? T("គំរោង PRO") : T("គំរោងឥតគិតថ្លៃ (Free plan)"));
        planName.setTextSize(21);
        planName.setTypeface(Typeface.DEFAULT_BOLD);
        planName.setTextColor(proActive ? GOLD : 0xFF2EE6A8);
        planTitles.addView(planName);
        planHead.addView(planTitles, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        plan.addView(planHead);
        plan.addView(dividerLine());
        if (proActive) {
            plan.addView(mutedLabel(T("មុខងារកែសម្លេងទាំងអស់ ប្រើបានឥតគិតថ្លៃ")));
            plan.addView(mutedLabel(T("គ្មាន Ads ទេ")));
            if (proEffNow >= 0 && proUntil > proEffNow) {
                String when = new SimpleDateFormat("dd/MM/yyyy HH:mm",
                    Strings.locale(Strings.lang))
                        .format(new Date(proUntil));
                plan.addView(mutedLabel(String.format(Locale.US,
                        T("PRO បើកដល់៖ %s"), when)));
            } else {
                plan.addView(mutedLabel(T("PRO ជាវប្រចាំខែ — គ្មាន Ads ទេ")));
            }
        } else {
            plan.addView(mutedLabel(T("មុខងារកែសម្លេងទាំងអស់ ប្រើបានឥតគិតថ្លៃ")));
            plan.addView(mutedLabel(T("• មាន Ads បង្ហាញក្នុងកម្មវិធី")));
            plan.addView(mutedLabel("• " + T("មើល Ads ៥ ដង បាន PRO គ្មាន Ads ២៤ ម៉ោង")));
        }
        col.addView(plan);

        // --- Upgrade (below the plan card) ---
        LinearLayout upgrade = gradientCard(
                new int[]{0xFF4A2A12, 0xFF6B3A12, 0xFF2A1B4A}, GOLD);
        LinearLayout upHead = hRow();
        upHead.addView(iconBubble("UP", GOLD, 0xFF3A2A00));
        LinearLayout upTitles = new LinearLayout(this);
        upTitles.setOrientation(LinearLayout.VERTICAL);
        TextView upTitle = label(T("Upgrade ទៅ PRO"));
        upTitle.setTextSize(20);
        upTitle.setTypeface(Typeface.DEFAULT_BOLD);
        upTitle.setTextColor(GOLD);
        upTitles.addView(upTitle);
        upTitles.addView(mutedLabel(T("PRO ដក Ads ចេញតែប៉ុណ្ណោះ")));
        upHead.addView(upTitles, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        upgrade.addView(upHead);
        upgrade.addView(mutedLabel(proPrice != null
                ? String.format(Locale.US, T("តម្លៃ PRO៖ %s / ខែ"), proPrice)
                : T("តម្លៃពី Google Play មិនទាន់ផ្ទុកទេ សូមរង់ចាំបន្តិច")));
        upgrade.addView(mutedLabel(
                T("ជាវប្រចាំខែ បន្តស្វ័យប្រវត្តិ។ បោះបង់បានគ្រប់ពេលក្នុង Google Play។")));
        controlCount++;
        Button upBtn = new Button(this);
        upBtn.setText(T("Upgrade ទៅ PRO"));
        upBtn.setTextSize(17);
        upBtn.setTypeface(Typeface.DEFAULT_BOLD);
        upBtn.setTextColor(0xFF3A2A00);
        GradientDrawable upBg = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0xFFFFC233, 0xFFFF8A3D});
        upBg.setCornerRadius(dp(16));
        upBtn.setBackground(upBg);
        upBtn.setPadding(dp(16), dp(14), dp(16), dp(14));
        upBtn.setMinimumHeight(dp(48));
        upBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                busy(T("បើកផ្ទាំង Upgrade"));
                showProScreen();
            }
        });
        upgrade.addView(upBtn);
        col.addView(upgrade);

        // --- Shortcuts: language, PRO status, about ---
        LinearLayout more = card(T("ការកំណត់"));
        more.addView(actionButton(
                T("ភាសា") + " : " + Strings.NATIVE[Strings.lang],
                T("បើកផ្ទាំងភាសា"), new View.OnClickListener() {
                    @Override public void onClick(View v) { showLanguageScreen(); }
                }));
        more.addView(actionButton(
                T("ស្ថានភាព PRO") + " : " + (isPro() ? T("PRO បើកហើយ") : T("Free (មិនទាន់ PRO)")),
                T("បើកផ្ទាំង PRO"), new View.OnClickListener() {
                    @Override public void onClick(View v) { showProScreen(); }
                }));
        more.addView(actionButton(T("ជម្រើសឯកជនភាព Ads"),
                T("ជម្រើសឯកជនភាព Ads"), new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        openPrivacyOptions();
                    }
                }));
        more.addView(actionButton(
                T("គោលការណ៍ឯកជនភាព (Privacy Policy)"),
                T("គោលការណ៍ឯកជនភាព (Privacy Policy)"),
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        showPrivacyPolicy();
                    }
                }));
        more.addView(label(T("អំពីកម្មវិធី")));
        String versionName = "";
        int versionCode = 0;
        try {
            PackageInfo pi = getPackageManager()
                    .getPackageInfo(getPackageName(), 0);
            versionName = pi.versionName == null ? "" : pi.versionName;
            versionCode = (int) (Build.VERSION.SDK_INT >= 28
                    ? pi.getLongVersionCode() : pi.versionCode);
        } catch (Exception ignored) { }
        more.addView(mutedLabel(String.format(Locale.US,
                T("ជំនាន់ %s (code %d) — Audio Editor របស់ Lyly"),
                versionName, versionCode)
                + "\n" + T("MP3 encoder: LAME 3.100 (LGPL)")
                + "\n" + T("MP3 ត្រូវការ arm64 (ទូរស័ព្ទភាគច្រើន)។")));
        col.addView(more);
        restoreToolState("settings");
    }

    /** Clear the save-ad guard without saving. */
    private void cancelPendingInterstitial() {
        interstitialGen++;
        pendingSave = null;
        saveAdsWatched = 0;
        saveAdWaitSinceMs = 0;
        if (saveAdPoll != null) {
            interstitialHandler.removeCallbacks(saveAdPoll);
            saveAdPoll = null;
        }
        restoreSaveButton();
        interstitialShowing = false;
        interstitialShown = false;
        interstitialSinceMs = 0;
        pausedWhileInterstitial = false;
        if (interstitialWatchdog != null) {
            interstitialHandler.removeCallbacks(interstitialWatchdog);
            interstitialWatchdog = null;
        }
    }

    /**
     * Idempotent finisher: clears the guard and (optionally)
     * runs the pending save exactly once. Late/duplicate ad
     * callbacks carry an old generation and become no-ops.
     */
    private void finishPendingInterstitial(int gen, boolean save) {
        if (gen != interstitialGen) return;
        Runnable pending = pendingSave;
        cancelPendingInterstitial();
        if (save && pending != null
                && !isFinishing() && !isDestroyed()) {
            pending.run();
        }
        preloadSaveAd(); // ready for the next save
    }

    /** Waiting state on the small Save button itself (no panel). */
    private void setSaveButtonWaiting() {
        if (saveWaitButton == null) return;
        saveWaitButton.setText(String.format(Locale.US, "Ads %d/%d",
                ProLogic.saveAdCurrent(saveAdsWatched, saveAdsRequired),
                saveAdsRequired));
        saveWaitButton.setEnabled(false);
        saveWaitButton.setAlpha(0.6f);
    }

    private void restoreSaveButton() {
        if (saveWaitButton == null) return;
        if (saveWaitButtonText != null) {
            saveWaitButton.setText(saveWaitButtonText);
        }
        saveWaitButton.setEnabled(!jobRunning.get());
        saveWaitButton.setAlpha(jobRunning.get() ? 0.45f : 1f);
        saveWaitButton = null;
        saveWaitButtonText = null;
    }

    /** Ad never came: short error, tap Save again, no save. */
    private void failPendingSave(int gen) {
        if (gen != interstitialGen) return;
        cancelPendingInterstitial();
        toast(T("Ads មិនទាន់រួចទេ សូមរង់ចាំបន្តិច ហើយចុចម្តងទៀត"));
        preloadSaveAd();
    }

    /** Preload the save interstitial while the user works. */
    private void preloadSaveAd() {
        try {
            if (isPro()) return;
            ensureAdsAndBilling();
            if (ads != null) ads.loadInterstitial();
        } catch (Throwable t) {
            Log.d("AudioEditorAds", "preload failed: " + t);
        }
    }

    /** openTool with a safety net: never a silent dead tap. */
    private void openToolSafe(String op, boolean keepFiles) {
        try {
            openTool(op, keepFiles);
        } catch (Throwable t) {
            Log.d("AudioEditorAds", "openTool failed: " + t);
            cancelPendingInterstitial();
            try {
                // Show the error type so a phone screenshot
                // identifies the failure (no logcat needed).
                toast(T("បើកផ្ទាំងនេះមិនបានទេ សូមសាកម្តងទៀត")
                        + " [" + t.getClass().getSimpleName() + "]");
            } catch (Throwable ignored) { }
            try { goHome(); } catch (Throwable ignored) { }
        }
    }

    /**
     * v1.19 save gate (Lyly): work first, small Save button;
     * when finishing, Free users watch 3 interstitials in a row
     * (PRO feature) or 1 (non-PRO feature) to the end/close first (Lyly: «ត្រូវមើល ads 3
     * ជាប់គ្នា ទើបអាចរក្សាទុកបាន»), then saving proceeds
     * automatically.
     * PRO saves immediately (PRO = no ads only). Lyly
     * correction «រង់ចាំ ads សិន»: Free waits for the ad to
     * load/show and finish before saving — no fail-open
     * save on slow internet. Max wait SAVE_AD_MAX_WAIT_MS
     * (30s per ad) with Ads 1/3..3/3 on the small Save button
     * itself (no working panel); then a short error and the
     * user taps Save again. Free never saves without the ad.
     * Validation already happened before runJob/TTS start,
     * so nobody watches an ad only to hit a "pick a file"
     * error.
     */
    private void saveWithAd(final Runnable save) {
        // Lyly: no internet -> tell immediately, do not run
        // or wait for ads. Free does not save; PRO direct.
        if (!ProLogic.saveMayProceed(isPro(), hasInternet())) {
            toast(T("ត្រូវការ Internet"));
            return;
        }
        // Stale-guard recovery first: an old pending save
        // whose ad never presented must not latch this save.
        if (ProLogic.tileGateDecision(
                interstitialShowing || pendingSave != null,
                interstitialSinceMs, System.currentTimeMillis())
                == ProLogic.GATE_RECOVER_STALE) {
            cancelPendingInterstitial();
        }
        ensureAdsAndBilling(true);
        boolean ready = ads != null && ads.interstitialReady();
        boolean can = ads != null && ads.canRequestAds();
        int decision = ProLogic.saveAdDecision(isPro(), ready, can,
                interstitialShowing || pendingSave != null);
        if (decision == ProLogic.SAVE_AD_DROP_DOUBLE_TAP) return;
        if (decision == ProLogic.SAVE_AD_SKIP_PRO) {
            save.run();
            return;
        }
        pendingSave = save;
        saveAdsWatched = 0;
        saveAdsRequired = ProLogic.saveAdsRequired(currentOp);
        if (decision == ProLogic.SAVE_AD_WAIT_LOAD) {
            waitForSaveAd();
            return;
        }
        showSaveAd();
    }

    /** Wait (max 30s per ad) for the interstitial, then show. */
    private void waitForSaveAd() { waitForSaveAd(++interstitialGen); }

    private void waitForSaveAd(final int gen) {
        interstitialShowing = true;
        interstitialShown = false;
        interstitialSinceMs = System.currentTimeMillis();
        saveAdWaitSinceMs = interstitialSinceMs;
        setSaveButtonWaiting();
        preloadSaveAd();
        saveAdPoll = new Runnable() {
            @Override public void run() {
                if (gen != interstitialGen || pendingSave == null) return;
                if (isPro()) { // became PRO while waiting
                    finishPendingInterstitial(gen, true);
                    return;
                }
                ensureAdsAndBilling(true);
                if (ads != null && ads.canRequestAds()
                        && ads.interstitialReady()) {
                    saveAdPoll = null;
                    showSaveAd(gen);
                    return;
                }
                if (ProLogic.saveAdWaitExpired(saveAdWaitSinceMs,
                        System.currentTimeMillis())) {
                    failPendingSave(gen);
                    return;
                }
                if (ads != null) ads.loadInterstitial();
                interstitialHandler.postDelayed(this, 700);
            }
        };
        interstitialHandler.postDelayed(saveAdPoll, 700);
    }

    private void showSaveAd() { showSaveAd(++interstitialGen); }

    private void showSaveAd(final int gen) {
        interstitialShowing = true;
        interstitialShown = false;
        interstitialSinceMs = System.currentTimeMillis();
        setSaveButtonWaiting();
        // Watchdog: no presentation within the window means
        // show() was lost; error, tap Save again (no save).
        interstitialWatchdog = new Runnable() {
            @Override public void run() {
                if (ProLogic.interstitialWatchdogDue(
                        interstitialShowing, interstitialShown,
                        interstitialSinceMs,
                        System.currentTimeMillis())) {
                    Log.d("AudioEditorAds",
                            "interstitial watchdog: no save");
                    failPendingSave(gen);
                }
            }
        };
        interstitialHandler.postDelayed(interstitialWatchdog,
                ProLogic.INTERSTITIAL_SHOW_WATCHDOG_MS + 250);
        ads.showInterstitial(new AdsManager.Done() {
            @Override public void run() {
                if (gen != interstitialGen) return;
                interstitialShown = true;
                if (interstitialWatchdog != null) {
                    interstitialHandler
                            .removeCallbacks(interstitialWatchdog);
                    interstitialWatchdog = null;
                }
            }
        }, new AdsManager.Done() {
            @Override public void run() {
                // One ad watched to the end and closed. After
                // the 3rd, save automatically; before that,
                // load/show the next ad in a row. Failed to
                // show: no save.
                if (!interstitialShown) {
                    failPendingSave(gen);
                    return;
                }
                saveAdClosed(gen);
            }
        });
    }

    /** One save ad finished: next ad, or save when complete. */
    private void saveAdClosed(int gen) {
        if (gen != interstitialGen || pendingSave == null) return;
        saveAdsWatched++;
        if (ProLogic.saveAdsComplete(saveAdsWatched, saveAdsRequired)) {
            finishPendingInterstitial(gen, true);
            return;
        }
        interstitialShown = false;
        setSaveButtonWaiting();
        ensureAdsAndBilling();
        if (ads != null && ads.canRequestAds()
                && ads.interstitialReady()) {
            showSaveAd(gen);
        } else {
            waitForSaveAd(gen);
        }
    }

    /**
     * Watch Ads for PRO (no ads only): 5 rewarded ads (v1.19,
     * Lyly raised 3 -> 5); an ad counts only on the
     * earned-reward callback. PRO 24h only after the 5th. Progress survives a language change
     * (restore=true); quitting resets it. Not-loaded and
     * consent-denied states are explained truthfully, with a
     * privacy-options entry when consent blocks ads.
     */
    private void showWatchAdsScreen() { showWatchAdsScreen(false); }

    private void showWatchAdsScreen(boolean restore) {
        currentOp = "watchads";
        if (restore) {
            int tmp = prefs().getInt("watch_progress_tmp", -1);
            if (tmp >= 0) watchAdsWatched = WatchAds.clampWatched(tmp);
        } else {
            watchAdsWatched = 0;
        }
        prefs().edit().putInt("watch_progress_tmp", watchAdsWatched)
                .apply();
        ensureAdsAndBilling();
        LinearLayout col = screenShell(T("មើល Ads (Watch Ads)"),
                new Runnable() {
                    @Override public void run() { onBackPressed(); }
                });
        LinearLayout adCard = card(null);
        adCard.addView(mutedLabel(
                T("មើល Ads ៥ ដង បាន PRO គ្មាន Ads ២៤ ម៉ោង")));
        final TextView progressText = label(String.format(Locale.US,
                T("Ads ទី %d/5 — មើលឱ្យចប់ ៥ ដង ទទួលបាន PRO ២៤ ម៉ោង"),
                WatchAds.currentAd(watchAdsWatched)));
        progressText.setTextSize(17);
        progressText.setTypeface(Typeface.DEFAULT_BOLD);
        progressText.setTextColor(GOLD);
        adCard.addView(progressText);
        final ProgressBar bar = new ProgressBar(this, null,
                android.R.attr.progressBarStyleHorizontal);
        bar.setMax(WatchAds.REQUIRED);
        bar.setProgress(watchAdsWatched);
        adCard.addView(bar);
        final TextView statusText = label(
                T("ចុចប៊ូតុងខាងក្រោម ដើម្បីមើល Ads"));
        adCard.addView(statusText);
        final Button watchBtn = actionButton(
                String.format(Locale.US, T("មើល Ads ទី %d"),
                        WatchAds.currentAd(watchAdsWatched)),
                T("កំពុងផ្ទុក Ads…"), null);
        adCard.addView(watchBtn);
        final Button privacyBtn = actionButton(
                T("ជម្រើសឯកជនភាព Ads"), T("ជម្រើសឯកជនភាព Ads"), null);
        privacyBtn.setVisibility(View.GONE);
        adCard.addView(privacyBtn);
        final Button quitBtn = actionButton(
                String.format(Locale.US, T("បោះបង់ (មើលបាន %d/5)"),
                        watchAdsWatched),
                T("បោះបង់ Ads"), new View.OnClickListener() {
            @Override public void onClick(View v) {
                busy(T("បោះបង់ Ads"));
                if (watchAdsWatched > 0
                        && watchAdsWatched < WatchAds.REQUIRED) {
                    toast(String.format(Locale.US,
                            T("មើលបាន %d/5 Ads — មិនទាន់បាន PRO ទេ ត្រូវមើលឱ្យចប់ ៥ ដង"),
                            watchAdsWatched));
                }
                watchAdsWatched = 0;
                prefs().edit().remove("watch_progress_tmp").apply();
                showSettingsScreen();
            }
        });
        adCard.addView(quitBtn);
        adCard.addView(mutedLabel(adsNoteText()));
        col.addView(adCard);

        final Runnable refreshConsentUi = new Runnable() {
            @Override public void run() {
                if (ads != null && !ads.canRequestAds()) {
                    statusText.setText(T("Ads មិនទាន់អនុញ្ញាតទេ។ បើកជម្រើសឯកជនភាព Ads ដើម្បីអនុញ្ញាត។"));
                    privacyBtn.setVisibility(View.VISIBLE);
                } else {
                    privacyBtn.setVisibility(View.GONE);
                }
            }
        };
        privacyBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (ads == null) return;
                ads.showPrivacyOptions(new AdsManager.Ready() {
                    @Override public void run(boolean adsAllowed) {
                        refreshConsentUi.run();
                        if (adsAllowed) {
                            statusText.setText(
                                    T("ចុចប៊ូតុងខាងក្រោម ដើម្បីមើល Ads"));
                            ads.loadRewarded();
                        }
                        updateProBadge();
                    }
                });
            }
        });
        if (ads != null) {
            ads.init(false, new AdsManager.Ready() {
                @Override public void run(boolean adsAllowed) {
                    refreshConsentUi.run();
                    if (adsAllowed) ads.loadRewarded();
                }
            });
            refreshConsentUi.run();
        }

        watchBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                busy("");
                if (!hasInternet()) {
                    statusText.setText(T("ត្រូវការ Internet"));
                    toast(T("ត្រូវការ Internet"));
                    return;
                }
                watchBtn.setEnabled(false);
                watchBtn.setAlpha(0.45f);
                statusText.setText(T("កំពុងផ្ទុក Ads…"));
                ensureAdsAndBilling(true);
                if (ads == null) {
                    statusText.setText(
                            T("Ads ផ្ទុកមិនបានទេ — សូមសាកម្តងទៀតពេលក្រោយ"));
                    watchBtn.setEnabled(true);
                    watchBtn.setAlpha(1f);
                    return;
                }
                // Retry consent first: a refusal earlier in the
                // session must not block Watch Ads forever.
                ads.init(true, new AdsManager.Ready() {
                    @Override public void run(boolean adsAllowed) {
                        if (!adsAllowed) {
                            statusText.setText(T("Ads មិនទាន់អនុញ្ញាតទេ។ បើកជម្រើសឯកជនភាព Ads ដើម្បីអនុញ្ញាត។"));
                            privacyBtn.setVisibility(View.VISIBLE);
                            watchBtn.setEnabled(true);
                            watchBtn.setAlpha(1f);
                            return;
                        }
                        privacyBtn.setVisibility(View.GONE);
                        showOneRewarded(statusText, progressText, bar,
                                watchBtn, quitBtn, privacyBtn);
                    }
                });
            }
        });
    }

    private void showOneRewarded(final TextView statusText,
            final TextView progressText, final ProgressBar bar,
            final Button watchBtn, final Button quitBtn,
            final Button privacyBtn) {
        ads.showRewarded(new AdsManager.RewardDone() {
            @Override public void run(int result) {
                if (isFinishing() || isDestroyed()) return;
                watchBtn.setEnabled(true);
                watchBtn.setAlpha(1f);
                if (result == AdsManager.REWARD_NOT_LOADED) {
                    statusText.setText(
                            T("Ads មិនទាន់រួចទេ សូមរង់ចាំបន្តិច ហើយចុចម្តងទៀត"));
                    return;
                }
                if (result == AdsManager.REWARD_CONSENT_DENIED) {
                    statusText.setText(T("Ads មិនទាន់អនុញ្ញាតទេ។ បើកជម្រើសឯកជនភាព Ads ដើម្បីអនុញ្ញាត។"));
                    privacyBtn.setVisibility(View.VISIBLE);
                    return;
                }
                if (result != AdsManager.REWARD_EARNED) {
                    statusText.setText(
                            T("មើល Ads មិនចប់ទេ — មិនបានរាប់ទេ សូមមើលម្តងទៀត"));
                    return;
                }
                watchAdsWatched = WatchAds.afterAd(watchAdsWatched);
                prefs().edit().putInt("watch_progress_tmp",
                        watchAdsWatched).apply();
                bar.setProgress(watchAdsWatched);
                if (!WatchAds.isComplete(watchAdsWatched)) {
                    progressText.setText(String.format(Locale.US,
                            T("Ads ទី %d/5 — មើលឱ្យចប់ ៥ ដង ទទួលបាន PRO ២៤ ម៉ោង"),
                            WatchAds.currentAd(watchAdsWatched)));
                    statusText.setText(String.format(Locale.US,
                            T("មើល Ads ទី %d ចប់ហើយ — នៅ %d ទៀត"),
                            watchAdsWatched,
                            WatchAds.remaining(watchAdsWatched)));
                    watchBtn.setText(String.format(Locale.US,
                            T("មើល Ads ទី %d"),
                            WatchAds.currentAd(watchAdsWatched)));
                    quitBtn.setText(String.format(Locale.US,
                            T("បោះបង់ (មើលបាន %d/5)"), watchAdsWatched));
                    return;
                }
                grantPro24h();
                watchAdsWatched = 0;
                prefs().edit().remove("watch_progress_tmp").apply();
                bar.setProgress(WatchAds.REQUIRED);
                progressText.setText(String.format(Locale.US,
                        T("Ads ទី %d/5 — មើលឱ្យចប់ ៥ ដង ទទួលបាន PRO ២៤ ម៉ោង"), WatchAds.REQUIRED));
                statusText.setText(T("អរគុណ! PRO គ្មាន Ads ២៤ ម៉ោងហើយ"));
                toast(T("អរគុណ! PRO គ្មាន Ads ២៤ ម៉ោងហើយ"));
                watchBtn.setEnabled(false);
                watchBtn.setAlpha(0.45f);
                quitBtn.setText(T("ត្រឡប់ទៅការកំណត់"));
            }
        });
    }

    // ------------------------------------------------------------------
    // PRO screen: Play Billing subscription pro_monthly.
    // PRO = no ads only; price from Play only; short terms.
    // ------------------------------------------------------------------
    private void showProScreen() {
        if (blockIfSaving()) return;
        ensureAdsAndBilling();
        startBillingNow(); // price needed on this screen
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(20), dp(10), dp(20), dp(6));
        TextView benefits = new TextView(this);
        benefits.setText(T("PRO = គ្មាន Ads តែប៉ុណ្ណោះ។ មុខងារទាំងអស់ប្រើបានឥតគិតថ្លៃ។"));
        benefits.setTextSize(15);
        col.addView(benefits);
        TextView price = new TextView(this);
        price.setText("\n" + (proPrice != null
                ? String.format(Locale.US, T("តម្លៃ PRO៖ %s / ខែ"), proPrice)
                : T("តម្លៃពី Google Play មិនទាន់ផ្ទុកទេ សូមរង់ចាំបន្តិច")));
        price.setTextSize(15);
        price.setTypeface(Typeface.DEFAULT_BOLD);
        proPriceView = price;
        col.addView(price);
        TextView terms = new TextView(this);
        terms.setText(T("ជាវប្រចាំខែ បន្តស្វ័យប្រវត្តិ។ បោះបង់បានគ្រប់ពេលក្នុង Google Play។"));
        terms.setTextSize(13);
        col.addView(terms);
        if (AdsConfig.usingTestIds()) {
            TextView testNote = new TextView(this);
            testNote.setText(T("Ads សាកល្បងក្នុងជំនាន់នេះ — គ្មានចំណូលទេ"));
            testNote.setTextSize(13);
            col.addView(testNote);
        }
        if (isPro()) {
            TextView on = new TextView(this);
            on.setText(T("PRO បើកហើយ"));
            on.setTextColor(GOLD);
            on.setTypeface(Typeface.DEFAULT_BOLD);
            col.addView(on);
        }
        col.addView(actionButton(T("ទិញ PRO"), T("ទិញ PRO"),
                new View.OnClickListener() {
            @Override public void onClick(View v) {
                busy("");
                ensureAdsAndBilling();
                startBillingNow();
                if (billing == null) {
                    toast(T("ទិញមិនបានទេ — សូមសាកម្តងទៀត"));
                    return;
                }
                if (!billing.priceLoaded()) {
                    // Buy is queued until the product loads.
                    toast(T("តម្លៃពី Google Play មិនទាន់ផ្ទុកទេ សូមរង់ចាំបន្តិច"));
                }
                billing.buy();
            }
        }));
        col.addView(actionButton(T("ស្តារ PRO ដែលបានទិញ (Restore)"),
                T("ទិញ PRO"), new View.OnClickListener() {
            @Override public void onClick(View v) {
                busy("");
                ensureAdsAndBilling();
                startBillingNow();
                if (billing != null) billing.restore();
                else toast(T("រកមិនឃើញ PRO ដែលបានទិញទេ"));
            }
        }));
        col.addView(actionButton(T("គោលការណ៍ឯកជនភាព (Privacy Policy)"),
                T("គោលការណ៍ឯកជនភាព (Privacy Policy)"),
                new View.OnClickListener() {
            @Override public void onClick(View v) { showPrivacyPolicy(); }
        }));
        col.addView(actionButton(T("ជម្រើសឯកជនភាព Ads"),
                T("ជម្រើសឯកជនភាព Ads"), new View.OnClickListener() {
            @Override public void onClick(View v) {
                openPrivacyOptions();
            }
        }));
        ScrollView sv = new ScrollView(this);
        sv.addView(col);
        new AlertDialog.Builder(this)
                .setTitle("Audio Editor PRO")
                .setView(sv)
                .setNegativeButton(T("បិទ"), null)
                .show();
    }

    private void showPrivacyPolicy() {
        if (!AdsConfig.PRIVACY_POLICY_URL.isEmpty()) {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW,
                        Uri.parse(AdsConfig.PRIVACY_POLICY_URL)));
                return;
            } catch (Exception ignored) { }
        }
        new AlertDialog.Builder(this)
                .setTitle(T("គោលការណ៍ឯកជនភាព (Privacy Policy)"))
                .setMessage(T("គណនី និងឯកសារសម្លេងរបស់អ្នក នៅលើទូរស័ព្ទរបស់អ្នកតែប៉ុណ្ណោះ មិនផ្ញើទៅ server ទេ។ Google AdMob អាចប្រើលេខសម្គាល់ Ads ដើម្បីបង្ហាញ Ads ហើយ Google Play ដំណើរការការទិញ PRO។ អ្នកអាចប្តូរជម្រើសឯកជនភាព Ads ក្នុងការកំណត់បាន។"))
                .setPositiveButton(T("យល់ហើយ"), null)
                .show();
    }

    // ------------------------------------------------------------------
    // Dedicated tool screens — one per home button
    // ------------------------------------------------------------------
    private String opName(String op) {
        if (OP_TRIM.equals(op)) return T("Trim កាត់ខ្លី");
        if (OP_MULTI.equals(op)) return T("Multi-track Edit ច្រើនបទ");
        if (OP_MERGE.equals(op)) return T("Merge ភ្ជាប់គ្នា");
        if (OP_MIX.equals(op)) return T("Mix លាយសម្លេង");
        if (OP_SPLIT.equals(op)) return T("Split បំបែក");
        if (OP_INSERT.equals(op)) return T("Insert បញ្ចូល");
        if (OP_VOLUME.equals(op)) return T("Volume Booster បង្កើនសម្លេង");
        if (OP_V2MP3.equals(op)) return T("Video to MP3 វីដេអូ→សម្លេង");
        if (OP_MP32V.equals(op)) return T("MP3 to Video សម្លេង→វីដេអូ");
        if (OP_NOISE.equals(op)) return T("Noise Remover ដកសម្លេងរំខាន");
        if (OP_EQ.equals(op)) return T("Equalizer កែតាមប្រេកង់");
        if (OP_TTS.equals(op)) return T("Text to Audio អត្ថបទ→សម្លេង");
        if (OP_STT.equals(op)) return T("Speech to Text សម្លេង→អត្ថបទ");
        if (OP_VOICE.equals(op)) return T("Voice Changer ប្តូរសម្លេង");
        if (OP_REC.equals(op)) return T("Recorder ថតសម្លេង");
        if (OP_WAV.equals(op)) return T("Convert to WAV ប្តូរទៅ WAV");
        if (OP_MASTER.equals(op)) return "Sound Mastering";
        return "Audio Editor";
    }

    private void openTool(final String op, boolean keepFiles) {
        if (blockIfSaving()) return;
        if (firstWorkOpenedMs == 0) {
            firstWorkOpenedMs = System.currentTimeMillis();
            // Ads/server prepare behind the work screen,
            // staggered, never before this tap lands.
            scheduleAdsAndBilling();
            scheduleBackgroundInit();
        }
        // Preserve settings + preview position across rebuilds
        // (picker return, ad, navigation). The new screen's
        // liveRow adopts the preview if the files still match,
        // or releases it if they changed.
        // File slots are per-tool: keepFiles=false starts this
        // tool with empty slots; keepFiles=true keeps this tool's
        // own slots. Other tools' slots are never touched.
        leaveMicTools(op);
        captureToolState();
        if (scrollTopOnNextOpen) {
            scrollTopOnNextOpen = false;
            scrollByOp.put(op, 0);
        }
        pausePlayer();
        busyViews.clear();
        files = toolFiles.open(op, keepFiles);
        currentOp = op;
        // v1.28 (Lyly: tap before banner pops = nothing
        // opens): swap to the work screen shell (back +
        // title) IMMEDIATELY in this tap, build the body
        // next frame. The tap always visibly lands; a
        // slow body build or background ads burst can
        // never make it look dead. Generation guard: back
        // / another tile before the body builds cancels it.
        final int gen = ++toolBuildGen;
        final ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(NAVY);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(16), dp(8), dp(16), dp(20));
        sv.addView(col);

        // Screen header: back + title
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(smallBtn(T("‹ ត្រឡប់"), T("ត្រឡប់ទៅទំព័រដើម"), new View.OnClickListener() {
            @Override public void onClick(View v) { goHome(); }
        }));
        TextView t = new TextView(this);
        t.setText(opName(op));
        t.setTextColor(Color.WHITE);
        t.setTextSize(20);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(dp(8), 0, 0, 0);
        head.addView(t);
        col.addView(head);
        final LinearLayout bodyCol = col;
        if (toolView != null) { content.removeView(toolView); }
        toolView = sv;
        content.addView(toolView);
        createView.setVisibility(View.GONE);
        outputsView.setVisibility(View.GONE);
        navCreate.setTextColor(CYAN);
        navOutputs.setTextColor(0xFF8A93B8);
        sv.post(new Runnable() {
            @Override public void run() {
                if (gen != toolBuildGen || toolView != sv
                        || !op.equals(currentOp)
                        || isFinishing() || isDestroyed()) {
                    return;
                }
                try {
                    buildToolBody(op, bodyCol);
                } catch (Throwable t) {
                    Log.d("AudioEditorAds",
                            "tool body failed: " + t);
                    toast(T("បើកផ្ទាំងនេះមិនបានទេ សូមសាកម្តងទៀត")
                            + " [" + t.getClass()
                                    .getSimpleName() + "]");
                    goHome();
                    return;
                }
                restoreToolState(op);
                Integer scrollY = scrollByOp.get(op);
                if (scrollY != null && scrollY > 0) {
                    sv.scrollTo(0, scrollY);
                }
                if (liveSync != null && live != null) {
                    liveSync.run();
                }
            }
        });
    }

    private void buildToolBody(String op, LinearLayout col) {
        if (OP_TRIM.equals(op)) buildTrimScreen(col);
        else if (OP_SPLIT.equals(op)) buildSplitScreen(col);
        else if (OP_MERGE.equals(op)) buildMergeScreen(col);
        else if (OP_MIX.equals(op)) buildMixScreen(col);
        else if (OP_INSERT.equals(op)) buildInsertScreen(col);
        else if (OP_MULTI.equals(op)) buildMultiScreen(col);
        else if (OP_VOLUME.equals(op)) buildVolumeScreen(col);
        else if (OP_V2MP3.equals(op)) buildV2Mp3Screen(col);
        else if (OP_MP32V.equals(op)) buildMp32VScreen(col);
        else if (OP_NOISE.equals(op)) buildNoiseScreen(col);
        else if (OP_EQ.equals(op)) buildEqScreen(col);
        else if (OP_TTS.equals(op)) buildTtsScreen(col);
        else if (OP_STT.equals(op)) buildSttScreen(col);
        else if (OP_VOICE.equals(op)) buildVoiceScreen(col);
        else if (OP_REC.equals(op)) buildRecorderScreen(col);
        else if (OP_MASTER.equals(op)) buildMasteringScreen(col);
        else buildWavScreen(col);
    }

    private EditText outputNameField(LinearLayout parent, String defaultPrefix) {
        LinearLayout c = card(T("ឈ្មោះឯកសារចេញ"));
        EditText e = textField(defaultPrefix + T(" (ទុកទទេ = ឈ្មោះស្វ័យប្រវត្តិ)"));
        c.addView(e);
        parent.addView(c);
        return e;
    }

    private String outName(EditText field, String prefix, String ext) {
        String custom = field == null ? "" : field.getText().toString().trim();
        if (!custom.isEmpty()) {
            // Khmer/Unicode names are preserved; only illegal
            // characters are replaced, long names truncated safely.
            String cleaned = OutputNames.sanitize(custom, ext);
            if (!cleaned.isEmpty()) return cleaned;
        }
        return prefix + "-" + stamp() + ext;
    }

    private String stamp() {
        return new SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US).format(new Date());
    }

    private interface Job { List<File> run() throws Exception; }

    /**
     * Runs a job on the single heavy executor, then success/error
     * dialog and immediate playback of the result. Double taps are
     * ignored while a job runs (buttons grey out; no panel/toast).
     */
    private void runJob(final String actionName, final Job job) {
        // v1.19: every export/save job passes the save gate
        // (wait ad first for Free, PRO direct).
        saveWithAd(new Runnable() {
            @Override public void run() { runJobNow(actionName, job); }
        });
    }

    private void runJobNow(final String actionName, final Job job) {
        busy(actionName);
        if (!acquireJob()) return;
        // Ads already finished (save gate): show saving until
        // done, block leaving meanwhile (v1.22).
        beginSaveProgress();
        final String opAtStart = currentOp;
        final ProgressDialog pd = showProgress("");
        // Free preview PCM memory for the export decode; position
        // is saved and restored on the next Play.
        if (live != null) stopLive();
        releasePlayer();
        final List<Uri> slotSnapshot = new ArrayList<Uri>(files);
        safeHeavy(new Runnable() {
            @Override public void run() {
                List<File> made = null;
                String err = null;
                boolean copyFailed = false;
                jobSlots.set(slotSnapshot);
                try {
                    made = job.run();
                    // Every output also goes to public
                    // Music/Movies/Download AudioEditor so
                    // other apps can use it (Lyly v1.19).
                    if (made != null) {
                        int idx = 0;
                        for (File f : made) {
                            updateSaveProgressPhase(90, 99,
                                    idx, made.size());
                            if (!copyToMediaStore(f)) {
                                copyFailed = true;
                            }
                            idx++;
                            updateSaveProgressPhase(90, 99,
                                    idx, made.size());
                        }
                    }
                } catch (Throwable t) {
                    err = t.getMessage();
                    if (err == null || err.trim().isEmpty()) err = t.toString();
                }
                jobSlots.remove();
                final List<File> done = made;
                final String e = err;
                final boolean copyBad = copyFailed;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        dismissProgress(pd);
                        endSaveProgress();
                        releaseJob();
                        // Result is already saved + copied and
                        // listed in Outputs, whatever screen the
                        // user is on now. Dialog/autoplay only
                        // on the screen that started the job.
                        int action = FileLogic.jobCompletion(
                                opAtStart != null
                                        && opAtStart.equals(currentOp),
                                isFinishing() || isDestroyed());
                        if (copyBad && e == null) {
                            toast(T("រក្សាទុកទៅឯកសារមិនបានទេ"));
                        }
                        if (action == FileLogic.JOB_SILENT) return;
                        if (e != null) {
                            if (action == FileLogic.JOB_TOAST) {
                                toast(T("ធ្វើមិនបាន") + "៖ " + e);
                                return;
                            }
                            new AlertDialog.Builder(MainActivity.this)
                                    .setTitle(T("ធ្វើមិនបាន"))
                                    .setMessage(T("មានបញ្ហា៖ ") + e + T("\n\nសូមសាកឯកសារផ្សេង ឬឯកសារខ្លីជាងនេះ។"))
                                    .setPositiveButton(T("យល់ហើយ"), null)
                                    .show();
                        } else if (action == FileLogic.JOB_TOAST) {
                            if (done != null && !done.isEmpty()) {
                                toast(T("រក្សាទុកហើយ៖ ")
                                        + done.get(0).getName());
                            }
                            if (outputsView.getVisibility()
                                    == View.VISIBLE) {
                                refreshOutputs();
                            }
                        } else {
                            showSavedPanel(done);
                        }
                    }
                });
            }
        });
    }

    private List<File> one(File f) {
        List<File> l = new ArrayList<File>();
        l.add(f);
        return l;
    }

    private AudioEngine.Pcm decodeSlot(int slot) throws Exception {
        List<Uri> snapshot = jobSlots.get();
        Uri u = snapshot != null
                ? (slot >= 0 && slot < snapshot.size()
                        ? snapshot.get(slot) : null)
                : fileAt(slot);
        if (u == null) throw new Exception(T("មិនទាន់ជ្រើសឯកសារទេ។"));
        return AudioEngine.decode(this, u);
    }

    /** Decode only [start,end) of a slot (Trim / video extract):
     *  the rest of a long file is never decoded. */
    private AudioEngine.Pcm decodeRangeSlot(int slot, double start,
            double end) throws Exception {
        List<Uri> snapshot = jobSlots.get();
        Uri u = snapshot != null
                ? (slot >= 0 && slot < snapshot.size()
                        ? snapshot.get(slot) : null)
                : fileAt(slot);
        if (u == null) throw new Exception(T("មិនទាន់ជ្រើសឯកសារទេ។"));
        return AudioEngine.decodeRange(this, u, start, end);
    }

    /**
     * Best output format from probed rates/channels/durations, or
     * null if any probe failed (caller then decodes first and
     * lets the engine decide). Lets Merge/Multi decode+resample
     * one track at a time instead of holding every original.
     */
    private int[] probedBestFormat(List<Uri> uris, boolean sumDuration) {
        int[] rates = new int[uris.size()];
        int[] chans = new int[uris.size()];
        double dur = 0;
        for (int i = 0; i < uris.size(); i++) {
            double[] info = probeInfoBlocking(uris.get(i));
            if (info[1] <= 0 || info[2] <= 0) return null;
            rates[i] = (int) info[1];
            chans[i] = (int) info[2];
            double d = info[0] > 0 ? info[0] : 0;
            dur = sumDuration ? dur + d : Math.max(dur, d);
        }
        return AudioEngine.bestFormatFor(rates, chans, dur);
    }

    // ---- 1) Trim screen ----
    private void buildTrimScreen(LinearLayout col) {
        final LiveDsp.Params lp = new LiveDsp.Params();
        lp.softLimitOn = false; // export trim does not soft-limit
        final Runnable[] syncBox = new Runnable[1];
        final Runnable liveSyncRun = new Runnable() {
            @Override public void run() {
                if (syncBox[0] != null) syncBox[0].run();
            }
        };
        LinearLayout c1 = card(T("១. ជ្រើសឯកសារ"));
        c1.addView(fileSlotRow(0, T("ឯកសារ"), "*/*", T("ជ្រើសឯកសារសម្លេង ឬវីដេអូ")));
        c1.addView(liveRow(new int[]{0}, lp, liveSyncRun));
        col.addView(c1);

        final double dur = sliderDurationSec(fileAt(0));
        LinearLayout c2 = card(T("២. កំណត់ពេលកាត់"));
        final SeekBar startSb = slider(c2, T("ចាប់ផ្តើម៖ %d (x0.1 វិនាទី)"),
                sliderSteps(dur), 0);
        final SeekBar endSb = slider(c2, T("បញ្ចប់៖ %d (x0.1 វិនាទី)"),
                sliderSteps(dur), sliderSteps(dur));
        c2.addView(label(T("ឬដាក់លេខវិនាទីផ្ទាល់៖")));
        LinearLayout nums = new LinearLayout(this);
        nums.setOrientation(LinearLayout.HORIZONTAL);
        final EditText startNum = numberField("0");
        final EditText endNum = numberField(String.format(Locale.US, "%.1f", dur));
        nums.addView(startNum, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        nums.addView(endNum, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        c2.addView(nums);
        // Typed seconds apply immediately, no extra button.
        bindSecondsField(startNum, startSb);
        bindSecondsField(endNum, endSb);
        syncBox[0] = new Runnable() {
            @Override public void run() {
                lp.loopStartSec = startSb.getProgress() / 10.0;
                lp.loopEndSec = endSb.getProgress() / 10.0;
            }
        };
        c2.addView(actionButton(T("ចាក់សាកពីចំណុចចាប់ផ្តើម"), T("ចាក់សាកពីចំណុចកាត់"),
                new View.OnClickListener() {
            @Override public void onClick(View v) {
                startLive(new int[]{0}, lp, liveSyncRun, startSb.getProgress() / 10.0);
            }
        }));
        col.addView(c2);

        LinearLayout c3 = card(T("៣. បន្ថែម"));
        final CheckBox fadeIn = toggle(T("Fade in — សម្លេងឡើងបន្តិចម្តងៗ"), false);
        final CheckBox fadeOut = toggle(T("Fade out — សម្លេងចុះបន្តិចម្តងៗ"), false);
        c3.addView(fadeIn);
        c3.addView(fadeOut);
        final SeekBar fadeSb = slider(c3, T("រយៈពេល Fade៖ %d (x0.1 វិនាទី)"), 50, 10);
        final CheckBox normalize = toggle(T("Normalize — កែសម្លេងឱ្យស្មើកម្រិត"), false);
        c3.addView(normalize);
        wireNormalize(normalize, lp);
        col.addView(c3);
        // Preview the same fades export applies (polled sync).
        final Runnable trimSync = syncBox[0];
        syncBox[0] = new Runnable() {
            @Override public void run() {
                trimSync.run();
                double fs = fadeSb.getProgress() / 10.0;
                lp.fadeInSec = fadeIn.isChecked() ? fs : 0;
                lp.fadeOutSec = fadeOut.isChecked() ? fs : 0;
            }
        };

        final EditText nameF = outputNameField(col, "trim");
        col.addView(saveFormatButtons(new FormatAction() {
            @Override public void start(final String format) {
                if (fileAt(0) == null) { toast(T("ជ្រើសឯកសារសិន")); return; }
                final double start = startSb.getProgress() / 10.0;
                final double end = endSb.getProgress() / 10.0;
                if (end <= start) { toast(T("ពេលបញ្ចប់ ត្រូវធំជាងពេលចាប់ផ្តើម")); return; }
                final double fadeSec = fadeSb.getProgress() / 10.0;
                final boolean fi = fadeIn.isChecked(), fo = fadeOut.isChecked();
                final boolean norm = normalize.isChecked();
                final String out = outName(nameF, "trim", extFor(format));
                runJob(T("Trim កាត់ខ្លី"), new Job() {
                    @Override public List<File> run() throws Exception {
                        AudioEngine.Pcm pcm =
                                decodeRangeSlot(0, start, end);
                        if (pcm.data.length == 0) throw new Exception(T("ផ្នែកដែលកាត់ទទេ។"));
                        pcm = AudioEngine.fade(pcm, fi ? fadeSec : 0, fo ? fadeSec : 0);
                        if (norm) pcm = AudioEngine.normalize(pcm, 0.95);
                        File f = new File(outputsDir(), out);
                        return one(writeFormat(pcm, f, format));
                    }
                });
            }
        }));
    }

    // ---- 2) Split screen ----
    private void buildSplitScreen(LinearLayout col) {
        final LiveDsp.Params lp = new LiveDsp.Params();
        lp.softLimitOn = false; // export split does not soft-limit
        final Runnable[] syncBox = new Runnable[1];
        final Runnable liveSyncRun = new Runnable() {
            @Override public void run() {
                if (syncBox[0] != null) syncBox[0].run();
            }
        };
        LinearLayout c1 = card(T("១. ជ្រើសឯកសារ"));
        c1.addView(fileSlotRow(0, T("ឯកសារ"), "*/*", T("ជ្រើសឯកសារសម្លេង ឬវីដេអូ")));
        c1.addView(liveRow(new int[]{0}, lp, liveSyncRun));
        col.addView(c1);

        final double probeDur = fileAt(0) == null ? -1
                : probeDur(fileAt(0));
        final double dur = sliderDurationSec(fileAt(0));
        LinearLayout c2 = card(T("២. របៀបបំបែក"));
        final RadioGroup mode = radioChoice(c2, new String[]{
                T("បំបែកត្រង់ចំណុចមួយ (ជា ២ ឯកសារ)"),
                T("បំបែកស្មើគ្នា (ច្រើនឯកសារ)")}, 0);
        final SeekBar atSb = slider(c2, T("បំបែកត្រង់៖ %d (x0.1 វិនាទី)"),
                sliderSteps(dur), sliderSteps(dur) / 2);
        final EditText atNum = numberField(
                String.format(Locale.US, "%.1f", dur / 2));
        c2.addView(atNum);
        bindSecondsField(atNum, atSb);
        c2.addView(label(T("ចំនួនផ្នែកស្មើគ្នា៖")));
        final RadioGroup parts = radioChoice(c2, new String[]{T("២ ផ្នែក"), T("៣ ផ្នែក"), T("៤ ផ្នែក")}, 0);
        final CheckBox fadeEach = toggle(T("Fade in/out ខ្លីៗ គ្រប់ផ្នែក"), true);
        final double splitDur = dur;
        // Preview any piece: short numbered buttons set the loop
        // region to that piece and play it immediately.
        final int[] previewPiece = new int[]{0};
        LinearLayout pieceRow = new LinearLayout(this);
        pieceRow.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < 4; i++) {
            final int piece = i;
            pieceRow.addView(smallBtn(String.valueOf(i + 1),
                    T("ចាក់សាក"), new View.OnClickListener() {
                @Override public void onClick(View v) {
                    previewPiece[0] = piece;
                    if (syncBox[0] != null) syncBox[0].run();
                    startLive(new int[]{0}, lp, liveSyncRun,
                            lp.loopStartSec);
                }
            }), new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        syncBox[0] = new Runnable() {
            @Override public void run() {
                double start, end;
                if (mode.getCheckedRadioButtonId() == 1) {
                    double at = atSb.getProgress() / 10.0;
                    if (previewPiece[0] <= 0) { start = 0; end = at; }
                    else { start = at; end = splitDur; }
                } else {
                    int count = parts.getCheckedRadioButtonId() + 1;
                    int piece = Math.min(previewPiece[0], count - 1);
                    start = splitDur * piece / count;
                    end = splitDur * (piece + 1) / count;
                }
                lp.loopStartSec = start;
                lp.loopEndSec = end;
                double fade = Math.min(0.05,
                        Math.max(0, (end - start) / 2));
                lp.fadeInSec = fadeEach.isChecked() ? fade : 0;
                lp.fadeOutSec = fadeEach.isChecked() ? fade : 0;
            }
        };
        c2.addView(fadeEach);
        c2.addView(pieceRow);
        col.addView(c2);

        final EditText nameF = outputNameField(col, "split");
        col.addView(saveFormatButtons(new FormatAction() {
            @Override public void start(final String format) {
                if (fileAt(0) == null) { toast(T("ជ្រើសឯកសារសិន")); return; }
                final boolean equal = mode.getCheckedRadioButtonId() == 2;
                final int partCount = parts.getCheckedRadioButtonId() + 1;
                final double at = atSb.getProgress() / 10.0;
                final boolean fade = fadeEach.isChecked();
                // Strip only the final extension occurrence.
                final String base = OutputNames.stripExtension(
                        outName(nameF, "split", extFor(format)),
                        extFor(format));
                final boolean probeKnown = probeDur > 0;
                runJob(T("Split បំបែក"), new Job() {
                    @Override public List<File> run() throws Exception {
                        AudioEngine.Pcm pcm = decodeSlot(0);
                        double total = pcm.durationSec();
                        if (total <= 0.2) throw new Exception(T("ឯកសារខ្លីពេក បំបែកមិនបានទេ។"));
                        AudioEngine.Pcm[] pieces;
                        if (equal) {
                            pieces = AudioEngine.splitEqual(pcm, partCount);
                        } else {
                            double cut = at;
                            // Unknown probe duration: the untouched
                            // default (half the cap) means half the
                            // real file, not a 0.1 s tail piece.
                            if (!probeKnown && cut >= total - 0.1) {
                                cut = total / 2;
                            }
                            cut = Math.max(0.1, Math.min(cut, total - 0.1));
                            pieces = new AudioEngine.Pcm[]{
                                    AudioEngine.trim(pcm, 0, cut),
                                    AudioEngine.trim(pcm, cut, total)};
                        }
                        List<File> made = new ArrayList<File>();
                        try {
                            for (int i = 0; i < pieces.length; i++) {
                                double fadeSec = Math.min(0.05,
                                        pieces[i].durationSec() / 2);
                                AudioEngine.Pcm piece = fade
                                        ? AudioEngine.fade(pieces[i],
                                                fadeSec, fadeSec)
                                        : pieces[i];
                                File f = new File(outputsDir(),
                                        base + "-" + (i + 1)
                                                + extFor(format));
                                made.add(writeFormat(piece, f, format));
                            }
                        } catch (Throwable t) {
                            // No partial/stale pieces left behind.
                            for (File f : made) {
                                try { f.delete(); } catch (Throwable ignored) { }
                            }
                            if (t instanceof Exception) throw (Exception) t;
                            throw new Exception(String.valueOf(t.getMessage()));
                        }
                        return made;
                    }
                });
            }
        }));
    }

    // ---- 3) Merge screen ----
    private void buildMergeScreen(LinearLayout col) {
        final LiveDsp.Params lp = new LiveDsp.Params();
        final Runnable[] syncBox = new Runnable[1];
        final Runnable liveSyncRun = new Runnable() {
            @Override public void run() {
                if (syncBox[0] != null) syncBox[0].run();
            }
        };
        lp.sequence = true;
        lp.softLimitOn = false; // crossfade gains sum to 1, as export
        if (files.isEmpty()) { files.add(null); files.add(null); }
        LinearLayout c1 = card(T("១. បញ្ជីឯកសារ (តាមលំដាប់ភ្ជាប់)"));
        // v1.29 (Lyly: "Merge ពេលជ្រើស សម្លេងរួច បង្ហាញអោយឃើញផង"):
        // the picked names were squeezed into the same row as
        // the 4 buttons (Choose/up/down/X), leaving ~1/3 of the
        // width, and first showed a code like "audio:12345".
        // Now: count on top, each name full-width on its own
        // line (bold, wraps), buttons on the line below.
        TextView countLine = label(String.format(Locale.US,
                T("ជ្រើសហើយ៖ %d ឯកសារ"), pickedCount()));
        countLine.setTextColor(CYAN);
        countLine.setTextSize(15);
        countLine.setTypeface(Typeface.DEFAULT_BOLD);
        c1.addView(countLine);
        double totalDur = 0;
        boolean totalUnknown = false;
        for (int i = 0; i < files.size(); i++) {
            final int slot = i;
            Uri uri = fileAt(i);
            LinearLayout block = new LinearLayout(this);
            block.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams blockLp =
                    new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            blockLp.setMargins(0, dp(6), 0, dp(6));
            block.setLayoutParams(blockLp);
            // Full-width name line. Until the real display name
            // arrives, say "selected" -- never a uri code.
            String cached = uri == null ? null
                    : nameCache.get(uri.toString());
            TextView nm = label((i + 1) + ". " + (uri == null
                    ? T("មិនទាន់ជ្រើស")
                    : cached != null ? cached
                    : T("ជ្រើសឯកសារហើយ ") + "..."));
            nm.setTextSize(16);
            nm.setTypeface(Typeface.DEFAULT_BOLD);
            nm.setTextColor(uri == null ? MUTED : Color.WHITE);
            nm.setPadding(dp(12), dp(10), dp(12), dp(10));
            GradientDrawable nameBg = new GradientDrawable();
            nameBg.setColor(PANEL2);
            nameBg.setCornerRadius(dp(10));
            if (uri != null) nameBg.setStroke(dp(1), CYAN);
            nm.setBackground(nameBg);
            if (uri != null) {
                requestFileName(uri, nm, (i + 1) + ". ");
            }
            // The whole name line is the pick target too, and
            // the pick button MUST have visible text (v1.21).
            nm.setClickable(true);
            nm.setContentDescription(T("ជ្រើសឯកសារទី ") + (i + 1));
            nm.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    pendingPickSlot = slot;
                    pickFile("audio/*", T("ជ្រើសឯកសារសម្លេង"));
                }
            });
            block.addView(nm, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            Button pickBtn = smallBtn(uri == null
                    ? T("ជ្រើស") : T("ប្តូរឯកសារ"),
                    T("ជ្រើសឯកសារទី ") + (i + 1),
                    new View.OnClickListener() {
                @Override public void onClick(View v) {
                    pendingPickSlot = slot;
                    pickFile("audio/*", T("ជ្រើសឯកសារសម្លេង"));
                }
            });
            pickBtn.setContentDescription(T("ជ្រើសឯកសារទី ") + (i + 1));
            GradientDrawable pickBg = new GradientDrawable();
            pickBg.setColor(PANEL2);
            pickBg.setCornerRadius(dp(10));
            pickBg.setStroke(dp(1), CYAN);
            pickBtn.setBackground(pickBg);
            pickBtn.setSingleLine(true);
            row.addView(pickBtn, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 2f));
            Button upBtn = smallBtn(T("ឡើង"), T("រំកិលឡើង"), new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (slot > 0) {
                        Uri tmp = files.get(slot - 1);
                        files.set(slot - 1, files.get(slot));
                        files.set(slot, tmp);
                        openTool(OP_MERGE, true);
                    } else toast(T("នៅលើគេហើយ"));
                }
            });
            row.addView(upBtn, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            Button downBtn = smallBtn(T("ចុះ"), T("រំកិលចុះ"), new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (slot < files.size() - 1) {
                        Uri tmp = files.get(slot + 1);
                        files.set(slot + 1, files.get(slot));
                        files.set(slot, tmp);
                        openTool(OP_MERGE, true);
                    } else toast(T("នៅក្រោមគេហើយ"));
                }
            });
            row.addView(downBtn, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            Button xBtn = smallBtn("X", T("ដកចេញពីបញ្ជី"), new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (files.size() > 2) { files.remove(slot); openTool(OP_MERGE, true); }
                    else { files.set(slot, null); openTool(OP_MERGE, true); }
                }
            });
            row.addView(xBtn, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            block.addView(row);
            c1.addView(block);
            if (uri != null) {
                double d = probeDur(uri);
                if (d > 0) totalDur += d;
                else totalUnknown = true;
            }
        }
        if (files.size() < 6) {
            c1.addView(actionButton(T("+ បន្ថែមឯកសារ"), T("បន្ថែមឯកសារទៅបញ្ជី"),
                    new View.OnClickListener() {
                @Override public void onClick(View v) {
                    files.add(null);
                    openTool(OP_MERGE, true);
                }
            }));
        }
        c1.addView(mutedLabel(T("រយៈពេលសរុបប្រហែល៖ ")
                + (totalUnknown ? fmtSec(totalDur) + " + ?"
                        : fmtSec(totalDur))));
        c1.addView(liveRow(new int[]{0, 1, 2, 3, 4, 5}, lp, liveSyncRun));
        col.addView(c1);

        LinearLayout c2 = card(T("២. បន្ថែម"));
        final SeekBar xfade = slider(c2, T("Crossfade រវាងបទ៖ %d (x0.1 វិនាទី)"), 50, 0);
        syncBox[0] = new Runnable() {
            @Override public void run() {
                lp.seqCrossfadeSec = xfade.getProgress() / 10.0;
            }
        };
        final CheckBox normalize = toggle(T("Normalize បន្ទាប់ពីភ្ជាប់"), false);
        c2.addView(normalize);
        wireNormalize(normalize, lp);
        col.addView(c2);

        final EditText nameF = outputNameField(col, "merge");
        col.addView(saveFormatButtons(new FormatAction() {
            @Override public void start(final String format) {
                if (pickedCount() < 2) { toast(T("ជ្រើសយ៉ាងតិច ២ ឯកសារសិន")); return; }
                final List<Uri> chosen = new ArrayList<Uri>();
                for (Uri u : files) if (u != null) chosen.add(u);
                final double xf = xfade.getProgress() / 10.0;
                final boolean norm = normalize.isChecked();
                final String out = outName(nameF, "merge", extFor(format));
                runJob(T("Merge ភ្ជាប់គ្នា"), new Job() {
                    @Override public List<File> run() throws Exception {
                        final int[] mergeFmt =
                                probedBestFormat(chosen, true);
                        AudioEngine.Pcm[] parts = new AudioEngine.Pcm[chosen.size()];
                        for (int i = 0; i < chosen.size(); i++) {
                            AudioEngine.Pcm decoded = AudioEngine.decode(
                                    MainActivity.this, chosen.get(i));
                            // Resample now and drop the original:
                            // peak memory stays near one output.
                            parts[i] = mergeFmt == null ? decoded
                                    : AudioEngine.resample(decoded,
                                            mergeFmt[0], mergeFmt[1]);
                        }
                        AudioEngine.Pcm result = AudioEngine.concatMany(parts, xf);
                        if (norm) result = AudioEngine.normalize(result, 0.95);
                        File f = new File(outputsDir(), out);
                        return one(writeFormat(result, f, format));
                    }
                });
            }
        }));
    }

    // ---- 4) Mix screen ----
    private void buildMixScreen(LinearLayout col) {
        final LiveDsp.Params lp = new LiveDsp.Params();
        final Runnable[] syncBox = new Runnable[1];
        final Runnable liveSyncRun = new Runnable() {
            @Override public void run() {
                if (syncBox[0] != null) syncBox[0].run();
            }
        };
        LinearLayout c1 = card(T("១. បទទាំង ២"));
        c1.addView(fileSlotRow(0, T("បទទី ១"), "audio/*", T("ជ្រើសបទទី ១")));
        c1.addView(fileSlotRow(1, T("បទទី ២"), "audio/*", T("ជ្រើសបទទី ២")));
        c1.addView(liveRow(new int[]{0, 1}, lp, liveSyncRun));
        col.addView(c1);

        LinearLayout c2 = card(T("២. កម្រិតសម្លេង និងពេលចាប់ផ្តើម"));
        final SeekBar vol1 = slider(c2, T("សម្លេងបទទី ១៖ %d%%"), 150, 100);
        final SeekBar vol2 = slider(c2, T("សម្លេងបទទី ២៖ %d%%"), 150, 100);
        final SeekBar delay = slider(c2, T("បទទី ២ ចាប់ផ្តើមយឺត៖ %d (x0.1 វិនាទី)"), 300, 0);
        syncBox[0] = new Runnable() {
            @Override public void run() {
                lp.trackGain[0] = vol1.getProgress() / 100.0;
                lp.trackGain[1] = vol2.getProgress() / 100.0;
                lp.trackDelaySec[1] = delay.getProgress() / 10.0;
            }
        };
        final CheckBox normalize = toggle(T("Normalize បន្ទាប់ពីលាយ (កុំឱ្យសម្លេងបែក)"), false);
        c2.addView(normalize);
        wireNormalize(normalize, lp);
        col.addView(c2);

        final EditText nameF = outputNameField(col, "mix");
        col.addView(saveFormatButtons(new FormatAction() {
            @Override public void start(final String format) {
                if (fileAt(0) == null || fileAt(1) == null) { toast(T("ជ្រើសបទទាំង ២ សិន")); return; }
                final double v1 = vol1.getProgress() / 100.0;
                final double v2 = vol2.getProgress() / 100.0;
                final double d = delay.getProgress() / 10.0;
                final boolean norm = normalize.isChecked();
                final String out = outName(nameF, "mix", extFor(format));
                runJob(T("Mix លាយសម្លេង"), new Job() {
                    @Override public List<File> run() throws Exception {
                        AudioEngine.Pcm result = AudioEngine.mixDelayed(
                                decodeSlot(0), decodeSlot(1), v1, v2, d);
                        if (norm) result = AudioEngine.normalize(result, 0.95);
                        File f = new File(outputsDir(), out);
                        return one(writeFormat(result, f, format));
                    }
                });
            }
        }));
    }

    // ---- 5) Insert screen ----
    private void buildInsertScreen(LinearLayout col) {
        final LiveDsp.Params lp = new LiveDsp.Params();
        lp.insertMode = true;   // true splice preview, as export
        lp.softLimitOn = false; // base/insert peaks match export
        final Runnable[] syncBox = new Runnable[1];
        final Runnable liveSyncRun = new Runnable() {
            @Override public void run() {
                if (syncBox[0] != null) syncBox[0].run();
            }
        };
        LinearLayout c1 = card(T("១. បទដើម និងបទបញ្ចូល"));
        c1.addView(fileSlotRow(0, T("បទដើម"), "audio/*", T("ជ្រើសបទដើម")));
        c1.addView(fileSlotRow(1, T("បទបញ្ចូល"), "audio/*", T("ជ្រើសបទបញ្ចូល")));
        c1.addView(liveRow(new int[]{0, 1}, lp, liveSyncRun));
        col.addView(c1);

        final double dur = sliderDurationSec(fileAt(0));
        LinearLayout c2 = card(T("២. ទីតាំងបញ្ចូល"));
        final SeekBar atSb = slider(c2, T("បញ្ចូលត្រង់៖ %d (x0.1 វិនាទី)"),
                sliderSteps(dur), 0);
        final EditText atNum = numberField("0");
        c2.addView(atNum);
        bindSecondsField(atNum, atSb);
        final SeekBar volSb = slider(c2, T("សម្លេងបទបញ្ចូល៖ %d%%"), 150, 100);
        syncBox[0] = new Runnable() {
            @Override public void run() {
                lp.trackGain[1] = volSb.getProgress() / 100.0;
                lp.insertAtSec = atSb.getProgress() / 10.0;
            }
        };
        final CheckBox fadeIns = toggle(T("Fade in/out បទបញ្ចូល"), true);
        c2.addView(fadeIns);
        lp.insertFadeSec = 0.1;
        fadeIns.setOnCheckedChangeListener(
                new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(
                    android.widget.CompoundButton b, boolean checked) {
                lp.insertFadeSec = checked ? 0.1 : 0;
            }
        });
        col.addView(c2);

        final EditText nameF = outputNameField(col, "insert");
        col.addView(saveFormatButtons(new FormatAction() {
            @Override public void start(final String format) {
                if (fileAt(0) == null || fileAt(1) == null) { toast(T("ជ្រើសបទទាំង ២ សិន")); return; }
                final double at = atSb.getProgress() / 10.0;
                final double vol = volSb.getProgress() / 100.0;
                final boolean fade = fadeIns.isChecked();
                final String out = outName(nameF, "insert", extFor(format));
                runJob(T("Insert បញ្ចូល"), new Job() {
                    @Override public List<File> run() throws Exception {
                        // Soft-limit the boosted insert like preview,
                        // never flat-top it before splicing.
                        AudioEngine.Pcm ins = AudioEngine.gainSoftLimit(decodeSlot(1), vol);
                        if (fade) ins = AudioEngine.fade(ins, 0.1, 0.1);
                        AudioEngine.Pcm result = AudioEngine.insert(decodeSlot(0), ins, at);
                        File f = new File(outputsDir(), out);
                        return one(writeFormat(result, f, format));
                    }
                });
            }
        }));
    }

    // ---- 6) Multi-track screen ----
    private void buildMultiScreen(LinearLayout col) {
        final LiveDsp.Params lp = new LiveDsp.Params();
        final Runnable[] syncBox = new Runnable[1];
        final Runnable liveSyncRun = new Runnable() {
            @Override public void run() {
                if (syncBox[0] != null) syncBox[0].run();
            }
        };
        final SeekBar[] vols = new SeekBar[4];
        final CheckBox[] mutes = new CheckBox[4];
        for (int i = 0; i < 4; i++) {
            final int slot = i;
            LinearLayout c = card(T("បទទី ") + (i + 1));
            c.addView(fileSlotRow(slot, T("បទទី ") + (i + 1), "audio/*",
                    T("ជ្រើសបទទី ") + (i + 1)));
            vols[i] = slider(c, T("សម្លេង៖ %d%%"), 150, 100);
            mutes[i] = toggle(T("បិទសម្លេងបទនេះ (Mute)"), false);
            c.addView(mutes[i]);
            col.addView(c);
        }
        LinearLayout liveCard = card(T("ចាក់ផ្ទាល់ LIVE"));
        liveCard.addView(liveRow(new int[]{0, 1, 2, 3}, lp, liveSyncRun));
        col.addView(liveCard);
        syncBox[0] = new Runnable() {
            @Override public void run() {
                for (int i = 0; i < 4; i++) {
                    lp.trackMuted[i] = mutes[i].isChecked();
                    lp.trackGain[i] = vols[i].getProgress() / 100.0;
                }
            }
        };
        for (int i = 0; i < 4; i++) {
            mutes[i].setOnCheckedChangeListener(
                    new android.widget.CompoundButton.OnCheckedChangeListener() {
                @Override public void onCheckedChanged(
                        android.widget.CompoundButton b, boolean checked) {
                    if (restoringState) return;
                    syncBox[0].run();
                    // Muted tracks are excluded from preview
                    // duration (live) and format (as export): if
                    // this mute change alters the best format of
                    // the active tracks, reload in that format.
                    if (live != null && liveParams == lp) {
                        int bestRate = 0, bestCh = 1;
                        for (int sl = 0; sl < 4; sl++) {
                            if (fileAt(sl) == null || mutes[sl].isChecked()) {
                                continue;
                            }
                            int r = probeRate(fileAt(sl));
                            if (r > bestRate) bestRate = r;
                            if (probeCh(fileAt(sl)) >= 2) {
                                bestCh = 2;
                            }
                        }
                        if (bestRate > 0
                                && (Math.min(48000, bestRate)
                                        != live.sampleRate()
                                    || bestCh != live.channelCount())) {
                            reloadLive(new int[]{0, 1, 2, 3}, lp,
                                    liveSyncRun);
                        }
                    }
                }
            });
        }
        LinearLayout c2 = card(T("បន្ថែម"));
        final CheckBox normalize = toggle(T("Normalize បន្ទាប់ពីលាយ"), false);
        c2.addView(normalize);
        wireNormalize(normalize, lp);
        col.addView(c2);

        final EditText nameF = outputNameField(col, "multitrack");
        col.addView(saveFormatButtons(new FormatAction() {
            @Override public void start(final String format) {
                final List<Integer> slots = new ArrayList<Integer>();
                final List<Double> volumes = new ArrayList<Double>();
                for (int i = 0; i < 4; i++) {
                    if (fileAt(i) != null && !mutes[i].isChecked()) {
                        slots.add(i);
                        volumes.add(vols[i].getProgress() / 100.0);
                    }
                }
                if (slots.size() < 2) { toast(T("ជ្រើសយ៉ាងតិច ២ បទ (មិន Mute) សិន")); return; }
                final boolean norm = normalize.isChecked();
                final String out = outName(nameF, "multitrack", extFor(format));
                final List<Uri> chosenUris = new ArrayList<Uri>();
                for (int sl : slots) chosenUris.add(fileAt(sl));
                runJob("Multi-track Edit", new Job() {
                    @Override public List<File> run() throws Exception {
                        final int[] multiFmt =
                                probedBestFormat(chosenUris, false);
                        AudioEngine.Pcm[] tracks = new AudioEngine.Pcm[slots.size()];
                        double[] vs = new double[slots.size()];
                        for (int i = 0; i < slots.size(); i++) {
                            AudioEngine.Pcm decoded = decodeSlot(slots.get(i));
                            tracks[i] = multiFmt == null ? decoded
                                    : AudioEngine.resample(decoded,
                                            multiFmt[0], multiFmt[1]);
                            vs[i] = volumes.get(i);
                        }
                        AudioEngine.Pcm result = AudioEngine.mixMany(tracks, vs);
                        if (norm) result = AudioEngine.normalize(result, 0.95);
                        File f = new File(outputsDir(), out);
                        return one(writeFormat(result, f, format));
                    }
                });
            }
        }));
    }

    // ---- 7) Volume Booster screen ----
    private void buildVolumeScreen(LinearLayout col) {
        final LiveDsp.Params lp = new LiveDsp.Params();
        lp.normalizeBeforeGain = true; // as export: normalize, then boost
        final Runnable[] syncBox = new Runnable[1];
        final Runnable liveSyncRun = new Runnable() {
            @Override public void run() {
                if (syncBox[0] != null) syncBox[0].run();
            }
        };
        LinearLayout c1 = card(T("១. ជ្រើសឯកសារ"));
        c1.addView(fileSlotRow(0, T("ឯកសារ"), "audio/*", T("ជ្រើសឯកសារសម្លេង")));
        c1.addView(liveRow(new int[]{0}, lp, liveSyncRun));
        col.addView(c1);

        LinearLayout c2 = card(T("២. កម្រិតសម្លេង"));
        final SeekBar gainSb = slider(c2, T("បង្កើនដល់៖ %d%%"), 300, 100);
        syncBox[0] = new Runnable() {
            @Override public void run() {
                lp.gainFactor = gainSb.getProgress() / 100.0;
            }
        };
        final CheckBox normalize = toggle(T("Normalize សិន មុនបង្កើន (សម្លេងស្មើ)"), false);
        c2.addView(normalize);
        wireNormalize(normalize, lp);
        infoText = mutedLabel(T("ចុច \"វិភាគកម្រិតសម្លេង\" ដើម្បីមើល Peak មុន/ក្រោយ។"));
        c2.addView(infoText);
        c2.addView(registerBusyView(actionButton(T("វិភាគកម្រិតសម្លេង"), T("វិភាគកម្រិតសម្លេង"),
                new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (fileAt(0) == null) { toast(T("ជ្រើសឯកសារសិន")); return; }
                if (!acquireJob()) return;
                final String opAtStart = currentOp;
                final ProgressDialog pd = showProgress("");
                safeHeavy(new Runnable() {
                    @Override public void run() {
                        String msg;
                        try {
                            AudioEngine.Pcm pcm = (live != null
                                    && liveParams == lp)
                                    ? live.trackPcm(0) : decodeSlot(0);
                            int peak = AudioEngine.peak(pcm);
                            double pct = peak * 100.0 / 32768.0;
                            msg = String.format(Locale.US,
                                    T("Peak បច្ចុប្បន្ន៖ %.0f%%  •  រយៈពេល៖ %s  •  %d Hz, %d ឆានែល"),
                                    pct, fmtSec(pcm.durationSec()), pcm.sampleRate, pcm.channels);
                        } catch (Throwable t) {
                            msg = T("វិភាគមិនបាន៖ ") + t.getMessage();
                        }
                        final String m = msg;
                        runOnUiThread(new Runnable() {
                            @Override public void run() {
                                dismissProgress(pd);
                                releaseJob();
                                if (!opAtStart.equals(currentOp)) return;
                                if (infoText != null) infoText.setText(m);
                                toast(T("វិភាគរួច"));
                            }
                        });
                    }
                });
            }
        })));
        col.addView(c2);

        final EditText nameF = outputNameField(col, "volume");
        col.addView(saveFormatButtons(new FormatAction() {
            @Override public void start(final String format) {
                if (fileAt(0) == null) { toast(T("ជ្រើសឯកសារសិន")); return; }
                final double factor = gainSb.getProgress() / 100.0;
                final boolean norm = normalize.isChecked();
                final String out = outName(nameF, "volume", extFor(format));
                runJob("Volume Booster", new Job() {
                    @Override public List<File> run() throws Exception {
                        AudioEngine.Pcm pcm = decodeSlot(0);
                        if (norm) pcm = AudioEngine.normalize(pcm, 0.95);
                        pcm = AudioEngine.gainSoftLimit(pcm, factor);
                        File f = new File(outputsDir(), out);
                        return one(writeFormat(pcm, f, format));
                    }
                });
            }
        }));
    }

    // ---- 8) Video to MP3 screen ----
    private void buildV2Mp3Screen(LinearLayout col) {
        final LiveDsp.Params lp = new LiveDsp.Params();
        lp.softLimitOn = false;
        final Runnable[] syncBox = new Runnable[1];
        final Runnable liveSyncRun = new Runnable() {
            @Override public void run() {
                if (syncBox[0] != null) syncBox[0].run();
            }
        };
        LinearLayout c1 = card(T("១. ជ្រើសវីដេអូ"));
        c1.addView(fileSlotRow(0, T("វីដេអូ"), "video/*", T("ជ្រើសវីដេអូ")));
        c1.addView(liveRow(new int[]{0}, lp, liveSyncRun));
        if (fileAt(0) != null) {
            TextView info = mutedLabel("");
            c1.addView(info);
            loadVideoInfoAsync(fileAt(0), info);
        }
        col.addView(c1);

        final double dur = sliderDurationSec(fileAt(0));
        LinearLayout c2 = card(T("២. ផ្នែកដែលយកសម្លេង (ទុកពេញ = ទាំងអស់)"));
        final SeekBar startSb = slider(c2, T("ចាប់ផ្តើម៖ %d (x0.1 វិនាទី)"),
                sliderSteps(dur), 0);
        final SeekBar endSb = slider(c2, T("បញ្ចប់៖ %d (x0.1 វិនាទី)"),
                sliderSteps(dur), sliderSteps(dur));
        LinearLayout nums = new LinearLayout(this);
        nums.setOrientation(LinearLayout.HORIZONTAL);
        final EditText startNum = numberField("0");
        final EditText endNum = numberField(
                String.format(Locale.US, "%.1f", dur));
        nums.addView(startNum, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        nums.addView(endNum, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        c2.addView(nums);
        bindSecondsField(startNum, startSb);
        bindSecondsField(endNum, endSb);
        final CheckBox normalize = toggle(T("Normalize សម្លេងដែលដកបាន"), false);
        syncBox[0] = new Runnable() {
            @Override public void run() {
                lp.loopStartSec = startSb.getProgress() / 10.0;
                lp.loopEndSec = endSb.getProgress() / 10.0;
            }
        };
        c2.addView(normalize);
        wireNormalize(normalize, lp);
        col.addView(c2);

        final EditText nameF = outputNameField(col, "audio-from-video");
        col.addView(saveFormatButtons(new FormatAction() {
            @Override public void start(final String format) {
                if (fileAt(0) == null) { toast(T("ជ្រើសវីដេអូសិន")); return; }
                final double start = startSb.getProgress() / 10.0;
                final double end = endSb.getProgress() / 10.0;
                if (end <= start) { toast(T("ពេលបញ្ចប់ ត្រូវធំជាងពេលចាប់ផ្តើម")); return; }
                final boolean norm = normalize.isChecked();
                final String out = outName(nameF, "audio-from-video", extFor(format));
                runJob("Video to MP3", new Job() {
                    @Override public List<File> run() throws Exception {
                        AudioEngine.Pcm pcm =
                                decodeRangeSlot(0, start, end);
                        if (pcm.data.length == 0) throw new Exception(T("ផ្នែកដែលជ្រើសទទេ។"));
                        if (norm) pcm = AudioEngine.normalize(pcm, 0.95);
                        File f = new File(outputsDir(), out);
                        return one(writeFormat(pcm, f, format));
                    }
                });
            }
        }));
    }

    /** Retriever off the UI thread; label filled when ready. */
    private void loadVideoInfoAsync(final Uri uri,
            final TextView label) {
        final String opAtStart = currentOp;
        safeIo(new Runnable() {
            @Override public void run() {
                String text;
                MediaMetadataRetriever r = new MediaMetadataRetriever();
                try {
                    r.setDataSource(MainActivity.this, uri);
                    String d = r.extractMetadata(
                            MediaMetadataRetriever.METADATA_KEY_DURATION);
                    String w = r.extractMetadata(
                            MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH);
                    String h = r.extractMetadata(
                            MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT);
                    double sec = d == null ? -1
                            : Long.parseLong(d) / 1000.0;
                    text = T("ព័ត៌មានវីដេអូ៖ រយៈពេល ") + fmtSec(sec)
                            + (w != null && h != null
                                    ? T("  •  ទំហំ ") + w + "x" + h : "");
                } catch (Exception e) {
                    text = T("ព័ត៌មានវីដេអូ៖ អានមិនបាន");
                } finally {
                    try { r.release(); } catch (Exception ignored) { }
                }
                final String done = text;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        if (opAtStart == null
                                ? currentOp != null
                                : !opAtStart.equals(currentOp)) return;
                        label.setText(done);
                    }
                });
            }
        });
    }

    /**
     * Photo preview: bounds + downsampled decode off the UI
     * thread (a 50 MP photo never decodes full-size), EXIF
     * orientation incl. mirroring honoured, GIF labelled as
     * first-frame only. Generation token drops stale loads.
     */
    private void loadImagePreviewAsync(final Uri uri,
            final ImageView iv, final TextView note) {
        final int gen = imageGeneration.incrementAndGet();
        final String opAtStart = currentOp;
        safeIo(new Runnable() {
            @Override public void run() {
                Bitmap bmp = null;
                boolean gif = false;
                try {
                    String mime = getContentResolver().getType(uri);
                    gif = FileLogic.isGif(mime, uri.toString());
                    BitmapFactory.Options bounds =
                            new BitmapFactory.Options();
                    bounds.inJustDecodeBounds = true;
                    InputStream in = getContentResolver()
                            .openInputStream(uri);
                    if (in != null) {
                        BitmapFactory.decodeStream(in, null, bounds);
                        in.close();
                    }
                    if (bounds.outMimeType != null) {
                        gif = gif || FileLogic.isGif(
                                bounds.outMimeType, null);
                    }
                    if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                        BitmapFactory.Options opts =
                                new BitmapFactory.Options();
                        opts.inSampleSize = FileLogic.sampleSizeFor(
                                bounds.outWidth, bounds.outHeight, 720);
                        opts.inPreferredConfig =
                                Bitmap.Config.ARGB_8888;
                        in = getContentResolver().openInputStream(uri);
                        if (in != null) {
                            bmp = BitmapFactory.decodeStream(
                                    in, null, opts);
                            in.close();
                        }
                    }
                    if (bmp != null) {
                        in = getContentResolver().openInputStream(uri);
                        if (in != null) {
                            try {
                                ExifInterface exif = new ExifInterface(in);
                                int orientation = exif.getAttributeInt(
                                        ExifInterface.TAG_ORIENTATION,
                                        ExifInterface.ORIENTATION_NORMAL);
                                int[] tr = FileLogic
                                        .exifTransform(orientation);
                                if (tr[0] != 0 || tr[1] != 0) {
                                    Matrix m = new Matrix();
                                    m.postRotate(tr[0]);
                                    if (tr[1] == 1) m.postScale(-1f, 1f);
                                    Bitmap rotated = Bitmap.createBitmap(
                                            bmp, 0, 0, bmp.getWidth(),
                                            bmp.getHeight(), m, true);
                                    if (rotated != bmp) {
                                        bmp.recycle();
                                        bmp = rotated;
                                    }
                                }
                            } catch (Exception ignored) {
                            } finally {
                                in.close();
                            }
                        }
                    }
                } catch (Exception ignored) {
                }
                final Bitmap done = bmp;
                final boolean isGif = gif;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (gen != imageGeneration.get()
                                || isFinishing() || isDestroyed()
                                || (opAtStart == null
                                        ? currentOp != null
                                        : !opAtStart.equals(currentOp))) {
                            if (done != null) done.recycle();
                            return;
                        }
                        if (done != null) iv.setImageBitmap(done);
                        if (note != null) {
                            note.setText(isGif
                                    ? T("GIF: ប្រើរូបដំបូងតែប៉ុណ្ណោះ")
                                    : "");
                        }
                    }
                });
            }
        });
    }

    // ---- 9) MP3 to Video screen ----
    private void buildMp32VScreen(LinearLayout col) {
        LinearLayout c1 = card(T("១. សម្លេង និងរូបភាព"));
        c1.addView(fileSlotRow(0, T("សម្លេង"), "audio/*", T("ជ្រើសឯកសារសម្លេង")));
        final LiveDsp.Params lp = new LiveDsp.Params();
        lp.softLimitOn = false;
        c1.addView(liveRow(new int[]{0}, lp, null));
        c1.addView(fileSlotRow(1, T("រូបភាព"), "image/*", T("ជ្រើសរូបភាព")));
        if (fileAt(1) != null) {
            ImageView iv = new ImageView(this);
            iv.setAdjustViewBounds(true);
            iv.setMaxHeight(dp(220));
            iv.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(220)));
            c1.addView(iv);
            TextView note = mutedLabel("");
            c1.addView(note);
            loadImagePreviewAsync(fileAt(1), iv, note);
        }
        col.addView(c1);

        LinearLayout c2 = card(T("២. ទំហំវីដេអូ"));
        final RadioGroup res = radioChoice(c2, new String[]{
                T("បញ្ឈរ 720 x 1280 (Reels/TikTok)"),
                T("បញ្ឈរ 1080 x 1920 (ច្បាស់ជាង)"),
                T("ផ្តេក 1280 x 720 (YouTube)"),
                T("ផ្តេក 1920 x 1080 (ច្បាស់ជាង)"),
                T("តាមទំហំរូបភាពដើម")}, 0);
        col.addView(c2);

        final EditText nameF = outputNameField(col, "video");
        col.addView(registerBusyView(smallSaveButton(T("បង្កើតវីដេអូ MP4"), new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (fileAt(0) == null) { toast(T("ជ្រើសសម្លេងសិន")); return; }
                if (fileAt(1) == null) { toast(T("ជ្រើសរូបភាពសិន")); return; }
                int[][] sizes = {{720, 1280}, {1080, 1920}, {1280, 720}, {1920, 1080}, {0, 0}};
                final int[] wh = sizes[Math.min(4, res.getCheckedRadioButtonId() - 1)];
                final String out = outName(nameF, "video", ".mp4");
                final Uri audio = fileAt(0);
                final Uri image = fileAt(1);
                runJob("MP3 to Video", new Job() {
                    @Override public List<File> run() throws Exception {
                        File temp = File.createTempFile(".tmp-", ".mp4",
                                outputsDir());
                        try {
                            VideoMaker.makeMp4(MainActivity.this, audio,
                                    image, temp, wh[0], wh[1],
                                    saveProgressListener(5, 90));
                            return one(OutputNames.moveUnique(temp,
                                    new File(outputsDir(), out)));
                        } catch (Throwable t) {
                            try { temp.delete(); } catch (Throwable ignored) { }
                            if (t instanceof Exception) throw (Exception) t;
                            throw new Exception(String.valueOf(t.getMessage()));
                        }
                    }
                });
            }
        })));
    }

    // ---- 10) Noise Remover screen ----
    private void buildNoiseScreen(LinearLayout col) {
        final LiveDsp.Params lp = new LiveDsp.Params();
        final Runnable[] syncBox = new Runnable[1];
        final Runnable liveSyncRun = new Runnable() {
            @Override public void run() {
                if (syncBox[0] != null) syncBox[0].run();
            }
        };
        lp.noiseOn = true;
        lp.softLimitOn = false; // export noiseClean does not soft-limit
        lp.normalizeMaxGain = 10.0; // capped; LivePreview tightens
                                    // to +6 dB for quiet hiss
        LinearLayout c1 = card(T("១. ជ្រើសឯកសារ"));
        c1.addView(fileSlotRow(0, T("ឯកសារ"), "audio/*", T("ជ្រើសឯកសារសម្លេង")));
        c1.addView(liveRow(new int[]{0}, lp, liveSyncRun));
        col.addView(c1);

        LinearLayout c2 = card(T("២. កម្រិតសម្អាត"));
        final RadioGroup strength = radioChoice(c2, new String[]{
                T("ស្រាល"),
                T("មធ្យម"),
                T("ខ្លាំង")}, 1);
        final CheckBox normalize = toggle(T("Normalize បន្ទាប់ពីសម្អាត"), false);
        c2.addView(normalize);
        wireNormalize(normalize, lp);
        syncBox[0] = new Runnable() {
            @Override public void run() {
                double[] levels = {0.25, 0.5, 0.85};
                lp.noiseStrength = levels[Math.min(2,
                        Math.max(0, strength.getCheckedRadioButtonId() - 1))];
            }
        };
        strength.setOnCheckedChangeListener(
                new RadioGroup.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(RadioGroup g, int id) {
                if (restoringState) return;
                double[] levels = {0.25, 0.5, 0.85};
                double lv = levels[Math.min(2, Math.max(0, id - 1))];
                lp.noiseStrength = lv;
                if (live != null && liveParams == lp)
                    live.recomputeNoiseThreshold(lv);
            }
        });
        col.addView(c2);

        final EditText nameF = outputNameField(col, "noise-clean");
        col.addView(saveFormatButtons(new FormatAction() {
            @Override public void start(final String format) {
                if (fileAt(0) == null) { toast(T("ជ្រើសឯកសារសិន")); return; }
                double[] levels = {0.25, 0.5, 0.85};
                final double s = levels[Math.min(2, strength.getCheckedRadioButtonId() - 1)];
                final boolean norm = normalize.isChecked();
                final String out = outName(nameF, "noise-clean", extFor(format));
                runJob("Noise Remover", new Job() {
                    @Override public List<File> run() throws Exception {
                        // Normalize measured post-gate with capped
                        // boost, so quiet hiss is not re-amplified.
                        AudioEngine.Pcm pcm = norm
                                ? AudioEngine.noiseCleanNormalize(
                                        decodeSlot(0), s, 0.95)
                                : AudioEngine.noiseClean(decodeSlot(0), s);
                        File f = new File(outputsDir(), out);
                        return one(writeFormat(pcm, f, format));
                    }
                });
            }
        }));
    }

    // ---- 11) Equalizer screen ----
    private SeekBar eqSlider(LinearLayout parent, final String bandLabel) {
        controlCount++;
        final TextView lab = label(bandLabel + T("៖ 0 dB"));
        parent.addView(lab);
        SeekBar sb = new SeekBar(this);
        sb.setMax(24);
        sb.setProgress(12);
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                lab.setText(bandLabel + T("៖ ") + (p - 12) + " dB");
            }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { toast(lab.getText().toString()); }
        });
        parent.addView(sb);
        return sb;
    }

    private void buildEqScreen(LinearLayout col) {
        final LiveDsp.Params lp = new LiveDsp.Params();
        final Runnable[] syncBox = new Runnable[1];
        final Runnable liveSyncRun = new Runnable() {
            @Override public void run() {
                if (syncBox[0] != null) syncBox[0].run();
            }
        };
        lp.eqOn = true;
        LinearLayout c1 = card(T("១. ជ្រើសឯកសារ"));
        c1.addView(fileSlotRow(0, T("ឯកសារ"), "audio/*", T("ជ្រើសឯកសារសម្លេង")));
        c1.addView(liveRow(new int[]{0}, lp, liveSyncRun));
        col.addView(c1);

        LinearLayout c2 = card(T("២. កែប្រេកង់ (-12 ដល់ +12 dB)"));
        final String[] bands = {T("60 Hz បាសជ្រៅ"), T("230 Hz បាស"), T("910 Hz កណ្តាល"),
                T("3.6 kHz ច្បាស់"), T("14 kHz ខ្ពស់")};
        final double[] bandFreqs = {60, 230, 910, 3600, 14000};
        // Bands at/above Nyquist for this file are disabled and
        // labelled "—" instead of silently boosting a lower
        // frequency; export/preview skip them the same way.
        final int srcRate = fileAt(0) == null ? -1 : probeRate(fileAt(0));
        final boolean[] bandEnabled = new boolean[5];
        final SeekBar[] eq = new SeekBar[5];
        for (int i = 0; i < 5; i++) {
            bandEnabled[i] = srcRate <= 0 || bandFreqs[i] < srcRate / 2.0;
            eq[i] = eqSlider(c2, bandEnabled[i]
                    ? bands[i] : bands[i] + " —");
            eq[i].setEnabled(bandEnabled[i]);
            if (!bandEnabled[i]) eq[i].setAlpha(0.4f);
        }
        syncBox[0] = new Runnable() {
            @Override public void run() {
                for (int i = 0; i < 5; i++)
                    lp.eqDb[i] = bandEnabled[i]
                            ? eq[i].getProgress() - 12 : 0;
            }
        };
        final int[][] presets = {
                {0, 0, 0, 0, 0},          // Flat
                {8, 6, 0, 2, 4},          // Bass
                {-4, -2, 5, 6, 3},        // Vocal
                {-2, 0, 2, 6, 9},         // Treble
        };
        final String[] presetNames = {"Flat", "Bass", "Vocal", "Treble"};
        LinearLayout prow = new LinearLayout(this);
        prow.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < presets.length; i++) {
            final int idx = i;
            prow.addView(smallBtn(presetNames[i], T("ដាក់ Preset ") + presetNames[i],
                    new View.OnClickListener() {
                public void onClick(View v) {
                    for (int b = 0; b < 5; b++) {
                        if (bandEnabled[b]) {
                            eq[b].setProgress(presets[idx][b] + 12);
                        }
                    }
                }
            }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        c2.addView(prow);
        final CheckBox normalize = toggle(T("Normalize បន្ទាប់ពីកែ (កុំឱ្យសម្លេងបែក)"), false);
        c2.addView(normalize);
        wireNormalize(normalize, lp);
        col.addView(c2);

        final EditText nameF = outputNameField(col, "equalizer");
        col.addView(saveFormatButtons(new FormatAction() {
            @Override public void start(final String format) {
                if (fileAt(0) == null) { toast(T("ជ្រើសឯកសារសិន")); return; }
                final double[] gains = new double[5];
                for (int i = 0; i < 5; i++) {
                    gains[i] = bandEnabled[i]
                            ? eq[i].getProgress() - 12 : 0;
                }
                final boolean norm = normalize.isChecked();
                final String out = outName(nameF, "equalizer", extFor(format));
                runJob("Equalizer", new Job() {
                    @Override public List<File> run() throws Exception {
                        AudioEngine.Pcm pcm = AudioEngine.equalizer(decodeSlot(0), gains);
                        if (norm) pcm = AudioEngine.normalize(pcm, 0.95);
                        File f = new File(outputsDir(), out);
                        return one(writeFormat(pcm, f, format));
                    }
                });
            }
        }));
    }

    // ---- 12) Text to Audio screen ----
    // One save at a time, serialized: slider re-speak and preview
    // never hijack the utterance listener mid-save, long text is
    // chunked under the engine limit, and onPause never orphans
    // a synthesis (ttsSaving guards every stop).
    private static final class TtsSave {
        String format;
        File out;
        String opAtStart;
        final List<File> parts = new ArrayList<File>();
        int expected;
        int done;
        boolean finished;
    }
    private TtsSave ttsSave;
    private final Handler ttsHandler = new Handler(Looper.getMainLooper());
    private Runnable ttsTimeout;

    private void initTts() {
        if (tts != null) return;
        ttsReady = false;
        tts = new TextToSpeech(this, new TextToSpeech.OnInitListener() {
            @Override public void onInit(int status) {
                ttsReady = status == TextToSpeech.SUCCESS;
                if (ttsReady && tts != null) {
                    tts.setOnUtteranceProgressListener(
                            new UtteranceProgressListener() {
                        @Override public void onStart(String id) { }
                        @Override public void onDone(String id) {
                            onTtsUtteranceDone(id, true);
                        }
                        @Override public void onError(String id) {
                            onTtsUtteranceDone(id, false);
                        }
                        @Override public void onError(String id,
                                int errorCode) {
                            onTtsUtteranceDone(id, false);
                        }
                    });
                }
                if (ttsStatus != null && OP_TTS.equals(currentOp)) {
                    ttsStatus.setText(ttsReady
                            ? T("ម៉ាស៊ីនអានអត្ថបទ (TTS) រួចរាល់")
                            : T("ទូរស័ព្ទនេះគ្មានម៉ាស៊ីនអានអត្ថបទ (TTS) ទេ — សូមដំឡើង Google Text-to-Speech ពី Play Store។"));
                }
            }
        });
    }

    /** Failed init is retryable, not a dead screen. */
    private void retryTts() {
        if (ttsSaving) return;
        if (tts != null) {
            try { tts.shutdown(); } catch (Exception ignored) { }
            tts = null;
        }
        ttsReady = false;
        initTts();
        if (ttsStatus != null) {
            ttsStatus.setText(T("កំពុងរៀបចំម៉ាស៊ីនអានអត្ថបទ…"));
        }
    }

    private int ttsChunkLimit() {
        int limit = 3500;
        try {
            limit = Math.min(limit,
                    TextToSpeech.getMaxSpeechInputLength());
        } catch (Exception ignored) { }
        return Math.max(200, limit);
    }

    private void speakTts(String text) {
        if (tts == null || !ttsReady || ttsSaving) return;
        stopPlayer();
        requestAudioFocus();
        List<String> chunks = FileLogic.chunkText(text, ttsChunkLimit());
        for (int i = 0; i < chunks.size(); i++) {
            tts.speak(chunks.get(i),
                    i == 0 ? TextToSpeech.QUEUE_FLUSH
                            : TextToSpeech.QUEUE_ADD,
                    null, "tts-preview-" + i);
        }
    }

    private void onTtsUtteranceDone(final String id, boolean ok) {
        if (id == null || !id.startsWith("tts-save-")) {
            if (id != null && id.startsWith("tts-preview-")) {
                // Focus released by stop/completion paths.
            }
            return;
        }
        runOnUiThread(new Runnable() {
            @Override public void run() {
                TtsSave save = ttsSave;
                if (save == null || save.finished) return;
                if (!ok) {
                    finishTtsSave(save, T("បង្កើតឯកសារសម្លេងមិនបានទេ — សាកអត្ថបទខ្លីជាង ឬភាសាផ្សេង។"));
                    return;
                }
                save.done++;
                updateSaveProgressPhase(5, 85,
                        save.done, save.expected);
                armTtsTimeout(save);
                if (save.done >= save.expected) {
                    convertTtsSave(save);
                }
            }
        });
    }

    private void armTtsTimeout(final TtsSave save) {
        if (ttsTimeout != null) ttsHandler.removeCallbacks(ttsTimeout);
        ttsTimeout = new Runnable() {
            @Override public void run() {
                if (ttsSave == save && !save.finished) {
                    if (tts != null) {
                        try { tts.stop(); } catch (Exception ignored) { }
                    }
                    finishTtsSave(save, T("បង្កើតឯកសារសម្លេងមិនបានទេ — សាកអត្ថបទខ្លីជាង ឬភាសាផ្សេង។"));
                }
            }
        };
        ttsHandler.postDelayed(ttsTimeout, 90000);
    }

    /** Join chunk WAVs and write the chosen format off-UI. */
    private void convertTtsSave(final TtsSave save) {
        safeHeavy(new Runnable() {
            @Override public void run() {
                String err = null;
                File actual = save.out;
                try {
                    if (save.parts.size() == 1
                            && !"mp3".equals(save.format)) {
                        actual = OutputNames.moveUnique(
                                save.parts.get(0), save.out);
                    } else {
                        AudioEngine.Pcm[] pcms =
                                new AudioEngine.Pcm[save.parts.size()];
                        for (int i = 0; i < pcms.length; i++) {
                            pcms[i] = AudioEngine.decode(
                                    MainActivity.this,
                                    Uri.fromFile(save.parts.get(i)));
                        }
                        AudioEngine.Pcm joined =
                                AudioEngine.concatMany(pcms, 0);
                        actual = writeFormat(joined, save.out,
                                save.format);
                    }
                    if (!copyToMediaStore(actual)) {
                        err = T("រក្សាទុកទៅឯកសារមិនបានទេ");
                    }
                } catch (Throwable t) {
                    err = t.getMessage();
                } finally {
                    for (File part : save.parts) {
                        try { part.delete(); } catch (Exception ignored) { }
                    }
                }
                final File doneFile = actual;
                final String e2 = err;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (e2 != null) {
                            finishTtsSave(save, e2);
                            return;
                        }
                        endSaveProgress();
                        save.finished = true;
                        ttsSave = null;
                        ttsSaving = false;
                        if (ttsTimeout != null) {
                            ttsHandler.removeCallbacks(ttsTimeout);
                        }
                        releaseJob();
                        int action = FileLogic.jobCompletion(
                                save.opAtStart != null
                                        && save.opAtStart.equals(currentOp),
                                isFinishing() || isDestroyed());
                        if (action == FileLogic.JOB_SILENT) return;
                        if (action == FileLogic.JOB_TOAST) {
                            toast(T("រក្សាទុកហើយ៖ ")
                                    + doneFile.getName());
                            if (outputsView.getVisibility()
                                    == View.VISIBLE) {
                                refreshOutputs();
                            }
                            return;
                        }
                        showSavedPanel(one(doneFile));
                    }
                });
            }
        });
    }

    private void finishTtsSave(TtsSave save, String error) {
        if (save.finished) return;
        save.finished = true;
        for (File part : save.parts) {
            try { part.delete(); } catch (Exception ignored) { }
        }
        if (ttsSave == save) ttsSave = null;
        ttsSaving = false;
        if (ttsTimeout != null) ttsHandler.removeCallbacks(ttsTimeout);
        endSaveProgress();
        releaseJob();
        if (!isFinishing() && !isDestroyed()) toast(error);
    }

    private String[] languageOptions() {
        String[] o = new String[10];
        for (int i = 0; i < 10; i++) o[i] = Strings.NATIVE[i] + " (" + Strings.ENGLISH[i] + ")";
        return o;
    }

    private java.util.Locale ttsLocale(RadioGroup lang) {
        int idx = lang.getCheckedRadioButtonId() - 1;
        if (idx < 0 || idx > 9) idx = 0;
        return Strings.locale(idx);
    }

    private boolean applyTtsSettings(RadioGroup lang, SeekBar pitch, SeekBar speed) {
        if (tts == null || !ttsReady) {
            toast(T("ម៉ាស៊ីនអានអត្ថបទមិនទាន់រួច ឬគ្មានលើទូរស័ព្ទនេះទេ"));
            return false;
        }
        int r = tts.setLanguage(ttsLocale(lang));
        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
            toast(T("ទូរស័ព្ទនេះគ្មានសម្លេងអានភាសានេះទេ — សាកភាសាអង់គ្លេស ឬដំឡើងសម្លេងក្នុង Settings > Text-to-Speech។"));
            return false;
        }
        // Truthful 25-200%: slider progress maps via FileLogic.
        tts.setPitch(FileLogic.ttsPercent(pitch.getProgress()) / 100f);
        tts.setSpeechRate(FileLogic.ttsPercent(speed.getProgress()) / 100f);
        return true;
    }

    /** Pitch/speed slider: progress 0-175 = 25-200%, label true. */
    private SeekBar ttsSlider(LinearLayout parent, final String fmt) {
        controlCount++;
        final TextView lab = label(String.format(Locale.US, fmt, 100));
        parent.addView(lab);
        SeekBar sb = new SeekBar(this);
        sb.setMax(FileLogic.TTS_MAX_PERCENT - FileLogic.TTS_MIN_PERCENT);
        sb.setProgress(FileLogic.ttsProgress(100));
        sb.setTag(new Object[]{lab, fmt});
        sb.setOnSeekBarChangeListener(
                new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p,
                    boolean fromUser) {
                lab.setText(String.format(Locale.US, fmt,
                        FileLogic.ttsPercent(p)));
            }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { }
        });
        parent.addView(sb);
        return sb;
    }

    private void buildTtsScreen(LinearLayout col) {
        initTts();
        LinearLayout c1 = card(T("១. សរសេរអត្ថបទ"));
        controlCount++;
        final EditText text = new EditText(this);
        text.setHint(T("សរសេរអត្ថបទនៅទីនេះ… ឧ. សួស្តី Lyly"));
        text.setHintTextColor(0xFF6E7BB0);
        text.setTextColor(Color.WHITE);
        text.setMinLines(4);
        text.setGravity(Gravity.TOP);
        c1.addView(text);
        ttsStatus = mutedLabel(ttsReady ? T("ម៉ាស៊ីនអានអត្ថបទ (TTS) រួចរាល់")
                : T("កំពុងរៀបចំម៉ាស៊ីនអានអត្ថបទ…"));
        c1.addView(ttsStatus);
        if (!ttsReady) {
            c1.addView(smallBtn(T("សាកម្តងទៀត"), T("សាកម្តងទៀត"),
                    new View.OnClickListener() {
                @Override public void onClick(View v) { retryTts(); }
            }));
        }
        col.addView(c1);

        LinearLayout c2 = card(T("២. ភាសា និងសម្លេង"));
        final RadioGroup lang = radioChoice(c2, languageOptions(), Strings.lang);
        final SeekBar pitch = ttsSlider(c2, T("កម្ពស់សម្លេង Pitch៖ %d%%"));
        final SeekBar speed = ttsSlider(c2, T("ល្បឿនអាន Speed៖ %d%%"));
        // Re-speak instantly on release, but never during a save
        // (that corrupted the synthesis before).
        SeekBar.OnSeekBarChangeListener ttsLive =
                new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int pr,
                                                  boolean fromUser) {
                try {
                    Object[] tag = (Object[]) sb.getTag();
                    ((TextView) tag[0]).setText(String.format(
                            Locale.US, (String) tag[1],
                            FileLogic.ttsPercent(pr)));
                } catch (Exception ignored) { }
            }
            @Override public void onStartTrackingTouch(SeekBar sb) { }
            @Override public void onStopTrackingTouch(SeekBar sb) {
                if (ttsSaving || restoringState) return;
                String t = text.getText().toString().trim();
                if (!t.isEmpty() && applyTtsSettings(lang, pitch, speed)) {
                    speakTts(t);
                }
            }
        };
        pitch.setOnSeekBarChangeListener(ttsLive);
        speed.setOnSeekBarChangeListener(ttsLive);
        col.addView(c2);

        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        btns.addView(actionButton(T("ស្តាប់សាក"), T("អានអត្ថបទសាក"), new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (ttsSaving) return;
                String t = text.getText().toString().trim();
                if (t.isEmpty()) { toast(T("សរសេរអត្ថបទសិន")); return; }
                if (!applyTtsSettings(lang, pitch, speed)) return;
                speakTts(t);
            }
        }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        btns.addView(actionButton(T("|| ឈប់អាន"), T("ឈប់អាន"), new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (tts != null && !ttsSaving) tts.stop();
                abandonAudioFocus();
                toast(T("ឈប់អានហើយ"));
            }
        }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        col.addView(btns);

        final EditText nameF = outputNameField(col, "text-to-audio");
        col.addView(saveFormatButtons(new FormatAction() {
            @Override public void start(final String format) {
                if (ttsSaving) return;
                final String t = text.getText().toString().trim();
                if (t.isEmpty()) { toast(T("សរសេរអត្ថបទសិន")); return; }
                if (!applyTtsSettings(lang, pitch, speed)) return;
                // v1.19 save gate, same as runJob exports.
                saveWithAd(new Runnable() {
                    @Override public void run() {
                        startTtsSave(format, t, nameF);
                    }
                });
            }
        }));
    }

    private void startTtsSave(final String format, final String t,
                              final EditText nameF) {
                if (!acquireJob()) return;
                beginSaveProgress();
                busy(T("Text to Audio បង្កើតឯកសារសម្លេង"));
                stopPlayer();
                List<String> chunks = FileLogic.chunkText(
                        t, ttsChunkLimit());
                TtsSave save = new TtsSave();
                save.format = format;
                save.out = new File(outputsDir(),
                        outName(nameF, "text-to-audio", extFor(format)));
                save.opAtStart = currentOp;
                save.expected = chunks.size();
                ttsSave = save;
                ttsSaving = true;
                armTtsTimeout(save);
                for (int i = 0; i < chunks.size(); i++) {
                    File part = new File(outputsDir(),
                            "tts-tmp-" + stamp() + "-" + i + ".wav");
                    save.parts.add(part);
                    int r = tts.synthesizeToFile(chunks.get(i), null,
                            part, "tts-save-" + i);
                    if (r != TextToSpeech.SUCCESS) {
                        finishTtsSave(save,
                                T("ចាប់ផ្តើមបង្កើតសម្លេងមិនបានទេ"));
                        return;
                    }
                }
    }

    // ---- 13) Speech to Text screen ----
    private void buildSttScreen(LinearLayout col) {
        LinearLayout c1 = card(T("១. និយាយចូលមីក្រូហ្វូន"));
        final RadioGroup lang = radioChoice(c1, languageOptions(), Strings.lang);
        sttStatus = mutedLabel(SpeechRecognizer.isRecognitionAvailable(this)
                ? T("ចុចប៊ូតុងមីក្រូ រួចនិយាយភ្លាមៗ។")
                : T("ទូរស័ព្ទនេះគ្មានសេវាបំប្លែងសម្លេងជាអត្ថបទទេ — សូមដំឡើង/បើក Google voice typing។"));
        c1.addView(sttStatus);
        c1.addView(actionButton(T("ចាប់ផ្តើមនិយាយ"), T("បើកមីក្រូហ្វូនស្តាប់សម្លេង"),
                new View.OnClickListener() {
            @Override public void onClick(View v) {
                ensureMicPermission(new Runnable() {
                    @Override public void run() { startRecognition(lang); }
                });
            }
        }));
        c1.addView(actionButton(T("|| ឈប់ស្តាប់"), T("ឈប់ស្តាប់សម្លេង"), new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (recognizer != null) {
                    try { recognizer.stopListening(); }
                    catch (Exception ignored) { }
                }
                sttListening = false;
                toast(T("ឈប់ស្តាប់ហើយ"));
            }
        }));
        col.addView(c1);

        LinearLayout c2 = card(T("២. អត្ថបទដែលបាន (កែបាន)"));
        controlCount++;
        sttResult = new EditText(this);
        sttResult.setHint(T("អត្ថបទនឹងបង្ហាញនៅទីនេះ…"));
        sttResult.setHintTextColor(0xFF6E7BB0);
        sttResult.setTextColor(Color.WHITE);
        sttResult.setMinLines(5);
        sttResult.setGravity(Gravity.TOP);
        c2.addView(sttResult);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.addView(smallBtn(T("ចម្លង"), T("ចម្លងអត្ថបទ"), new View.OnClickListener() {
            @Override public void onClick(View v) {
                String t = sttResult.getText().toString();
                if (t.trim().isEmpty()) { toast(T("មិនទាន់មានអត្ថបទទេ")); return; }
                ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                cm.setPrimaryClip(ClipData.newPlainText("speech", t));
                toast(T("ចម្លងហើយ"));
            }
        }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(smallBtn(T("ចែករំលែក"), T("ចែករំលែកអត្ថបទ"), new View.OnClickListener() {
            @Override public void onClick(View v) {
                String t = sttResult.getText().toString();
                if (t.trim().isEmpty()) { toast(T("មិនទាន់មានអត្ថបទទេ")); return; }
                Intent i = new Intent(Intent.ACTION_SEND);
                i.setType("text/plain");
                i.putExtra(Intent.EXTRA_TEXT, t);
                try { startActivity(Intent.createChooser(i, T("ចែករំលែកអត្ថបទ"))); }
                catch (Exception e) { toast(T("ចែករំលែកមិនបានទេ")); }
            }
        }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(smallBtn(T("លុបអត្ថបទ"), T("លុបអត្ថបទ"), new View.OnClickListener() {
            @Override public void onClick(View v) { sttResult.setText(""); toast(T("លុបហើយ")); }
        }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        c2.addView(row);
        col.addView(c2);

        LinearLayout c3 = card(T("៣. ឯកសារសម្លេង (ចាក់ស្តាប់)"));
        c3.addView(fileSlotRow(0, T("ឯកសារ"), "audio/*", T("ជ្រើសឯកសារសម្លេង")));
        LiveDsp.Params sttLp = new LiveDsp.Params();
        sttLp.softLimitOn = false;
        c3.addView(liveRow(new int[]{0}, sttLp, null));
        col.addView(c3);

        final EditText nameF = outputNameField(col, "speech-text");
        col.addView(registerBusyView(smallSaveButton(T("រក្សាទុកជាឯកសារអត្ថបទ"), new View.OnClickListener() {
            @Override public void onClick(View v) {
                final String t = sttResult.getText().toString();
                if (t.trim().isEmpty()) { toast(T("មិនទាន់មានអត្ថបទទេ")); return; }
                final String out = outName(nameF, "speech-text", ".txt");
                runJob(T("Speech to Text រក្សាទុកអត្ថបទ"), new Job() {
                    @Override public List<File> run() throws Exception {
                        File f = new File(outputsDir(), out);
                        return one(OutputNames.writeUnique(f,
                                new OutputNames.Writer() {
                            @Override public void write(File temp)
                                    throws Exception {
                                FileOutputStream os =
                                        new FileOutputStream(temp);
                                try {
                                    os.write(t.getBytes("UTF-8"));
                                } finally {
                                    os.close();
                                }
                            }
                        }));
                    }
                });
            }
        })));
    }

    private void startRecognition(RadioGroup lang) {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            toast(T("ទូរស័ព្ទនេះគ្មានសេវាបំប្លែងសម្លេងជាអត្ថបទទេ — សូមដំឡើង/បើក Google voice typing។"));
            return;
        }
        stopPlayer();
        if (tts != null && !ttsSaving) {
            try { tts.stop(); } catch (Exception ignored) { }
        }
        stopRecognition();
        requestAudioFocus();
        recognizer = SpeechRecognizer.createSpeechRecognizer(this);
        sttListening = true;
        recognizer.setRecognitionListener(new RecognitionListener() {
            @Override public void onReadyForSpeech(Bundle params) {
                if (sttStatus != null) sttStatus.setText(T("កំពុងស្តាប់… និយាយបានហើយ"));
            }
            @Override public void onBeginningOfSpeech() { }
            @Override public void onRmsChanged(float rmsdB) { }
            @Override public void onBufferReceived(byte[] buffer) { }
            @Override public void onEndOfSpeech() {
                if (sttStatus != null) sttStatus.setText(T("កំពុងបំប្លែងជាអត្ថបទ…"));
            }
            @Override public void onError(int error) {
                sttListening = false;
                // Specific, short reason per error kind.
                String msg;
                switch (FileLogic.sttErrorKind(error)) {
                    case FileLogic.STT_PERMISSION:
                        msg = T("មិនបានអនុញ្ញាតមីក្រូហ្វូនទេ។"); break;
                    case FileLogic.STT_NETWORK:
                        msg = T("ត្រូវការអ៊ីនធឺណិតសម្រាប់បំប្លែងសម្លេង។"); break;
                    case FileLogic.STT_LANGUAGE:
                        msg = T("ភាសានេះមិនគាំទ្រលើទូរស័ព្ទនេះទេ សាកភាសាអង់គ្លេស។"); break;
                    case FileLogic.STT_NO_MATCH:
                        msg = T("ស្តាប់មិនច្បាស់ទេ សាកនិយាយម្តងទៀត។"); break;
                    case FileLogic.STT_TIMEOUT:
                        msg = T("មិនឮសម្លេងទេ សាកម្តងទៀត។"); break;
                    case FileLogic.STT_BUSY:
                        msg = T("សេវាសម្លេងរវល់ សាកម្តងទៀត។"); break;
                    case FileLogic.STT_MIC:
                        msg = T("មីក្រូហ្វូនមានបញ្ហា សាកម្តងទៀត។"); break;
                    default:
                        msg = T("មានបញ្ហា (កូដ ") + error + T(") សាកម្តងទៀត។");
                }
                if (OP_STT.equals(currentOp)) {
                    if (sttStatus != null) sttStatus.setText(msg);
                    toast(msg);
                }
            }
            @Override public void onResults(Bundle results) {
                sttListening = false;
                ArrayList<String> list = results.getStringArrayList(
                        SpeechRecognizer.RESULTS_RECOGNITION);
                if (list != null && !list.isEmpty() && sttResult != null) {
                    String prev = sttResult.getText().toString();
                    sttResult.setText(prev.isEmpty() ? list.get(0) : prev + " " + list.get(0));
                    if (sttStatus != null) sttStatus.setText(T("រួចហើយ និយាយបន្ថែមបានទៀត។"));
                    toast(T("បំប្លែងរួច"));
                }
            }
            @Override public void onPartialResults(Bundle partial) {
                ArrayList<String> list = partial.getStringArrayList(
                        SpeechRecognizer.RESULTS_RECOGNITION);
                if (list != null && !list.isEmpty() && sttStatus != null) {
                    sttStatus.setText(T("កំពុងស្តាប់៖ ") + list.get(0));
                }
            }
            @Override public void onEvent(int eventType, Bundle params) { }
        });
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        int langIdx = lang.getCheckedRadioButtonId() - 1;
        if (langIdx < 0 || langIdx > 9) langIdx = 0;
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE,
                Strings.locale(langIdx).toLanguageTag());
        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
        try {
            recognizer.startListening(i);
            busy("");
        } catch (Exception e) {
            sttListening = false;
            toast(T("ចាប់ផ្តើមស្តាប់មិនបានទេ៖ ") + e.getMessage());
        }
    }

    // ---- 14) Voice Changer screen ----
    private void buildVoiceScreen(LinearLayout col) {
        final LiveDsp.Params lp = new LiveDsp.Params();
        final Runnable[] syncBox = new Runnable[1];
        final Runnable liveSyncRun = new Runnable() {
            @Override public void run() {
                if (syncBox[0] != null) syncBox[0].run();
            }
        };
        LinearLayout c1 = card(T("១. ជ្រើសឯកសារ"));
        c1.addView(fileSlotRow(0, T("ឯកសារ"), "audio/*", T("ជ្រើសឯកសារសម្លេង")));
        c1.addView(liveRow(new int[]{0}, lp, liveSyncRun));
        col.addView(c1);

        LinearLayout c2 = card(T("២. ជ្រើសសម្លេងថ្មី"));
        final RadioGroup effect = radioChoice(c2, new String[]{
                "Deep",
                "Chipmunk",
                "Robot",
                "Echo",
                "Reverb"}, 0);
        final SeekBar strength = slider(c2, T("កម្រិតប្តូរ៖ %d%%"), 100, 60);
        syncBox[0] = new Runnable() {
            @Override public void run() {
                lp.voiceFx = effect.getCheckedRadioButtonId() - 1;
                lp.voiceStrength = strength.getProgress() / 100.0;
            }
        };
        final CheckBox normalize = toggle(T("Normalize បន្ទាប់ពីប្តូរ"), false);
        c2.addView(normalize);
        wireNormalize(normalize, lp);
        col.addView(c2);

        final EditText nameF = outputNameField(col, "voice-changed");
        col.addView(saveFormatButtons(new FormatAction() {
            @Override public void start(final String format) {
                if (fileAt(0) == null) { toast(T("ជ្រើសឯកសារសិន")); return; }
                final int fx = effect.getCheckedRadioButtonId() - 1;
                final double s = strength.getProgress() / 100.0;
                final boolean norm = normalize.isChecked();
                final String out = outName(nameF, "voice-changed", extFor(format));
                runJob(T("Voice Changer ប្តូរសម្លេង"), new Job() {
                    @Override public List<File> run() throws Exception {
                        AudioEngine.Pcm pcm = decodeSlot(0);
                        if (fx == 0) pcm = AudioEngine.pitchShift(pcm, 1.0 - 0.45 * s);
                        else if (fx == 1) pcm = AudioEngine.pitchShift(pcm, 1.0 + 0.9 * s);
                        else if (fx == 2) pcm = AudioEngine.ringModulate(pcm, 30 + 70 * s, LiveDsp.robotMix(s));
                        else if (fx == 3) pcm = AudioEngine.echo(pcm, 0.25, LiveDsp.echoFeedback(s), LiveDsp.echoWet(s));
                        else pcm = AudioEngine.reverb(pcm, s);
                        if (norm) pcm = AudioEngine.normalize(pcm, 0.95);
                        File f = new File(outputsDir(), out);
                        return one(writeFormat(pcm, f, format));
                    }
                });
            }
        }));
    }

    // ---- 15) Recorder screen ----
    // Records to rec-*.part.m4a (never listed/deletable while
    // recording; process death leaves a marked partial that
    // startup cleanup removes), renamed to rec-*.m4a only on a
    // clean stop. Leaving the screen / pausing / rotating
    // finalizes and saves; max duration + storage limits stop
    // cleanly with a short message.
    private void buildRecorderScreen(LinearLayout col) {
        LinearLayout c1 = card(T("ថតសម្លេងថ្មី"));
        recTimerText = new TextView(this);
        recTimerText.setText(recording ? recTimerLabel() : "00:00");
        recTimerText.setTextColor(Color.WHITE);
        recTimerText.setTextSize(36);
        recTimerText.setTypeface(Typeface.DEFAULT_BOLD);
        recTimerText.setGravity(Gravity.CENTER);
        c1.addView(recTimerText);
        recLevelBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        recLevelBar.setMax(100);
        recLevelBar.setProgress(0);
        c1.addView(recLevelBar);
        c1.addView(mutedLabel(T("កម្រិតសម្លេងមីក្រូ (រំកិលពេលនិយាយ)")));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.addView(actionButton(T("ថត"), T("ចាប់ផ្តើមថតសម្លេង"), new View.OnClickListener() {
            @Override public void onClick(View v) {
                ensureMicPermission(new Runnable() {
                    @Override public void run() { startRecording(); }
                });
            }
        }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(actionButton(T("|| ផ្អាក/បន្ត"), T("ផ្អាក ឬបន្តថត"), new View.OnClickListener() {
            @Override public void onClick(View v) { pauseResumeRecording(); }
        }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(actionButton(T("ឈប់"), T("ឈប់ថត និងរក្សាទុក"), new View.OnClickListener() {
            @Override public void onClick(View v) { stopRecording(); }
        }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        c1.addView(row);
        col.addView(c1);

        LinearLayout c2 = card(T("សម្លេងដែលថតហើយ"));
        col.addView(c2);
        loadRecordingsAsync(c2);
    }

    /** Recordings list off the UI thread; .part files excluded. */
    private void loadRecordingsAsync(final LinearLayout container) {
        final String opAtStart = currentOp;
        safeIo(new Runnable() {
            @Override public void run() {
                final List<File> recs = recordings();
                final List<long[]> meta = new ArrayList<long[]>();
                for (File f : recs) {
                    meta.add(new long[]{f.length(), f.lastModified()});
                }
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        if (opAtStart == null
                                ? currentOp != null
                                : !opAtStart.equals(currentOp)) return;
                        if (recs.isEmpty()) {
                            container.addView(mutedLabel(T("មិនទាន់មានសម្លេងថតទេ។ ចុច ថត សិន។")));
                        }
                        SimpleDateFormat fmt = new SimpleDateFormat(
                                "dd/MM/yyyy HH:mm",
                                Strings.locale(Strings.lang));
                        for (int i = 0; i < recs.size(); i++) {
                            final File f = recs.get(i);
                            long[] m = meta.get(i);
                            LinearLayout r = new LinearLayout(
                                    MainActivity.this);
                            r.setOrientation(LinearLayout.VERTICAL);
                            r.setPadding(0, dp(6), 0, dp(6));
                            r.addView(label(f.getName() + "\n"
                                    + (m[0] / 1024) + " KB • "
                                    + fmt.format(new Date(m[1]))));
                            LinearLayout btns = new LinearLayout(
                                    MainActivity.this);
                            btns.setOrientation(LinearLayout.HORIZONTAL);
                            btns.addView(smallBtn(T("ចាក់"), T("ចាក់ ") + f.getName(), new View.OnClickListener() {
                                @Override public void onClick(View v) { playPreview(SimpleFileProvider.uriFor(f), 0); }
                            }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                            btns.addView(smallBtn("Trim", T("យកទៅកាត់ Trim"), new View.OnClickListener() {
                                @Override public void onClick(View v) {
                                    List<Uri> trimSlots = slotsFor(OP_TRIM);
                                    trimSlots.clear();
                                    trimSlots.add(SimpleFileProvider.uriFor(f));
                                    openTool(OP_TRIM, true);
                                }
                            }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                            btns.addView(smallBtn(T("ចែករំលែក"), T("ចែករំលែក ") + f.getName(), new View.OnClickListener() {
                                @Override public void onClick(View v) { shareFile(f); }
                            }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                            btns.addView(smallBtn(T("លុប"), T("លុប ") + f.getName(), new View.OnClickListener() {
                                @Override public void onClick(View v) {
                                    confirmDeleteRecording(f);
                                }
                            }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                            r.addView(btns);
                            container.addView(r);
                        }
                    }
                });
            }
        });
    }

    private void confirmDeleteRecording(final File f) {
        if (recording && recFile != null && f.getName().equals(
                FileLogic.recordingFinalName(recFile.getName()))) {
            toast(T("កំពុងថតហើយ"));
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(T("លុប"))
                .setMessage(f.getName() + "\n"
                        + T("លុបសម្លេងថតនេះមែនទេ?"))
                .setPositiveButton(T("លុប"),
                        new android.content.DialogInterface
                                .OnClickListener() {
                    @Override public void onClick(
                            android.content.DialogInterface d, int w) {
                        safeIo(new Runnable() {
                            @Override public void run() {
                                deleteMediaStoreCopy(f);
                                final boolean gone = !f.exists()
                                        || f.delete();
                                runOnUiThread(new Runnable() {
                                    @Override public void run() {
                                        toast(gone ? T("លុបហើយ")
                                                : T("លុបមិនបានទេ"));
                                        if (gone && OP_REC.equals(
                                                currentOp)) {
                                            openTool(OP_REC, true);
                                        }
                                    }
                                });
                            }
                        });
                    }
                })
                .setNegativeButton(T("បោះបង់"), null)
                .show();
    }

    private List<File> recordings() {
        List<File> list = new ArrayList<File>();
        File[] all = outputsDir().listFiles();
        if (all != null) {
            for (File f : all) {
                if (f.isFile() && f.getName().startsWith("rec-")
                        && !FileLogic.isTempFile(f.getName())
                        && f.length() > 2048) {
                    list.add(f);
                }
            }
        }
        Collections.sort(list, new Comparator<File>() {
            @Override public int compare(File a, File b) {
                return Long.compare(b.lastModified(), a.lastModified());
            }
        });
        return list;
    }

    private long recElapsedMs() {
        long ms = System.currentTimeMillis() - recStartMs
                - recPausedTotalMs;
        if (recPaused) ms -= (System.currentTimeMillis()
                - recPauseStartMs);
        return Math.max(0, ms);
    }

    private String recTimerLabel() {
        long sec = recElapsedMs() / 1000;
        return String.format(Locale.US, "%02d:%02d", sec / 60, sec % 60);
    }

    private long freeBytes() {
        try {
            return outputsDir().getUsableSpace();
        } catch (Exception e) {
            return -1;
        }
    }

    private final Runnable recTicker = new Runnable() {
        @Override public void run() {
            if (!recording) return;
            if (recTimerText != null && OP_REC.equals(currentOp)) {
                recTimerText.setText(recTimerLabel());
            }
            if (recLevelBar != null && recorder != null && !recPaused) {
                try {
                    int amp = recorder.getMaxAmplitude();
                    recLevelBar.setProgress(Math.min(100, amp * 100 / 32767));
                } catch (Exception ignored) { }
            }
            int reason = FileLogic.recordingStopReason(
                    recElapsedMs(), freeBytes());
            if (reason == 1) {
                toast(T("ថតដល់ពេលកំណត់ បានរក្សាទុកហើយ"));
                finalizeRecording(true);
                return;
            }
            if (reason == 2) {
                toast(T("ទំហំផ្ទុកជិតពេញ បានឈប់ថត"));
                finalizeRecording(true);
                return;
            }
            recHandler.postDelayed(this, 250);
        }
    };

    private void startRecording() {
        if (recording) { toast(T("កំពុងថតហើយ")); return; }
        if (!FileLogic.canStartRecording(freeBytes())) {
            toast(T("ទំហំផ្ទុកមិនគ្រប់សម្រាប់ថតទេ"));
            return;
        }
        stopPlayer();
        stopRecognition();
        if (tts != null && !ttsSaving) {
            try { tts.stop(); } catch (Exception ignored) { }
        }
        requestAudioFocus();
        File finalFile = OutputNames.uniqueFile(outputsDir(),
                "rec-" + stamp() + ".m4a");
        recFile = new File(outputsDir(),
                FileLogic.recordingPartName(finalFile.getName()));
        try {
            recorder = new MediaRecorder();
            recorder.setAudioSource(MediaRecorder.AudioSource.MIC);
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            recorder.setAudioEncodingBitRate(128000);
            recorder.setAudioSamplingRate(44100);
            recorder.setMaxDuration((int) FileLogic.MAX_RECORD_MS);
            long free = freeBytes();
            if (free > 0) {
                recorder.setMaxFileSize(Math.max(1024 * 1024,
                        free - FileLogic.KEEP_FREE_BYTES));
            }
            recorder.setOnErrorListener(
                    new MediaRecorder.OnErrorListener() {
                @Override public void onError(MediaRecorder mr,
                        int what, int extra) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (recording) {
                                toast(T("ថតមានបញ្ហា មិនបានរក្សាទុកទេ"));
                                finalizeRecording(false);
                            }
                        }
                    });
                }
            });
            recorder.setOnInfoListener(
                    new MediaRecorder.OnInfoListener() {
                @Override public void onInfo(MediaRecorder mr,
                        int what, int extra) {
                    if (what == MediaRecorder
                                    .MEDIA_RECORDER_INFO_MAX_DURATION_REACHED
                            || what == MediaRecorder
                                    .MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED) {
                        runOnUiThread(new Runnable() {
                            @Override public void run() {
                                if (recording) {
                                    finalizeRecording(true);
                                }
                            }
                        });
                    }
                }
            });
            recorder.setOutputFile(recFile.getAbsolutePath());
            recorder.prepare();
            recorder.start();
            recording = true;
            recPaused = false;
            recPausedTotalMs = 0;
            recStartMs = System.currentTimeMillis();
            recHandler.post(recTicker);
        } catch (Exception e) {
            toast(T("ចាប់ផ្តើមថតមិនបានទេ៖ ") + e.getMessage());
            if (recorder != null) { try { recorder.release(); } catch (Exception ignored) { } recorder = null; }
            if (recFile != null) { recFile.delete(); recFile = null; }
            recording = false;
            abandonAudioFocus();
        }
    }

    private void pauseResumeRecording() {
        if (!recording || recorder == null) { toast(T("មិនទាន់ចាប់ផ្តើមថតទេ")); return; }
        try {
            if (recPaused) {
                recorder.resume();
                recPausedTotalMs += System.currentTimeMillis() - recPauseStartMs;
                recPaused = false;
                toast(T("បន្តថត…"));
            } else {
                recorder.pause();
                recPauseStartMs = System.currentTimeMillis();
                recPaused = true;
                if (recLevelBar != null) recLevelBar.setProgress(0);
                toast(T("ផ្អាកថតហើយ ||"));
            }
        } catch (Exception e) {
            toast(T("ផ្អាក/បន្តមិនបានទេ៖ ") + e.getMessage());
        }
    }

    private void stopRecording() {
        if (!recording || recorder == null) { toast(T("មិនទាន់ចាប់ផ្តើមថតទេ")); return; }
        finalizeRecording(true);
    }

    /**
     * Stop, validate, rename .part -> final, copy to MediaStore
     * off-UI. Failed/empty/too-short recordings are deleted and
     * never listed. feedback=false during onDestroy (the saved
     * file is listed when the screen returns).
     */
    private void finalizeRecording(boolean feedback) {
        finalizeRecording(feedback, feedback);
    }

    private void finalizeRecording(boolean feedback,
            boolean rebuild) {
        if (!recording && recorder == null) return;
        long elapsed = recElapsedMs();
        File part = recFile;
        boolean stopped = false;
        try {
            if (recorder != null) recorder.stop();
            stopped = true;
        } catch (Exception ignored) {
        } finally {
            if (recorder != null) {
                try { recorder.release(); } catch (Exception ignored) { }
                recorder = null;
            }
            recording = false;
            recPaused = false;
            recHandler.removeCallbacks(recTicker);
            if (recLevelBar != null) recLevelBar.setProgress(0);
            abandonAudioFocus();
        }
        recFile = null;
        File saved = null;
        if (stopped && part != null && FileLogic.recordingUsable(
                part.length(), elapsed)) {
            File dest = OutputNames.uniqueFile(outputsDir(),
                    FileLogic.recordingFinalName(part.getName()));
            if (part.renameTo(dest)) saved = dest;
        }
        if (saved != null) {
            final File done = saved;
            safeIo(new Runnable() {
                @Override public void run() {
                    if (!copyToMediaStore(done)) {
                        runOnUiThread(new Runnable() {
                            @Override public void run() {
                                if (!isFinishing() && !isDestroyed()) {
                                    toast(T("រក្សាទុកទៅឯកសារមិនបានទេ"));
                                }
                            }
                        });
                    }
                }
            });
            if (feedback && !isFinishing() && !isDestroyed()) {
                toast(T("រក្សាទុកសម្លេងថតហើយ ") + done.getName());
            }
        } else {
            if (part != null) {
                try { part.delete(); } catch (Exception ignored) { }
            }
            if (feedback && !isFinishing() && !isDestroyed()) {
                toast(T("ថតខ្លីពេក មិនបានរក្សាទុកទេ"));
            }
        }
        if (rebuild && OP_REC.equals(currentOp)
                && !isFinishing() && !isDestroyed()) {
            openTool(OP_REC, true);
        }
    }

    // ---- 16) Convert to WAV screen ----
    // ---- 17) Sound Mastering screen ----
    /** Slider in 0.5 dB steps with a truthful dB label:
     *  value = offsetDb + progress * 0.5. */
    private SeekBar sliderDb(LinearLayout parent, final String label,
                             int max, int progress, final double offsetDb) {
        controlCount++;
        final TextView lab = label(String.format(Locale.US,
                "%s: %+.1f dB", label, offsetDb + progress * 0.5));
        parent.addView(lab);
        SeekBar sb = new SeekBar(this);
        sb.setMax(max);
        sb.setProgress(progress);
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p,
                                                  boolean fromUser) {
                lab.setText(String.format(Locale.US,
                        "%s: %+.1f dB", label, offsetDb + p * 0.5));
            }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { }
        });
        parent.addView(sb);
        return sb;
    }

    private void buildMasteringScreen(LinearLayout col) {
        final LiveDsp.Params lp = new LiveDsp.Params();
        final Runnable[] syncBox = new Runnable[1];
        final Runnable liveSyncRun = new Runnable() {
            @Override public void run() {
                if (syncBox[0] != null) syncBox[0].run();
            }
        };
        lp.masterOn = true;
        LinearLayout c1 = card(T("១. ជ្រើសឯកសារ"));
        c1.addView(fileSlotRow(0, T("ឯកសារ"), "*/*", T("ជ្រើសឯកសារសម្លេង ឬវីដេអូ")));
        c1.addView(liveRow(new int[]{0}, lp, liveSyncRun));
        col.addView(c1);

        LinearLayout c2 = card("Preset");
        final RadioGroup preset = radioChoice(c2, new String[]{
                "Loud", "Clear",
                "Warm", "Punchy"}, 1);

        LinearLayout c3 = card("EQ / Comp / Limiter");
        // All dB sliders are 0.5 dB steps; labels show real dB.
        final SeekBar loudSb = sliderDb(c3, "Loudness", 36, 20, -24);
        final SeekBar ceilSb = sliderDb(c3, "Limiter ceiling", 12, 10, -6);
        final SeekBar widthSb = slider(c3, "Width: %d%%", 200, 100);
        final SeekBar bassSb = sliderDb(c3, "Bass", 48, 22, -12);
        final SeekBar trebSb = sliderDb(c3, "Treble", 48, 32, -12);
        final SeekBar compSb = slider(c3, "Comp: %d%%", 100, 40);
        final SeekBar deEssSb = slider(c3, "De-esser: %d%%", 100, 50);
        // No Normalize toggle: loudness target + limiter ceiling
        // are measured and honoured together (plan), preview=export.
        syncBox[0] = new Runnable() {
            @Override public void run() {
                lp.masterBassDb = -12 + bassSb.getProgress() * 0.5;
                lp.masterTrebDb = -12 + trebSb.getProgress() * 0.5;
                lp.masterWidth = widthSb.getProgress() / 100.0;
                lp.masterCeilingDb = -6 + ceilSb.getProgress() * 0.5;
                lp.masterTargetDb = -24 + loudSb.getProgress() * 0.5;
                // Measured plan gain; target moves apply at once.
                lp.masterGainDb = masterPlanGain
                        + (lp.masterTargetDb - masterPlanTarget);
                lp.masterCorrectionDb = masterPlanCorrection;
                lp.masterComp = compSb.getProgress() / 100.0;
                lp.masterDeEss = deEssSb.getProgress() / 100.0;
                if (live != null && liveParams == lp)
                    scheduleMasterPlan(lp);
            }
        };
        final boolean[] applyingAuto = new boolean[1];
        // Preset radio applies immediately, live during playback.
        preset.setOnCheckedChangeListener(
                new RadioGroup.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(RadioGroup g, int id) {
                if (restoringState || applyingAuto[0]) return;
                // {loud, ceil, width, bass, treb, comp, deEss} sliders
                int[][] presets = {
                        {28, 10, 110, 30, 28, 70, 30},   // Loud -10dB
                        {20, 10, 100, 22, 32, 40, 50},   // Clear -14dB
                        {16, 8, 90, 32, 20, 35, 20},    // Warm -16dB
                        {24, 10, 120, 36, 26, 65, 35}};  // Punchy -12dB
                int[] v = presets[Math.min(3, Math.max(0, id - 1))];
                loudSb.setProgress(v[0]); ceilSb.setProgress(v[1]);
                widthSb.setProgress(v[2]); bassSb.setProgress(v[3]);
                trebSb.setProgress(v[4]); compSb.setProgress(v[5]);
                deEssSb.setProgress(v[6]);
                liveSyncRun.run();
            }
        });

        // Auto: on-device analysis chooses settings, then plays.
        // Single decode: the analyzed PCM is the preview PCM.
        LinearLayout aiCard = card("Auto");
        final TextView aiResult = mutedLabel("");
        aiCard.addView(aiResult);
        aiCard.addView(registerBusyView(actionButton(
                "Sound Mastering", "Sound Mastering",
                new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (fileAt(0) == null) { toast(T("ជ្រើសឯកសារសិន")); return; }
                if (!acquireJob()) return;
                final String opAtStart = currentOp;
                final boolean reuse = live != null && liveParams == lp;
                if (live != null && !reuse) stopLive();
                final ProgressDialog pd = showProgress("");
                safeHeavy(new Runnable() {
                    @Override public void run() {
                        try {
                            final AudioEngine.Pcm pcm = reuse
                                    ? live.trackPcm(0)
                                    : AudioEngine.decodeLimited(
                                            MainActivity.this, fileAt(0),
                                            LivePreview.MAX_MINUTES * 60);
                            final AudioEngine.AiMaster a =
                                    AudioEngine.aiAnalyze(pcm);
                            final String[] presetNames = {
                                    "Loud", "Clear", "Warm", "Punchy"};
                            runOnUiThread(new Runnable() {
                                @Override public void run() {
                                    dismissProgress(pd);
                                    releaseJob();
                                    if (isFinishing() || isDestroyed()
                                            || !opAtStart.equals(currentOp))
                                        return;
                                    applyingAuto[0] = true;
                                    preset.check(a.preset + 1);
                                    loudSb.setProgress((int) Math.round(
                                            (a.targetDb + 24) * 2));
                                    ceilSb.setProgress((int) Math.round(
                                            (a.ceilingDb + 6) * 2));
                                    widthSb.setProgress((int) Math.round(
                                            a.width * 100));
                                    bassSb.setProgress((int) Math.round(
                                            (a.bassDb + 12) * 2));
                                    trebSb.setProgress((int) Math.round(
                                            (a.trebleDb + 12) * 2));
                                    compSb.setProgress((int) Math.round(
                                            a.comp * 100));
                                    deEssSb.setProgress((int) Math.round(
                                            a.deEss * 100));
                                    applyingAuto[0] = false;
                                    aiResult.setText(presetNames[a.preset]);
                                    // Done -> listen immediately.
                                    liveSyncRun.run();
                                    if (reuse) {
                                        startLive(new int[]{0}, lp,
                                                liveSyncRun, -1);
                                    } else {
                                        startLiveWithPcm(new int[]{0},
                                                new AudioEngine.Pcm[]{pcm},
                                                new int[]{0}, lp,
                                                liveSyncRun, -1);
                                    }
                                }
                            });
                        } catch (final Throwable t) {
                            runOnUiThread(new Runnable() {
                                @Override public void run() {
                                    dismissProgress(pd);
                                    releaseJob();
                                    if (!opAtStart.equals(currentOp)) return;
                                    aiResult.setText(T("វិភាគមិនបានទេ៖ ")
                                            + t.getMessage());
                                    toast(T("វិភាគមិនបានទេ៖ ")
                                            + t.getMessage());
                                }
                            });
                        }
                    }
                });
            }
        })));
        col.addView(aiCard);
        col.addView(c2);
        col.addView(c3);

        LinearLayout c4 = card("Peak / Loudness");
        final TextView analysis = mutedLabel("");
        c4.addView(analysis);
        c4.addView(registerBusyView(actionButton(
                "Peak / Loudness", "Peak / Loudness",
                new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (fileAt(0) == null) { toast(T("ជ្រើសឯកសារសិន")); return; }
                if (!acquireJob()) return;
                final String opAtStart = currentOp;
                final ProgressDialog pd = showProgress("");
                safeHeavy(new Runnable() {
                    @Override public void run() {
                        String msg;
                        try {
                            AudioEngine.Pcm pcm = (live != null
                                    && liveParams == lp)
                                    ? live.trackPcm(0) : decodeSlot(0);
                            msg = String.format(Locale.US,
                                    T("Peak៖ %.1f dBFS\nLoudness (RMS)៖ %.1f dBFS\nរយៈពេល៖ %s"),
                                    AudioEngine.peakDbfs(pcm),
                                    AudioEngine.rmsDbfs(pcm),
                                    fmtSec(pcm.durationSec()));
                        } catch (Throwable t) {
                            msg = T("វិភាគមិនបានទេ៖ ") + t.getMessage();
                        }
                        final String m = msg;
                        runOnUiThread(new Runnable() {
                            @Override public void run() {
                                dismissProgress(pd);
                                releaseJob();
                                if (!opAtStart.equals(currentOp)) return;
                                analysis.setText(m);
                                toast(T("វិភាគរួចហើយ"));
                            }
                        });
                    }
                });
            }
        })));
        col.addView(c4);

        final EditText nameF = outputNameField(col, "mastered");
        col.addView(saveFormatButtons(new FormatAction() {
            @Override public void start(final String format) {
                if (fileAt(0) == null) { toast(T("ជ្រើសឯកសារសិន")); return; }
                final double target = -24 + loudSb.getProgress() * 0.5;
                final double ceil = -6 + ceilSb.getProgress() * 0.5;
                final double width = widthSb.getProgress() / 100.0;
                final double bass = -12 + bassSb.getProgress() * 0.5;
                final double treb = -12 + trebSb.getProgress() * 0.5;
                final double comp = compSb.getProgress() / 100.0;
                final double deEss = deEssSb.getProgress() / 100.0;
                final String out = outName(nameF, "mastered", extFor(format));
                runJob("Sound Mastering", new Job() {
                    @Override public List<File> run() throws Exception {
                        AudioEngine.Pcm pcm = AudioEngine.soundMastering(
                                decodeSlot(0), bass, treb, width, target, ceil,
                                comp, deEss);
                        File f = new File(outputsDir(), out);
                        return one(writeFormat(pcm, f, format));
                    }
                });
            }
        }));
    }


    private void buildWavScreen(LinearLayout col) {
        final LiveDsp.Params lp = new LiveDsp.Params();
        lp.softLimitOn = false; // preview = converted result
        final Runnable[] syncBox = new Runnable[1];
        final Runnable liveSyncRun = new Runnable() {
            @Override public void run() {
                if (syncBox[0] != null) syncBox[0].run();
            }
        };
        LinearLayout c1 = card(T("១. ជ្រើសឯកសារ"));
        c1.addView(fileSlotRow(0, T("ឯកសារ"), "*/*", T("ជ្រើសឯកសារសម្លេង ឬវីដេអូ")));
        c1.addView(liveRow(new int[]{0}, lp, liveSyncRun));
        col.addView(c1);

        final double dur = fileAt(0) == null ? -1
                : probeDur(fileAt(0));
        LinearLayout c2 = card(T("២. ទម្រង់ WAV ចេញ"));
        final int[] rates = {16000, 22050, 44100, 48000};
        final RadioGroup rate = radioChoice(c2, new String[]{
                T("16,000 Hz — ឯកសារតូច (សម្លេងនិយាយ)"),
                T("22,050 Hz — មធ្យម"),
                T("44,100 Hz — ស្តង់ដារតន្ត្រី"),
                T("48,000 Hz — វីដេអូ/អាជីព")}, 2);
        final RadioGroup chans = radioChoice(c2, new String[]{
                T("Stereo — ២ ឆានែល"), T("Mono — ១ ឆានែល (តូចជាង)")}, 0);
        final TextView estimate = mutedLabel("");
        c2.addView(estimate);
        // Preview plays the converted format, not the original.
        syncBox[0] = new Runnable() {
            @Override public void run() {
                lp.forceRate = rates[Math.min(3,
                        Math.max(0, rate.getCheckedRadioButtonId() - 1))];
                lp.forceChannels = chans.getCheckedRadioButtonId() == 1
                        ? 2 : 1;
            }
        };
        syncBox[0].run();
        Runnable updateEstimate = new Runnable() {
            @Override public void run() {
                if (fileAt(0) == null) {
                    estimate.setText(T("ទំហំប៉ាន់ស្មាន៖ ជ្រើសឯកសារសិន"));
                } else if (dur <= 0) {
                    estimate.setText("?");
                } else {
                    int r = rates[Math.min(3, rate.getCheckedRadioButtonId() - 1)];
                    int ch = chans.getCheckedRadioButtonId() == 1 ? 2 : 1;
                    double mb = dur * r * ch * 2 / 1048576.0;
                    estimate.setText(String.format(Locale.US,
                            T("ទំហំប៉ាន់ស្មាន៖ %.1f MB (រយៈពេល %s)"), mb, fmtSec(dur)));
                }
            }
        };
        RadioGroup.OnCheckedChangeListener formatChanged =
                new RadioGroup.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(RadioGroup g, int id) {
                RadioButton rb = (RadioButton) g.findViewById(id);
                if (rb != null && !restoringState)
                    toast(T("ជ្រើស៖ ") + rb.getText());
                updateEstimate.run();
                syncBox[0].run();
                if (!restoringState && live != null && liveParams == lp
                        && (live.sampleRate() != lp.forceRate
                            || live.channelCount() != lp.forceChannels)) {
                    reloadLive(new int[]{0}, lp, liveSyncRun);
                }
            }
        };
        rate.setOnCheckedChangeListener(formatChanged);
        chans.setOnCheckedChangeListener(formatChanged);
        updateEstimate.run();
        col.addView(c2);

        final EditText nameF = outputNameField(col, "converted");
        // WAV only here: an MP3 button on the Convert-to-WAV
        // screen (with a WAV size estimate) was misleading.
        col.addView(saveWavButton(new FormatAction() {
            @Override public void start(final String format) {
                if (fileAt(0) == null) { toast(T("ជ្រើសឯកសារសិន")); return; }
                final int r = rates[Math.min(3, rate.getCheckedRadioButtonId() - 1)];
                final int ch = chans.getCheckedRadioButtonId() == 1 ? 2 : 1;
                final String out = outName(nameF, "converted", ".wav");
                runJob("Convert to WAV", new Job() {
                    @Override public List<File> run() throws Exception {
                        AudioEngine.Pcm pcm = AudioEngine.resample(decodeSlot(0), r, ch);
                        File f = new File(outputsDir(), out);
                        return one(writeFormat(pcm, f, "wav"));
                    }
                });
            }
        }));
    }

    // ------------------------------------------------------------------
    // MediaStore copy (every output, verified)
    // ------------------------------------------------------------------
    /**
     * Copy to Music/Movies/Downloads AudioEditor. Background
     * threads only. Re-copying the same file replaces the old
     * copy instead of accumulating duplicates. Text goes to
     * Downloads (the audio collection rejects .txt silently);
     * before Android 10 there is no Downloads collection, so
     * the app-folder copy stays primary for .txt.
     */
    /** Copy + verify, one retry. False = short error to user. */
    private boolean copyToMediaStore(File f) {
        if (f == null || !f.exists() || f.length() == 0) return false;
        if (copyToMediaStoreOnce(f)) return true;
        return copyToMediaStoreOnce(f);
    }

    private boolean copyToMediaStoreOnce(File f) {
        try {
            int kind = FileLogic.mediaCollectionFor(f.getName());
            if (kind == FileLogic.COLLECTION_DOWNLOADS
                    && Build.VERSION.SDK_INT < 29) {
                return false; // no Downloads collection pre-10
            }
            deleteMediaStoreCopy(f); // replace, never duplicate
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, f.getName());
            v.put(MediaStore.MediaColumns.MIME_TYPE, mimeFor(f));
            if (Build.VERSION.SDK_INT >= 29) {
                String folder = kind == FileLogic.COLLECTION_VIDEO
                        ? "Movies"
                        : kind == FileLogic.COLLECTION_DOWNLOADS
                                ? "Download" : "Music";
                v.put(MediaStore.MediaColumns.RELATIVE_PATH,
                        folder + "/AudioEditor");
                v.put(MediaStore.MediaColumns.IS_PENDING, 1);
            }
            Uri collection = kind == FileLogic.COLLECTION_VIDEO
                    ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                    : kind == FileLogic.COLLECTION_DOWNLOADS
                            ? MediaStore.Downloads.EXTERNAL_CONTENT_URI
                            : MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
            Uri uri = getContentResolver().insert(collection, v);
            if (uri == null) return false;
            // Remember the copy so Outputs delete removes it too.
            prefs().edit().putString("ms_uri_" + f.getName(),
                    uri.toString()).apply();
            OutputStream os = null;
            FileInputStream in = null;
            try {
                os = getContentResolver().openOutputStream(uri);
                if (os == null) throw new java.io.IOException("no stream");
                in = new FileInputStream(f);
                byte[] buf = new byte[65536];
                int n;
                long written = 0;
                while ((n = in.read(buf)) > 0) {
                    os.write(buf, 0, n);
                    written += n;
                    if (saveInProgress) {
                        updateSaveProgressPhase(90, 99,
                                written, f.length());
                    }
                }
                os.flush();
                if (written != f.length()) {
                    throw new java.io.IOException("short copy");
                }
            } catch (Throwable t) {
                try { getContentResolver().delete(uri, null, null); } catch (Throwable ignored) { }
                throw t;
            } finally {
                if (in != null) try { in.close(); } catch (Exception ignored) { }
                if (os != null) try { os.close(); } catch (Exception ignored) { }
            }
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues done = new ContentValues();
                done.put(MediaStore.MediaColumns.IS_PENDING, 0);
                if (getContentResolver().update(uri, done,
                        null, null) <= 0) {
                    return false;
                }
            }
            return true;
        } catch (Throwable t) {
            Log.d("AudioEditorFiles", "MediaStore copy failed: " + t);
            return false;
        }
    }
}
