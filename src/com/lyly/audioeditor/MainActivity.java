package com.lyly.audioeditor;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaMetadataRetriever;
import android.media.MediaRecorder;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Debug;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.text.InputType;
import android.view.Gravity;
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
import java.io.OutputStream;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;

/**
 * Audio Editor for Lyly, v1.12: real Google AdMob ads
 * (banner top / interstitial / rewarded 3 = PRO 24h) and
 * Play Billing PRO subscription pro_monthly ($2/month).
 * Google TEST ad IDs until Lyly's real IDs (AdsConfig).
 * Every button press shows visible T("កំពុងធ្វើ…") feedback.
 */
public class MainActivity extends Activity {

    private static final int REQ_PICK = 1001;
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

    // Current tool screen state
    private String currentOp;
    private final List<Uri> files = new ArrayList<Uri>(); // slots, may contain nulls
    private int pendingPickSlot = -1;
    private MediaPlayer player;
    // v1.15 live preview (real-time DSP while playing)
    private LivePreview live;
    private LiveDsp.Params liveParams;
    private Runnable liveSync;
    private String liveKey;
    private SeekBar liveSeek;
    private TextView livePos;
    private final Handler liveHandler = new Handler(Looper.getMainLooper());
    private WaveView waveView;
    private TextView infoText;

    // v1.3 Creative state
    private TextToSpeech tts;
    private boolean ttsReady;
    private TextView ttsStatus;
    private SpeechRecognizer recognizer;
    private EditText sttResult;
    private TextView sttStatus;
    private MediaRecorder recorder;
    private File recFile;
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
    private FrameLayout bannerContainer;
    private String proPrice; // formatted price from Play
    private boolean billingUserAction; // toast only for user taps
    private String pendingOp; // feature waiting behind the Free-plan ad

    // v1.11 Watch Ads: ads completed in the current 3-ad run
    private int watchAdsWatched = 0;

    private String T(String khmer) { return Strings.t(khmer); }

    private SharedPreferences prefs() {
        return getSharedPreferences("audio_editor", MODE_PRIVATE);
    }

    private String accountEmail() {
        return prefs().getString("acct_email", "");
    }

    /** PRO only with a valid HMAC tag: editing prefs cannot grant PRO. */
    private boolean isPro() {
        SharedPreferences pf = prefs();
        if (Security.proSubValid(accountEmail(),
                pf.getString("pro_sub_tag", ""))) return true;
        long until = pf.getLong("pro_until_ms", 0L);
        return until > System.currentTimeMillis()
                && Security.proValid(until, accountEmail(),
                        pf.getString("pro_hmac", ""));
    }

    /** Valid PRO expiry for display (0 when missing/tampered). */
    private long validProUntil() {
        long until = prefs().getLong("pro_until_ms", 0L);
        return Security.proValid(until, accountEmail(),
                prefs().getString("pro_hmac", "")) ? until : 0L;
    }

    private boolean accountIntegrityOk() {
        if (!hasAccount()) return true;
        SharedPreferences pf = prefs();
        return Security.accountValid(pf.getString("acct_name", ""),
                pf.getString("acct_email", ""), pf.getString("acct_salt", ""),
                pf.getString("acct_hash", ""), pf.getString("acct_hmac", ""));
    }

    private SharedPreferences.Editor stampAccount(
            SharedPreferences.Editor ed, String name, String email,
            String salt, String hash) {
        return ed.putString("acct_hmac",
                Security.accountTag(name, email, salt, hash));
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
        long until = pf.getLong("pro_until_ms", 0L);
        if (until > System.currentTimeMillis()
                && pf.getString("pro_hmac", "").isEmpty()) {
            ed.putString("pro_hmac", Security.proTag(until, accountEmail()));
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
     * Hacker protection checks at launch: repackaged APK
     * (signature mismatch) is blocked; debugger/root warn.
     */
    private void runSecurityChecks() {
        if (!Security.certMatches(signingCertSha256())) {
            new AlertDialog.Builder(this)
                    .setTitle(T("ការពារសុវត្ថិភាព"))
                    .setMessage(T("កម្មវិធីនេះត្រូវបានកែប្រែ (ហត្ថលេខាមិនត្រូវ)។ សូមដំឡើងកម្មវិធីដើមរបស់ Lyly វិញ។"))
                    .setCancelable(false)
                    .setPositiveButton(T("យល់ហើយ"),
                            new android.content.DialogInterface.OnClickListener() {
                        @Override public void onClick(
                                android.content.DialogInterface d, int w) {
                            finish();
                        }
                    })
                    .show();
            return;
        }
        StringBuilder warn = new StringBuilder();
        if (Debug.isDebuggerConnected() || Debug.waitingForDebugger()) {
            warn.append(T("រកឃើញ Debugger — កម្មវិធីអាចមិនមានសុវត្ថិភាព។"));
        }
        if (looksRooted()) {
            if (warn.length() > 0) warn.append("\n");
            warn.append(T("ទូរស័ព្ទនេះអាចមាន Root — ទិន្នន័យគណនីអាចមិនមានសុវត្ថិភាព។"));
        }
        if (warn.length() > 0) {
            new AlertDialog.Builder(this)
                    .setTitle(T("ការពារសុវត្ថិភាព"))
                    .setMessage(warn.toString())
                    .setPositiveButton(T("យល់ហើយ"), null)
                    .show();
        }
    }

    private boolean isLoggedIn() {
        return prefs().getBoolean("acct_logged_in", false)
                && prefs().getString("acct_email", "").length() > 0;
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
        migrateSecurity();
        Strings.lang = prefs().getInt("app_language", 0);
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
        subtitle.setText(T("កម្មវិធីកែសម្លេង របស់ Lyly"));
        subtitle.setTextColor(MUTED);
        subtitle.setTextSize(13);
        subtitle.setPadding(dp(16), 0, dp(16), dp(8));
        subtitleView = subtitle;
        root.addView(subtitle);

        bannerView = makeAdBanner();
        root.addView(bannerView);

        content = new FrameLayout(this);
        createView = buildCreateView();
        outputsView = buildOutputsView();
        content.addView(createView);
        content.addView(outputsView);
        outputsView.setVisibility(View.GONE);
        root.addView(content, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        bottom.setBackgroundColor(PANEL);
        bottom.setPadding(dp(8), dp(6), dp(8), dp(10));
        navCreate = navButton(T(" Create\nបង្កើត"));
        navOutputs = navButton(T(" Outputs\nឯកសារ"));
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

        setContentView(root);
        updateProBadge();
        runSecurityChecks();
        restoreState(savedInstanceState);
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
        } else if ("settings".equals(currentOp) || "watchads".equals(currentOp)) {
            showSettingsScreen();
        } else if (currentOp != null) {
            openTool(currentOp, true);
        } else {
            goHome();
        }
    }

    private Button navButton(String text) {
        controlCount++;
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(14);
        b.setBackgroundColor(Color.TRANSPARENT);
        return b;
    }

    private void setShellVisible(boolean visible) {
        int vis = visible ? View.VISIBLE : View.GONE;
        if (headerView != null) headerView.setVisibility(vis);
        if (subtitleView != null) subtitleView.setVisibility(vis);
        if (bottomView != null) bottomView.setVisibility(vis);
        if (bannerView != null) {
            bannerView.setVisibility(visible && !isPro()
                    ? View.VISIBLE : View.GONE);
        }
    }

    private void showLanguageScreen() {
        // While gated (no account / logged out) keep shell hidden so
        // header buttons cannot bypass the account gate.
        setShellVisible(gateState() == Account.GATE_ENTER);
        stopPlayer();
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
            b.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Strings.lang = idx;
                    prefs().edit().putInt("app_language", idx).apply();
                    toast(T("បានប្តូរភាសាហើយ"));
                    recreate();
                }
            });
            col.addView(b);
        }
        toolView = sv;
        content.addView(toolView);
    }

    private void goHome() {
        pendingOp = null;
        ensureAdsAndBilling();
        setShellVisible(true);
        langFromAuth = false;
        stopPlayer();
        currentOp = null;
        if (toolView != null) { content.removeView(toolView); toolView = null; }
        createView.setVisibility(View.VISIBLE);
        outputsView.setVisibility(View.GONE);
        navCreate.setTextColor(CYAN);
        navOutputs.setTextColor(0xFF8A93B8);
    }

    private void showOutputs() {
        stopPlayer();
        if (toolView != null) { content.removeView(toolView); toolView = null; }
        currentOp = null;
        createView.setVisibility(View.GONE);
        outputsView.setVisibility(View.VISIBLE);
        navCreate.setTextColor(0xFF8A93B8);
        navOutputs.setTextColor(CYAN);
        refreshOutputs();
    }

    @Override
    public void onBackPressed() {
        if ("auth_create".equals(currentOp) || "auth_login".equals(currentOp)) {
            super.onBackPressed(); // cannot enter app without account
        } else if ("language".equals(currentOp) && langFromAuth
                && gateState() != Account.GATE_ENTER) {
            busy(T("ត្រឡប់ទៅទំព័រដើម"));
            showAuthScreen(gateState() == Account.GATE_LOGIN);
        } else if ("watchads".equals(currentOp)) {
            busy(T("ត្រឡប់ទៅការកំណត់"));
            if (watchAdsWatched < WatchAds.REQUIRED) {
                toast(String.format(Locale.US,
                        T("មើលបាន %d/3 Ads — មិនទាន់បាន PRO ទេ ត្រូវមើលឱ្យចប់ ៣ ដង"),
                        watchAdsWatched));
            }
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
        if (ads != null) ads.bannerPause();
        stopPlayer();
        if (tts != null) { try { tts.stop(); } catch (Exception ignored) { } }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (ads != null) ads.bannerResume();
    }

    @Override
    protected void onDestroy() {
        if (ads != null) ads.bannerDestroy();
        if (billing != null) billing.end();
        stopPlayer();
        if (tts != null) { try { tts.shutdown(); } catch (Exception ignored) { } tts = null; }
        if (recognizer != null) { try { recognizer.destroy(); } catch (Exception ignored) { } recognizer = null; }
        recHandler.removeCallbacksAndMessages(null);
        if (recorder != null) {
            try { recorder.stop(); } catch (Exception ignored) { }
            try { recorder.release(); } catch (Exception ignored) { }
            recorder = null;
        }
        super.onDestroy();
    }

    /** Runtime mic permission with Khmer explanation; runs action when granted. */
    private void ensureMicPermission(Runnable action) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED) {
            action.run();
            return;
        }
        pendingMicAction = action;
        new AlertDialog.Builder(this)
                .setTitle(T("ត្រូវការអនុញ្ញាតប្រើមីក្រូហ្វូន"))
                .setMessage(T("មុខងារនេះត្រូវថតសម្លេងពីមីក្រូហ្វូន។ សូមចុចអនុញ្ញាត (Allow) ")
                        + T("នៅផ្ទាំងបន្ទាប់។ សម្លេងនៅលើទូរស័ព្ទរបស់ Lyly ប៉ុណ្ណោះ។"))
                .setPositiveButton(T("យល់ហើយ"), new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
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
        proBadge.setText(isPro() ? "PRO ON" : "PRO");
        if (bannerView != null) {
            bannerView.setVisibility(isPro() ? View.GONE : View.VISIBLE);
        }
    }

    /** UMP consent + AdMob init + Billing connect (once, in-app). */
    private void ensureAdsAndBilling() {
        if (gateState() != Account.GATE_ENTER) return;
        if (ads == null) ads = new AdsManager(this);
        if (bannerContainer != null && !isPro()) {
            ads.attachBanner(bannerContainer);
        }
        ads.init(null);
        if (billing == null) {
            billing = new BillingManager(this, new BillingManager.Listener() {
                @Override public void onProOwned() {
                    boolean was = isPro();
                    grantProSubscription();
                    if (billingUserAction && !was) {
                        toast(T("អរគុណ! PRO ជាវប្រចាំខែបើកហើយ"));
                    } else if (billingUserAction) {
                        toast(T("បានស្តារ PRO ហើយ"));
                    }
                    billingUserAction = false;
                }
                @Override public void onPrice(String price) { proPrice = price; }
                @Override public void onNothingOwned(boolean cancelled) {
                    if (billingUserAction && !cancelled) {
                        toast(T("រកមិនឃើញ PRO ដែលបានទិញទេ"));
                    }
                    billingUserAction = false;
                }
                @Override public void onError() {
                    if (billingUserAction) {
                        toast(T("ទិញមិនបានទេ — សូមសាកម្តងទៀត"));
                    }
                    billingUserAction = false;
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

    /** Watch Ads reward: PRO 24h, HMAC-locked. */
    private void grantPro24h() {
        long until = Math.max(System.currentTimeMillis(),
                validProUntil()) + 24L * 60 * 60 * 1000;
        prefs().edit().putLong("pro_until_ms", until)
                .putString("pro_hmac",
                        Security.proTag(until, accountEmail()))
                .apply();
        updateProBadge();
    }

    /**
     * Real AdMob adaptive banner at the top (Free plan only;
     * hidden for PRO). AdsManager attaches the AdView after
     * UMP consent + Mobile Ads init.
     */
    private View makeAdBanner() {
        bannerContainer = new FrameLayout(this);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.setMargins(0, dp(2), 0, dp(6));
        bannerContainer.setLayoutParams(blp);
        bannerContainer.setVisibility(isPro() ? View.GONE : View.VISIBLE);
        return bannerContainer;
    }

    // ------------------------------------------------------------------
    // Home (Create tab)
    // ------------------------------------------------------------------
    private ScrollView buildCreateView() {
        ScrollView sv = new ScrollView(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(16), dp(4), dp(16), dp(16));
        sv.addView(col);

        col.addView(sectionTitle(T("Audio Editing  •  កែសម្លេង")));
        col.addView(tileRow(new View[]{
                tile("TR", "Trim", T("កាត់ខ្លី"), 0xFF0E5E8A, 0xFF123A7A, OP_TRIM, false),
                tile("MT", "Multi-track Edit", T("ច្រើនបទ"), 0xFF6B3A2A, 0xFF4A2A3A, OP_MULTI, true),
        }));
        col.addView(tileRow(new View[]{
                tile("MG", "Merge", T("ភ្ជាប់គ្នា"), 0xFF0E4A4A, 0xFF123A5A, OP_MERGE, false),
                tile("MX", "Mix", T("លាយសម្លេង"), 0xFF3A1B6B, 0xFF2A1B5A, OP_MIX, true),
                tile("SP", "Split", T("បំបែក"), 0xFF0E4A6B, 0xFF123A6B, OP_SPLIT, true),
        }));
        col.addView(tileRow(new View[]{
                tile("IN", "Insert", T("បញ្ចូល"), 0xFF123A6B, 0xFF0E3A5A, OP_INSERT, true),
                tile("VOL", "Volume Booster", T("បង្កើនសម្លេង"), 0xFF0E4A3A, 0xFF123A4A, OP_VOLUME, false),
                spacer(),
        }));
        col.addView(sectionTitle(T("Audio Processing  •  ដំណើរការ")));
        col.addView(tileRow(new View[]{
                tile("MP3", "Video to MP3", T("វីដេអូ → សម្លេង"), 0xFF4A1B5A, 0xFF3A1B6B, OP_V2MP3, false),
                tile("MP4", "MP3 to Video", T("សម្លេង → វីដេអូ"), 0xFF6B4A1B, 0xFF5A3A2A, OP_MP32V, false),
                tile("NR", "Noise Remover", T("ដកសម្លេងរំខាន"), 0xFF0E5A4A, 0xFF0E4A5A, OP_NOISE, true),
        }));
        col.addView(tileRow(new View[]{
                tile("WAV", "Convert to WAV", T("ប្តូរទៅ WAV"), 0xFF0E5A3A, 0xFF123A5A, OP_WAV, true),
                tile("AI", "AI Mastering", T("សម្លេងចុងក្រោយដោយ AI"), 0xFF6B3A1B, 0xFF4A2A5A, OP_MASTER, true),
                spacer(),
        }));
        col.addView(sectionTitle(T("Creative  •  ច្នៃប្រឌិត")));
        col.addView(tileRow(new View[]{
                tile("EQ", "Equalizer", T("កែតាមប្រេកង់"), 0xFF6B4A1B, 0xFF4A2A3A, OP_EQ, true),
                tile("TXT", "Text to Audio", T("អត្ថបទ→សម្លេង"), 0xFF5A1B4A, 0xFF3A1B6B, OP_TTS, true),
                tile("STT", "Speech to Text", T("សម្លេង→អត្ថបទ"), 0xFF0E4A6B, 0xFF123A5A, OP_STT, true),
        }));
        col.addView(tileRow(new View[]{
                tile("VC", "Voice Changer", T("ប្តូរសម្លេង"), 0xFF0E5A4A, 0xFF0E3A5A, OP_VOICE, true),
                tile("REC", "Recorder", T("ថតសម្លេង"), 0xFF6B2A1B, 0xFF4A1B3A, OP_REC, false),
                spacer(),
        }));
        TextView note = new TextView(this);
        note.setText(T("ចុចប៊ូតុងនីមួយៗ នឹងបើកផ្ទាំងរបស់វាដាច់ដោយឡែក។ PRO = មុខងារ PRO។ គំរោងឥតគិតថ្លៃ៖ មើល Ads សិន ទើបចូលផ្ទាំងការងារ។"));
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
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(118), 1f);
            lp.setMargins(dp(4), dp(4), dp(4), dp(4));
            row.addView(t, lp);
        }
        return row;
    }

    private View spacer() { return new View(this); }

    private View tile(String icon, String name, String khmer, int c1, int c2,
                      final String op, boolean premium) {
        controlCount++;
        FrameLayout frame = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR, new int[]{c1, c2});
        bg.setCornerRadius(dp(18));
        frame.setBackground(bg);
        frame.setClickable(true);
        frame.setFocusable(true);
        LinearLayout inner = new LinearLayout(this);
        inner.setOrientation(LinearLayout.VERTICAL);
        inner.setGravity(Gravity.CENTER);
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
        inner.addView(nm);
        TextView kh = new TextView(this);
        kh.setText(khmer);
        kh.setTextColor(0xFFBFD0FF);
        kh.setTextSize(12);
        kh.setGravity(Gravity.CENTER);
        inner.addView(kh);
        frame.addView(inner, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if (premium) {
            // Gold PRO pill badge (text, not a crown glyph: the crown
            // character renders as a tofu box on the Vivo Y21).
            TextView pro = new TextView(this);
            pro.setText("PRO");
            pro.setTextColor(0xFF3A2A00);
            pro.setTextSize(11);
            pro.setTypeface(Typeface.DEFAULT_BOLD);
            pro.setGravity(Gravity.CENTER);
            pro.setPadding(dp(9), dp(3), dp(9), dp(3));
            GradientDrawable proBg = new GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT,
                    new int[]{0xFFFFC233, 0xFFFF8A3D});
            proBg.setCornerRadius(dp(999));
            pro.setBackground(proBg);
            FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.gravity = Gravity.TOP | Gravity.END;
            clp.setMargins(0, dp(8), dp(8), 0);
            frame.addView(pro, clp);
        }
        frame.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(final View v) {
                v.setAlpha(0.55f);
                v.postDelayed(new Runnable() {
                    @Override public void run() { v.setAlpha(1f); }
                }, 350);
                busy(T("បើកផ្ទាំង ") + opName(op));
                files.clear();
                if (isPro()) {
                    openTool(op, false);
                } else {
                    // Free plan: ad pops up first, then the work screen.
                    showInterstitialAd(op);
                }
            }
        });
        return frame;
    }

    // ------------------------------------------------------------------
    // Shared UI helpers (every control shows progress feedback)
    // ------------------------------------------------------------------
    private void busy(String actionKhmer) {
        toast(T("កំពុងធ្វើ៖ ") + actionKhmer + " …");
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
        b.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                busy(busyText);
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
        b.setOnClickListener(action);
        return b;
    }


    /** Save-as format action: format is "mp3" or "wav". */
    private interface FormatAction { void start(String format); }

    private String extFor(String format) {
        return "mp3".equals(format) ? ".mp3" : ".wav";
    }

    private void writeFormat(AudioEngine.Pcm pcm, File f, String format)
            throws Exception {
        if ("mp3".equals(format)) Mp3Encoder.encode(pcm, f);
        else writeFormat(pcm, f, format);
    }

    /**
     * Two big save buttons BELOW the tool controls (Lyly's order):
     * save as MP3 / save as WAV. Both actually work; MP3 uses the
     * bundled LAME encoder.
     */
    private View saveFormatButtons(final FormatAction action) {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        TextView lab = label(T("រក្សាទុកជា៖"));
        lab.setPadding(0, dp(12), 0, dp(6));
        wrap.addView(lab);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Button mp3 = saveButton(T("រក្សាទុកជា MP3"), new View.OnClickListener() {
            @Override public void onClick(View v) {
                busy(T("រក្សាទុកជា MP3"));
                action.start("mp3");
            }
        });
        Button wav = saveButton(T("រក្សាទុកជា WAV"), new View.OnClickListener() {
            @Override public void onClick(View v) {
                busy(T("រក្សាទុកជា WAV"));
                action.start("wav");
            }
        });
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

    private Button smallBtn(String text, final String busyText,
                            final View.OnClickListener action) {
        controlCount++;
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(13);
        b.setTextColor(CYAN);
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
        return e;
    }

    private EditText textField(String hint) {
        controlCount++;
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setHintTextColor(0xFF6E7BB0);
        e.setTextColor(Color.WHITE);
        e.setSingleLine(true);
        return e;
    }

    private CheckBox toggle(String text, boolean checked) {
        controlCount++;
        CheckBox c = new CheckBox(this);
        c.setText(text);
        c.setTextColor(Color.WHITE);
        c.setTextSize(14);
        c.setChecked(checked);
        c.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                CheckBox cb = (CheckBox) v;
                toast((cb.isChecked() ? T("បើក៖ ") : T("បិទ៖ ")) + cb.getText());
            }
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
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                lab.setText(String.format(Locale.US, labelFmt, p));
            }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) {
                toast(lab.getText().toString());
            }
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
            rb.setId(i + 1);
            rg.addView(rb);
        }
        rg.check(checkedIndex + 1);
        rg.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(RadioGroup g, int id) {
                RadioButton rb = (RadioButton) g.findViewById(id);
                if (rb != null) toast(T("ជ្រើស៖ ") + rb.getText());
            }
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

    private String fileName(Uri uri) {
        if (uri == null) return T("មិនទាន់ជ្រើស");
        Cursor c = null;
        try {
            c = getContentResolver().query(uri, null, null, null, null);
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) {
                    String n = c.getString(idx);
                    if (n != null && !n.isEmpty()) return n;
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        String seg = uri.getLastPathSegment();
        return seg != null ? seg : T("ឯកសារ");
    }

    private String fmtSec(double sec) {
        if (sec < 0) return "?";
        int m = (int) (sec / 60);
        double s = sec - m * 60;
        return m > 0 ? String.format(Locale.US, "%d:%04.1f", m, s)
                : String.format(Locale.US, T("%.1f វិនាទី"), sec);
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

    /** File slot row: name + pick button. Rebuilds screen after pick. */
    private View fileSlotRow(final int slot, String slotLabel, final String mime,
                             final String pickTitle) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        Uri uri = fileAt(slot);
        TextView name = label(slotLabel + T("៖ ") + fileName(uri));
        row.addView(name);
        if (uri != null && !mime.startsWith("image")) {
            double dur = AudioEngine.probeDurationSec(this, uri);
            if (dur > 0) row.addView(mutedLabel(T("រយៈពេល៖ ") + fmtSec(dur)));
        }
        Button pick = actionButton(uri == null ? T("ជ្រើសឯកសារ") : T("ប្តូរឯកសារ"),
                T("បើកជ្រើស ") + slotLabel, new View.OnClickListener() {
            @Override public void onClick(View v) {
                pendingPickSlot = slot;
                pickFile(mime, pickTitle);
            }
        });
        row.addView(pick);
        return row;
    }

    private void pickFile(String type, String title) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType(type);
        if ("*/*".equals(type)) {
            i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"audio/*", "video/*"});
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
        if (requestCode != REQ_PICK) return;
        if (resultCode != RESULT_OK || data == null || data.getData() == null) {
            toast(T("មិនបានជ្រើសឯកសារទេ"));
            return;
        }
        try {
            getContentResolver().takePersistableUriPermission(data.getData(),
                    Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Exception ignored) { }
        if (pendingPickSlot >= 0) setFileAt(pendingPickSlot, data.getData());
        pendingPickSlot = -1;
        toast(T("ជ្រើសឯកសារហើយ ") + fileName(data.getData()));
        if (currentOp != null) openTool(currentOp, true);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString("currentOp", currentOp);
        ArrayList<String> uris = new ArrayList<String>();
        for (Uri u : files) uris.add(u == null ? "" : u.toString());
        outState.putStringArrayList("files", uris);
        outState.putInt("pendingPickSlot", pendingPickSlot);
        outState.putBoolean("langFromAuth", langFromAuth);
    }

    private void restoreState(Bundle saved) {
        if (saved == null) return;
        currentOp = saved.getString("currentOp");
        ArrayList<String> uris = saved.getStringArrayList("files");
        if (uris != null) {
            files.clear();
            for (String u : uris) files.add(u == null || u.isEmpty() ? null : Uri.parse(u));
        }
        pendingPickSlot = saved.getInt("pendingPickSlot", -1);
        langFromAuth = saved.getBoolean("langFromAuth", false);
    }

    // ---- Preview playback ----
    private void stopLive() {
        liveHandler.removeCallbacksAndMessages(null);
        if (live != null) { live.stop(); live = null; }
        liveSync = null; liveKey = null;
    }

    private void stopPlayer() {
        stopLive();
        if (player != null) {
            try { player.stop(); } catch (Exception ignored) { }
            try { player.release(); } catch (Exception ignored) { }
            player = null;
        }
    }

    private void playPreview(Uri uri, double fromSec) {
        stopPlayer();
        if (uri == null) { toast(T("ជ្រើសឯកសារសិន")); return; }
        try {
            player = new MediaPlayer();
            player.setDataSource(this, uri);
            player.prepare();
            if (fromSec > 0) player.seekTo((int) (fromSec * 1000));
            player.start();
            toast(T("កំពុងចាក់សាក…"));
        } catch (Exception e) {
            toast(T("ចាក់មិនបានទេ៖ ") + e.getMessage());
            stopPlayer();
        }
    }

    private View previewRow(final int slot, final double fromSec) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.addView(smallBtn(T("ចាក់សាក"), T("ចាក់សាក"), new View.OnClickListener() {
            @Override public void onClick(View v) { playPreview(fileAt(slot), fromSec); }
        }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(smallBtn(T("|| ឈប់"), T("ឈប់ចាក់"), new View.OnClickListener() {
            @Override public void onClick(View v) { stopPlayer(); toast(T("ឈប់ហើយ")); }
        }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return row;
    }


    /**
     * Live preview row (v1.15): Play/Pause + Stop + A/B effect toggle
     * + seek. Controls on the screen write into params via sync
     * (polled every 100 ms while playing), so changes are heard
     * immediately mid-playback, position never resets.
     */
    private View liveRow(final int[] slots, final LiveDsp.Params params,
                         final Runnable sync) {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.addView(mutedLabel(T("ចាក់ផ្ទាល់ LIVE៖ កែអ្វីក៏ឮភ្លាមពេលកំពុងចាក់ (ឯកសារវែងចាក់ ៨ នាទីដំបូង)")));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        final Button playBtn = smallBtn(T("ចាក់សាក"), T("ចាក់សាក"),
                new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (live != null && live.isPlaying()
                        && params == liveParams) {
                    live.pause(); toast(T("ឈប់ហើយ")); return;
                }
                startLive(slots, params, sync, -1);
            }
        });
        row.addView(playBtn, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(smallBtn(T("|| ឈប់"), T("ឈប់ចាក់"),
                new View.OnClickListener() {
            @Override public void onClick(View v) {
                stopLive(); toast(T("ឈប់ហើយ"));
            }
        }), new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final CheckBox ab = toggle(T("បើក Effect (A/B)"), true);
        ab.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                params.bypass = !ab.isChecked();
                toast(ab.isChecked() ? T("បើក៖ ") + ab.getText()
                        : T("បិទ៖ ") + ab.getText());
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
        final TextView pos = mutedLabel("0:00 / 0:00");
        wrap.addView(pos);
        liveSeek = seek; livePos = pos;
        return wrap;
    }

    private void startLivePolling() {
        liveHandler.removeCallbacksAndMessages(null);
        liveHandler.post(new Runnable() {
            @Override public void run() {
                if (live == null) return;
                if (liveSync != null) liveSync.run();
                if (liveSeek != null && livePos != null) {
                    double d = live.durationSec(), at = live.positionSec();
                    if (d > 0) liveSeek.setProgress((int) (1000 * at / d));
                    livePos.setText(fmtSec(at) + " / " + fmtSec(d));
                }
                liveHandler.postDelayed(this, 100);
            }
        });
    }

    private void startLive(final int[] slots, final LiveDsp.Params params,
                           final Runnable sync, final double fromSec) {
        final StringBuilder kb = new StringBuilder();
        boolean any = false;
        for (int sl : slots) {
            Uri u = fileAt(sl);
            kb.append(sl).append('=').append(u).append(';');
            if (u != null) any = true;
        }
        if (!any) { toast(T("ជ្រើសឯកសារសិន")); return; }
        final String key = kb.toString();
        if (live != null && params == liveParams && key.equals(liveKey)) {
            liveSync = sync;
            if (sync != null) sync.run();
            if (fromSec >= 0) live.seekSec(fromSec);
            live.play();
            startLivePolling();
            toast(T("កំពុងចាក់សាក…"));
            return;
        }
        stopPlayer();
        final ProgressDialog pd = showProgress(T("កំពុងធ្វើ…"));
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    java.util.List<AudioEngine.Pcm> pcms =
                            new java.util.ArrayList<AudioEngine.Pcm>();
                    java.util.List<Integer> slotList =
                            new java.util.ArrayList<Integer>();
                    for (int sl : slots) {
                        if (fileAt(sl) == null) continue;
                        pcms.add(decodeSlot(sl));
                        slotList.add(sl);
                    }
                    final AudioEngine.Pcm[] arr =
                            pcms.toArray(new AudioEngine.Pcm[0]);
                    final int[] slotArr = new int[slotList.size()];
                    for (int i = 0; i < slotArr.length; i++)
                        slotArr[i] = slotList.get(i);
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            dismissProgress(pd);
                            if (isFinishing() || isDestroyed()) return;
                            liveParams = params;
                            liveSync = sync;
                            liveKey = key;
                            live = new LivePreview(arr, slotArr, params);
                            if (sync != null) sync.run();
                            if (fromSec >= 0) live.seekSec(fromSec);
                            else if (params.loopStartSec >= 0)
                                live.seekSec(params.loopStartSec);
                            live.play();
                            startLivePolling();
                            toast(T("កំពុងចាក់សាក…"));
                        }
                    });
                } catch (final Throwable t) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            dismissProgress(pd);
                            toast(T("ចាក់មិនបានទេ៖ ") + t.getMessage());
                        }
                    });
                }
            }
        }).start();
    }

    /** Waveform display drawn from normalized peaks. */
    static class WaveView extends View {
        double[] peaks;
        private final Paint paint = new Paint();
        WaveView(android.content.Context ctx) {
            super(ctx);
            paint.setColor(CYAN);
            setMinimumHeight(120);
        }
        void setPeaks(double[] p) { peaks = p; invalidate(); }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int w = getWidth(), h = getHeight();
            paint.setColor(0xFF2A3A7A);
            canvas.drawLine(0, h / 2f, w, h / 2f, paint);
            if (peaks == null || peaks.length == 0) {
                paint.setColor(MUTED);
                paint.setTextSize(36);
                canvas.drawText(Strings.t("រូបរលកសម្លេង (ចុចបង្ហាញ)"), 24, h / 2f - 16, paint);
                return;
            }
            paint.setColor(CYAN);
            float bw = (float) w / peaks.length;
            for (int i = 0; i < peaks.length; i++) {
                float amp = (float) Math.max(0.03, peaks[i]) * (h / 2f - 6);
                canvas.drawRect(i * bw + 1, h / 2f - amp, (i + 1) * bw - 1, h / 2f + amp, paint);
            }
        }
    }

    private View waveformCard(final int slot) {
        LinearLayout c = card(T("រូបរលកសម្លេង"));
        waveView = new WaveView(this);
        waveView.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(90)));
        c.addView(waveView);
        c.addView(actionButton(T("បង្ហាញរូបរលក"), T("កំពុងវិភាគរូបរលក"), new View.OnClickListener() {
            @Override public void onClick(View v) {
                final Uri uri = fileAt(slot);
                if (uri == null) { toast(T("ជ្រើសឯកសារសិន")); return; }
                final ProgressDialog pd = showProgress(T("កំពុងវិភាគរូបរលក…"));
                new Thread(new Runnable() {
                    @Override public void run() {
                        String err = null;
                        double[] peaks = null;
                        try {
                            AudioEngine.Pcm pcm = AudioEngine.decode(MainActivity.this, uri);
                            peaks = AudioEngine.waveformPeaks(pcm, 64);
                        } catch (Throwable t) { err = t.getMessage(); }
                        final double[] p = peaks;
                        final String e = err;
                        runOnUiThread(new Runnable() {
                            @Override public void run() {
                                dismissProgress(pd);
                                if (isFinishing() || isDestroyed()) return;
                                if (e != null) toast(T("វិភាគមិនបាន៖ ") + e);
                                else if (waveView != null) { waveView.setPeaks(p); toast(T("រូបរលករួចហើយ")); }
                            }
                        });
                    }
                }).start();
            }
        }));
        return c;
    }

    private ProgressDialog showProgress(String msg) {
        ProgressDialog pd = new ProgressDialog(this);
        pd.setMessage(msg);
        pd.setCancelable(false);
        if (!isFinishing() && !isDestroyed()) pd.show();
        return pd;
    }

    private void dismissProgress(ProgressDialog pd) {
        try { pd.dismiss(); } catch (Exception ignored) { }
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

    private void refreshOutputs() {
        outputsList.removeAllViews();
        outputsList.addView(sectionTitle(T("Outputs  •  ឯកសារដែលបង្កើតហើយ")));
        File[] all = outputsDir().listFiles();
        List<File> fileList = new ArrayList<File>();
        if (all != null) for (File f : all) if (f.isFile()) fileList.add(f);
        if (fileList.isEmpty()) {
            outputsList.addView(mutedLabel(T("មិនទាន់មានឯកសារទេ។ ទៅ Create ហើយបង្កើតមួយសិន។")));
            return;
        }
        File[] filesArr = fileList.toArray(new File[0]);
        Arrays.sort(filesArr, new Comparator<File>() {
            @Override public int compare(File a, File b) {
                return Long.compare(b.lastModified(), a.lastModified());
            }
        });
        SimpleDateFormat fmt = new SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.US);
        for (final File f : filesArr) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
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
            info.setText(f.getName() + "\n" + (f.length() / 1024) + " KB • "
                    + fmt.format(new Date(f.lastModified())));
            info.setTextColor(Color.WHITE);
            info.setTextSize(13);
            row.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(smallBtn(T("ចាក់"), T("ចាក់ ") + f.getName(), new View.OnClickListener() {
                @Override public void onClick(View v) { playFile(f); }
            }));
            row.addView(smallBtn(T("ចែករំលែក"), T("ចែករំលែក ") + f.getName(), new View.OnClickListener() {
                @Override public void onClick(View v) { shareFile(f); }
            }));
            row.addView(smallBtn(T("លុប"), T("លុប ") + f.getName(), new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (f.delete()) { toast(T("លុបហើយ")); refreshOutputs(); }
                    else toast(T("លុបមិនបានទេ"));
                }
            }));
            outputsList.addView(row);
        }
    }

    private void playFile(File f) {
        Intent i = new Intent(Intent.ACTION_VIEW);
        String type = mimeFor(f);
        i.setDataAndType(SimpleFileProvider.uriFor(f), type);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { startActivity(i); } catch (Exception e) { toast(T("គ្មានកម្មវិធីចាក់ឯកសារនេះទេ")); }
    }

    private String mimeFor(File f) {
        String n = f.getName().toLowerCase();
        if (n.endsWith(".mp4")) return "video/mp4";
        if (n.endsWith(".wav")) return "audio/wav";
        if (n.endsWith(".txt")) return "text/plain";
        if (n.endsWith(".mp3")) return "audio/mpeg";
        return "audio/mp4";
    }

    private void shareFile(File f) {
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType(mimeFor(f));
        i.putExtra(Intent.EXTRA_STREAM, SimpleFileProvider.uriFor(f));
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { startActivity(Intent.createChooser(i, T("ចែករំលែក"))); }
        catch (Exception e) { toast(T("ចែករំលែកមិនបានទេ")); }
    }


    // ------------------------------------------------------------------
    // Account gate (v1.7): create account before entering the app.
    // Account kept locally (salted SHA-256 hash) and visible in Settings.
    // ------------------------------------------------------------------
    private void showAuthScreen(final boolean loginMode) {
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
        TextView gateNote = mutedLabel(T("បង្កើតគណនីសិន ទើបចូលកម្មវិធីបាន"));
        form.addView(gateNote);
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
        if (!loginMode) {
            form.addView(label(T("បញ្ជាក់ពាក្យសម្ងាត់ម្តងទៀត")));
            confirm = passwordField(T("បញ្ជាក់ពាក្យសម្ងាត់ម្តងទៀត"));
            form.addView(passwordRow(confirm));
        } else {
            confirm = null;
        }
        form.addView(saveButton(loginMode ? T("ចូលគណនី (Log in)") : T("បង្កើតគណនី"),
                new View.OnClickListener() {
            @Override public void onClick(View v) {
                busy(loginMode ? T("ចូលគណនី") : T("បង្កើតគណនី"));
                String em = email.getText().toString().trim();
                String pw = pass.getText().toString();
                if (loginMode) {
                    boolean ok = hasAccount() && accountIntegrityOk()
                            && em.equalsIgnoreCase(pf.getString("acct_email", ""))
                            && Account.verify(pw, pf.getString("acct_salt", ""),
                                    pf.getString("acct_hash", ""));
                    if (!ok) {
                        toast(T("អ៊ីមែល ឬពាក្យសម្ងាត់មិនត្រឹមត្រូវទេ។")); return;
                    }
                    pf.edit().putBoolean("acct_logged_in", true).apply();
                    toast(T("បានចូលគណនីហើយ"));
                    goHome();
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
                    toast(T("ពាក្យសម្ងាត់ត្រូវមានយ៉ាងតិច ៦ តួអក្សរ។")); return;
                }
                if (!pw.equals(confirm.getText().toString())) {
                    toast(T("ពាក្យសម្ងាត់ទាំងពីរមិនដូចគ្នាទេ។")); return;
                }
                String salt = Account.newSalt();
                String hash = Account.hashPassword(pw, salt);
                stampAccount(pf.edit()
                        .putString("acct_name", name)
                        .putString("acct_email", em)
                        .putString("acct_salt", salt)
                        .putString("acct_hash", hash)
                        .putLong("acct_created_ms", System.currentTimeMillis())
                        .putBoolean("acct_logged_in", true),
                        name, em, salt, hash)
                        .apply();
                toast(T("បានបង្កើតគណនីហើយ សូមស្វាគមន៍!"));
                goHome();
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
        form.addView(mutedLabel(T("គណនីរក្សាទុកក្នុងទូរស័ព្ទនេះ ហើយបង្ហាញក្នុងការកំណត់។")));
        form.addView(mutedLabel(T("គណនីនេះរក្សាទុកតែក្នុងទូរស័ព្ទនេះប៉ុណ្ណោះ មិនទាន់មាន server ទេ។ ពាក្យសម្ងាត់រក្សាទុកជាលេខកូដ hash មិនមែនអក្សរពិតទេ។")));
        col.addView(form);
        toolView = sv;
        content.addView(toolView);
    }

    // ------------------------------------------------------------------
    // Settings screen (top-left hamburger): name, account, email,
    // password, watch ads. Account is local-only (salted SHA-256 hash).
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
        final Button eye = smallBtn("Show", T("បង្ហាញពាក្យសម្ងាត់"), null);
        eye.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean hidden = (field.getInputType()
                        & InputType.TYPE_TEXT_VARIATION_PASSWORD) != 0;
                busy(hidden ? T("បង្ហាញពាក្យសម្ងាត់") : T("លាក់ពាក្យសម្ងាត់"));
                eye.setText(hidden ? "Hide" : "Show");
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
        stopPlayer();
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
        head.addView(smallBtn(T("‹ ត្រឡប់"), T("ត្រឡប់ទៅទំព័រដើម"),
                new View.OnClickListener() {
                    @Override public void onClick(View v) { goHome(); }
                }));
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
            profile.addView(mutedLabel(String.format(Locale.US,
                    T("អ៊ីមែល៖ %s"), savedEmail)));
            profile.addView(mutedLabel(loggedIn
                    ? T("ស្ថានភាពគណនី៖ បានចូលគណនី")
                    : T("មិនទាន់ចូលគណនីទេ")));
            long createdMs = pf.getLong("acct_created_ms", 0L);
            if (createdMs > 0) {
                String since = new SimpleDateFormat("dd/MM/yyyy", Locale.US)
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
        LinearLayout acct = card(T("គណនីរបស់ខ្ញុំ"));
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
            acct.addView(saveButton(T("រក្សាទុកគណនី"), new View.OnClickListener() {
                @Override public void onClick(View v) {
                    busy(T("រក្សាទុកគណនី"));
                    String em = email.getText().toString().trim();
                    String pw = pass.getText().toString();
                    if (!Account.isValidEmail(em)) {
                        toast(T("អ៊ីមែលមិនត្រឹមត្រូវទេ សូមពិនិត្យម្តងទៀត។")); return;
                    }
                    if (!Account.isValidPassword(pw)) {
                        toast(T("ពាក្យសម្ងាត់ត្រូវមានយ៉ាងតិច ៦ តួអក្សរ។")); return;
                    }
                    if (!pw.equals(confirm.getText().toString())) {
                        toast(T("ពាក្យសម្ងាត់ទាំងពីរមិនដូចគ្នាទេ។")); return;
                    }
                    String salt = Account.newSalt();
                    String hash = Account.hashPassword(pw, salt);
                    String nm = pf.getString("acct_name", "");
                    stampAccount(pf.edit()
                            .putString("acct_email", em)
                            .putString("acct_salt", salt)
                            .putString("acct_hash", hash)
                            .putLong("acct_created_ms", System.currentTimeMillis())
                            .putBoolean("acct_logged_in", true),
                            nm, em, salt, hash)
                            .apply();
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
                    String em = email.getText().toString().trim();
                    String pw = pass.getText().toString();
                    boolean ok = accountIntegrityOk()
                            && em.equalsIgnoreCase(pf.getString("acct_email", ""))
                            && Account.verify(pw, pf.getString("acct_salt", ""),
                                    pf.getString("acct_hash", ""));
                    if (!ok) {
                        toast(T("អ៊ីមែល ឬពាក្យសម្ងាត់មិនត្រឹមត្រូវទេ។")); return;
                    }
                    pf.edit().putBoolean("acct_logged_in", true).apply();
                    toast(T("បានចូលគណនីហើយ"));
                    showSettingsScreen();
                }
            }));
        } else {
            acct.addView(mutedLabel(String.format(Locale.US,
                    T("ចូលគណនីជា៖ %s"), savedEmail)));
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
                                toast(T("ពាក្យសម្ងាត់ត្រូវមានយ៉ាងតិច ៦ តួអក្សរ។")); return;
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
            acct.addView(actionButton(T("ចេញពីគណនី (Log out)"),
                    T("ចេញពីគណនី (Log out)"), new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            pf.edit().putBoolean("acct_logged_in", false).apply();
                            toast(T("បានចេញពីគណនីហើយ"));
                            showAuthScreen(true);
                        }
                    }));
        }
        if (hasAccount()) {
            acct.addView(actionButton(T("លុបគណនី"), T("លុបគណនី"),
                    new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            new AlertDialog.Builder(MainActivity.this)
                                    .setTitle(T("លុបគណនី"))
                                    .setMessage(T("លុបគណនីនេះមែនទេ? គណនីនឹងត្រូវលុបពីទូរស័ព្ទនេះ ហើយត្រូវបង្កើតគណនីថ្មីមុនចូលកម្មវិធី។"))
                                    .setPositiveButton(T("លុបគណនី"),
                                            new android.content.DialogInterface.OnClickListener() {
                                                @Override public void onClick(
                                                        android.content.DialogInterface d, int w) {
                                                    busy(T("លុបគណនី"));
                                                    pf.edit()
                                                            .remove("acct_name")
                                                            .remove("acct_email")
                                                            .remove("acct_salt")
                                                            .remove("acct_hash")
                                                            .remove("acct_hmac")
                                                            .remove("pro_until_ms")
                                                            .remove("pro_hmac")
                                                            .remove("pro_test_tag")
                                                            .remove("pro_sub_tag")
                                                            .remove("acct_created_ms")
                                                            .putBoolean("acct_logged_in", false)
                                                            .apply();
                                                    toast(T("បានលុបគណនីហើយ"));
                                                    showAuthScreen(false);
                                                }
                                            })
                                    .setNegativeButton(T("បោះបង់"), null)
                                    .show();
                        }
                    }));
        }
        acct.addView(mutedLabel(T("គណនីនេះរក្សាទុកតែក្នុងទូរស័ព្ទនេះប៉ុណ្ណោះ មិនទាន់មាន server ទេ។ ពាក្យសម្ងាត់រក្សាទុកជាលេខកូដ hash មិនមែនអក្សរពិតទេ។")));
        col.addView(acct);

        // --- Watch Ads: 3 rewarded ads -> PRO 24h ---
        long proUntil = validProUntil();
        boolean proActive = isPro();
        LinearLayout ads = gradientCard(
                new int[]{0xFF123A5E, 0xFF0E5E63, 0xFF123A5E}, 0xFF35C4FF);
        LinearLayout adsHead = hRow();
        adsHead.addView(iconBubble("AD", 0xFF35C4FF, 0xFF06222E));
        LinearLayout adsTitles = new LinearLayout(this);
        adsTitles.setOrientation(LinearLayout.VERTICAL);
        TextView adsTitle = label(T("មើល Ads (Watch Ads)"));
        adsTitle.setTextSize(18);
        adsTitle.setTypeface(Typeface.DEFAULT_BOLD);
        adsTitles.addView(adsTitle);
        adsTitles.addView(mutedLabel(T("មើល Ads ៣ ដង ដើម្បីបើក PRO ឥតគិតថ្លៃ ២៤ ម៉ោង")));
        adsHead.addView(adsTitles, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        ads.addView(adsHead);
        LinearLayout adsBadges = hRow();
        adsBadges.addView(pillBadge(T("រង្វាន់៖ PRO ២៤ ម៉ោង"), GOLD, 0xFF3A2A00));
        if (proUntil > System.currentTimeMillis()) {
            String when = new SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.US)
                    .format(new Date(proUntil));
            adsBadges.addView(pillBadge(String.format(Locale.US,
                    T("PRO បើកដល់៖ %s"), when), 0xFF2EE6A8, 0xFF06281C));
        }
        ads.addView(adsBadges);
        ads.addView(saveButton(T("មើល Ads ឥឡូវ"), new View.OnClickListener() {
            @Override public void onClick(View v) {
                busy(T("មើល Ads (Watch Ads)"));
                showWatchAdsScreen();
            }
        }));
        ads.addView(mutedLabel(T("Ads ពិតពី Google AdMob — PRO គ្មាន Ads ទេ។")));
        col.addView(ads);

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
        TextView planSmall = mutedLabel(T("គំរោងរបស់ខ្ញុំ") + "  •  " + T("គំរោងបច្ចុប្បន្ន"));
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
        LinearLayout planBadges = hRow();
        planBadges.addView(pillBadge(proActive ? "PRO" : T("ឥតគិតថ្លៃ"),
                proActive ? GOLD : 0xFF2EE6A8, 0xFF06222E));
        planBadges.addView(pillBadge(T("កំពុងប្រើគំរោងនេះ"), 0xFF35C4FF, 0xFF06222E));
        plan.addView(planBadges);
        plan.addView(dividerLine());
        if (proActive) {
            plan.addView(mutedLabel(T("មុខងារកែសម្លេងទាំងអស់ ប្រើបានឥតគិតថ្លៃ")));
            plan.addView(mutedLabel(T("គ្មាន Ads ទេ")));
            if (proUntil > System.currentTimeMillis()) {
                String when = new SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.US)
                        .format(new Date(proUntil));
                plan.addView(mutedLabel(String.format(Locale.US,
                        T("PRO បើកដល់៖ %s"), when)));
            } else {
                plan.addView(mutedLabel(T("PRO ជាវប្រចាំខែ — គ្មាន Ads ទេ")));
            }
        } else {
            plan.addView(mutedLabel(T("មុខងារកែសម្លេងទាំងអស់ ប្រើបានឥតគិតថ្លៃ")));
            plan.addView(mutedLabel(T("• មាន Ads បង្ហាញក្នុងកម្មវិធី")));
            plan.addView(mutedLabel("• " + T("មើល Ads ៣ ដង ដើម្បីបើក PRO ឥតគិតថ្លៃ ២៤ ម៉ោង")));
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
        upTitles.addView(mutedLabel(T("Upgrade ដើម្បីគ្មាន Ads និងបើកមុខងារ PRO ទាំងអស់")));
        upHead.addView(upTitles, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        upgrade.addView(upHead);
        upgrade.addView(mutedLabel(proPrice != null
                ? String.format(Locale.US, T("តម្លៃ PRO៖ %s / ខែ"), proPrice)
                : T("តម្លៃ PRO៖ $2 / ខែ")));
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
        more.addView(label(T("អំពីកម្មវិធី")));
        more.addView(mutedLabel(T("ជំនាន់ 1.12 (code 13) — Audio Editor របស់ Lyly") + "\n" + T("MP3 encoder: LAME 3.100 (LGPL)")));
        col.addView(more);
    }

    /**
     * Free-plan interstitial (real AdMob): 1 ad before each
     * work screen; opens the screen on dismiss, and opens it
     * anyway if the ad is not loaded. PRO skips ads.
     */
    private void showInterstitialAd(final String op) {
        pendingOp = op;
        ensureAdsAndBilling();
        if (ads == null || !ads.interstitialReady()) {
            pendingOp = null;
            openTool(op, false);
            return;
        }
        busy(T("កំពុងផ្ទុក Ads…"));
        ads.showInterstitial(new AdsManager.Done() {
            @Override public void run() {
                pendingOp = null;
                if (!isFinishing() && !isDestroyed()) openTool(op, false);
            }
        });
    }

    /**
     * Watch Ads for PRO: 3 real AdMob rewarded ads in a row;
     * an ad counts only on the earned-reward callback.
     * PRO 24h only after the 3rd; quitting = no reward.
     */
    private void showWatchAdsScreen() {
        currentOp = "watchads";
        watchAdsWatched = 0;
        ensureAdsAndBilling();
        LinearLayout col = screenShell(T("មើល Ads (Watch Ads)"));
        LinearLayout adCard = card(T("មើល Ads (Watch Ads)"));
        adCard.addView(mutedLabel(T("មើល Ads ៣ ដង ដើម្បីបើក PRO ឥតគិតថ្លៃ ២៤ ម៉ោង")));
        final TextView progressText = label(String.format(Locale.US,
                T("Ads ទី %d/3 — មើលឱ្យចប់ ៣ ដង ទទួលបាន PRO ២៤ ម៉ោង"), 1));
        progressText.setTextSize(17);
        progressText.setTypeface(Typeface.DEFAULT_BOLD);
        progressText.setTextColor(GOLD);
        adCard.addView(progressText);
        final ProgressBar bar = new ProgressBar(this, null,
                android.R.attr.progressBarStyleHorizontal);
        bar.setMax(WatchAds.REQUIRED);
        bar.setProgress(0);
        adCard.addView(bar);
        final TextView statusText = label(T("ចុចប៊ូតុងខាងក្រោម ដើម្បីមើល Ads"));
        adCard.addView(statusText);
        final Button watchBtn = actionButton(
                String.format(Locale.US, T("មើល Ads ទី %d"), 1),
                T("កំពុងផ្ទុក Ads…"), null);
        adCard.addView(watchBtn);
        final Button quitBtn = actionButton(
                String.format(Locale.US, T("បោះបង់ (មើលបាន %d/3)"), 0),
                T("បោះបង់ Ads"), new View.OnClickListener() {
            @Override public void onClick(View v) {
                busy(T("បោះបង់ Ads"));
                if (watchAdsWatched < WatchAds.REQUIRED) {
                    toast(String.format(Locale.US,
                            T("មើលបាន %d/3 Ads — មិនទាន់បាន PRO ទេ ត្រូវមើលឱ្យចប់ ៣ ដង"),
                            watchAdsWatched));
                }
                showSettingsScreen();
            }
        });
        adCard.addView(quitBtn);
        adCard.addView(mutedLabel(T("Ads ពិតពី Google AdMob — PRO គ្មាន Ads ទេ។")));
        col.addView(adCard);
        if (ads != null) ads.loadRewarded();

        watchBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                busy(T("កំពុងផ្ទុក Ads…"));
                watchBtn.setEnabled(false);
                watchBtn.setAlpha(0.45f);
                statusText.setText(T("កំពុងផ្ទុក Ads…"));
                if (ads == null) {
                    statusText.setText(T("Ads ផ្ទុកមិនបានទេ — សូមសាកម្តងទៀតពេលក្រោយ"));
                    watchBtn.setEnabled(true);
                    watchBtn.setAlpha(1f);
                    return;
                }
                ads.showRewarded(new AdsManager.RewardDone() {
                    @Override public void run(boolean earned) {
                        if (isFinishing() || isDestroyed()) return;
                        if (!earned) {
                            statusText.setText(T("មើល Ads មិនចប់ទេ — មិនបានរាប់ទេ សូមមើលម្តងទៀត"));
                            watchBtn.setEnabled(true);
                            watchBtn.setAlpha(1f);
                            return;
                        }
                        watchAdsWatched = WatchAds.afterAd(watchAdsWatched);
                        bar.setProgress(watchAdsWatched);
                        if (!WatchAds.isComplete(watchAdsWatched)) {
                            progressText.setText(String.format(Locale.US,
                                    T("Ads ទី %d/3 — មើលឱ្យចប់ ៣ ដង ទទួលបាន PRO ២៤ ម៉ោង"),
                                    WatchAds.currentAd(watchAdsWatched)));
                            statusText.setText(String.format(Locale.US,
                                    T("មើល Ads ទី %d ចប់ហើយ — នៅ %d ទៀត"),
                                    watchAdsWatched,
                                    WatchAds.remaining(watchAdsWatched)));
                            watchBtn.setText(String.format(Locale.US,
                                    T("មើល Ads ទី %d"),
                                    WatchAds.currentAd(watchAdsWatched)));
                            quitBtn.setText(String.format(Locale.US,
                                    T("បោះបង់ (មើលបាន %d/3)"),
                                    watchAdsWatched));
                            watchBtn.setEnabled(true);
                            watchBtn.setAlpha(1f);
                            return;
                        }
                        grantPro24h();
                        progressText.setText(String.format(Locale.US,
                                T("Ads ទី %d/3 — មើលឱ្យចប់ ៣ ដង ទទួលបាន PRO ២៤ ម៉ោង"), 3));
                        statusText.setText(T("អរគុណ! បើក PRO ឥតគិតថ្លៃ ២៤ ម៉ោងហើយ"));
                        toast(T("អរគុណ! បើក PRO ឥតគិតថ្លៃ ២៤ ម៉ោងហើយ"));
                        watchBtn.setEnabled(false);
                        watchBtn.setAlpha(0.45f);
                        quitBtn.setText(T("ត្រឡប់ទៅការកំណត់"));
                    }
                });
            }
        });
    }

    // ------------------------------------------------------------------
    // PRO screen: Play Billing subscription pro_monthly ($2/month)
    // ------------------------------------------------------------------
    private void showProScreen() {
        ensureAdsAndBilling();
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(20), dp(10), dp(20), dp(6));
        TextView benefits = new TextView(this);
        benefits.setText(T("មុខងារ PRO\n")
                + T("• Multi-track Edit — លាយច្រើនបទ កែសម្លេងនីមួយៗ\n")
                + T("• Mix — លាយសម្លេង ២ បញ្ចូលគ្នា\n")
                + T("• Split — បំបែកឯកសារ\n")
                + T("• Insert — បញ្ចូលសម្លេងចូលកណ្តាលបទ\n")
                + T("• Noise Remover — ដកសម្លេងរំខានមូលដ្ឋាន\n")
                + T("• Text to Audio — អត្ថបទទៅសម្លេង\n")
                + T("• Speech to Text — សម្លេងទៅអត្ថបទ\n")
                + T("• AI Mastering — សម្លេងចុងក្រោយដោយ AI\n")
                + T("• Convert to WAV — ប្តូរទៅ WAV\n")
                + T("• Equalizer — កែតាមប្រេកង់\n")
                + T("• Voice Changer — ប្តូរសម្លេង\n")
                + T("• គ្មាន Ads ទេ"));
        benefits.setTextSize(15);
        col.addView(benefits);
        TextView price = new TextView(this);
        price.setText("\n" + (proPrice != null
                ? String.format(Locale.US, T("តម្លៃ PRO៖ %s / ខែ"), proPrice)
                : T("តម្លៃ PRO៖ $2 / ខែ")));
        price.setTextSize(15);
        price.setTypeface(Typeface.DEFAULT_BOLD);
        col.addView(price);
        if (isPro()) {
            TextView on = new TextView(this);
            on.setText(T("PRO បើកហើយ"));
            on.setTextColor(GOLD);
            on.setTypeface(Typeface.DEFAULT_BOLD);
            col.addView(on);
        }
        col.addView(actionButton(T("ទិញ PRO"), T("កំពុងភ្ជាប់ Google Play…"),
                new View.OnClickListener() {
            @Override public void onClick(View v) {
                busy(T("កំពុងភ្ជាប់ Google Play…"));
                ensureAdsAndBilling();
                billingUserAction = true;
                if (billing != null) billing.buy();
                else toast(T("ទិញមិនបានទេ — សូមសាកម្តងទៀត"));
            }
        }));
        col.addView(actionButton(T("ស្តារ PRO ដែលបានទិញ (Restore)"),
                T("កំពុងភ្ជាប់ Google Play…"), new View.OnClickListener() {
            @Override public void onClick(View v) {
                busy(T("កំពុងភ្ជាប់ Google Play…"));
                ensureAdsAndBilling();
                billingUserAction = true;
                if (billing != null) billing.restore();
                else toast(T("រកមិនឃើញ PRO ដែលបានទិញទេ"));
            }
        }));
        col.addView(actionButton(T("គោលការណ៍ឯកជនភាព (Privacy Policy)"),
                T("គោលការណ៍ឯកជនភាព (Privacy Policy)"),
                new View.OnClickListener() {
            @Override public void onClick(View v) { showPrivacyPolicy(); }
        }));
        if (ads != null && ads.privacyOptionsRequired()) {
            col.addView(actionButton(T("ជម្រើសឯកជនភាព Ads"),
                    T("ជម្រើសឯកជនភាព Ads"), new View.OnClickListener() {
                @Override public void onClick(View v) {
                    ads.showPrivacyOptions(null);
                }
            }));
        }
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
                .setMessage(T("គណនី និងឯកសារសម្លេងរបស់អ្នក នៅលើទូរស័ព្ទរបស់អ្នកតែប៉ុណ្ណោះ មិនផ្ញើទៅ server ទេ។ Google AdMob អាចប្រើលេខសម្គាល់ Ads ដើម្បីបង្ហាញ Ads ហើយ Google Play ដំណើរការការទិញ PRO។ អ្នកអាចប្តូរជម្រើសឯកជនភាព Ads ក្នុងផ្ទាំង PRO បាន។"))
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
        if (OP_MASTER.equals(op)) return T("AI Mastering សម្លេងចុងក្រោយដោយ AI");
        return "Audio Editor";
    }

    private void openTool(String op, boolean keepFiles) {
        stopPlayer();
        currentOp = op;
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

        toolView = sv;
        content.addView(toolView);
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
            custom = custom.replaceAll("[^A-Za-z0-9._-]", "_");
            if (!custom.toLowerCase().endsWith(ext)) custom += ext;
            return custom;
        }
        return prefix + "-" + stamp() + ext;
    }

    private String stamp() {
        return new SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US).format(new Date());
    }

    private interface Job { List<File> run() throws Exception; }

    /** Runs a job with named progress, then success/error dialog. */
    private void runJob(final String actionName, final Job job) {
        busy(actionName);
        final ProgressDialog pd = showProgress(T("កំពុងធ្វើ ") + actionName + T("… សូមរង់ចាំ"));
        new Thread(new Runnable() {
            @Override public void run() {
                List<File> made = null;
                String err = null;
                try {
                    made = job.run();
                    if (made != null) for (File f : made) copyToMediaStore(f);
                } catch (Throwable t) {
                    err = t.getMessage();
                    if (err == null || err.trim().isEmpty()) err = t.toString();
                }
                final List<File> done = made;
                final String e = err;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        dismissProgress(pd);
                        if (isFinishing() || isDestroyed()) return;
                        if (e != null) {
                            new AlertDialog.Builder(MainActivity.this)
                                    .setTitle(T("ធ្វើមិនបាន"))
                                    .setMessage(T("មានបញ្ហា៖ ") + e + T("\n\nសូមសាកឯកសារផ្សេង ឬឯកសារខ្លីជាងនេះ។"))
                                    .setPositiveButton(T("យល់ហើយ"), null)
                                    .show();
                        } else {
                            StringBuilder sb = new StringBuilder(T("រួចហើយ! ឯកសារនៅក្នុង Outputs៖\n"));
                            if (done != null) for (File f : done) sb.append("• ").append(f.getName()).append("\n");
                            new AlertDialog.Builder(MainActivity.this)
                                    .setTitle(T("ជោគជ័យ"))
                                    .setMessage(sb.toString())
                                    .setPositiveButton(T("មើល Outputs"), new android.content.DialogInterface.OnClickListener() {
                                        @Override public void onClick(android.content.DialogInterface d, int w) {
                                            busy(T("បើក Outputs ឯកសារ"));
                                            showOutputs();
                                        }
                                    })
                                    .setNegativeButton(T("នៅផ្ទាំងនេះ"), null)
                                    .setNeutralButton(T("ចាក់ភ្លាម"), new android.content.DialogInterface.OnClickListener() {
                                        @Override public void onClick(android.content.DialogInterface d, int w) {
                                            if (done != null && !done.isEmpty())
                                                playPreview(SimpleFileProvider.uriFor(done.get(0)), 0);
                                        }
                                    })
                                    .show();
                        }
                    }
                });
            }
        }).start();
    }

    private List<File> one(File f) {
        List<File> l = new ArrayList<File>();
        l.add(f);
        return l;
    }

    private AudioEngine.Pcm decodeSlot(int slot) throws Exception {
        Uri u = fileAt(slot);
        if (u == null) throw new Exception(T("មិនទាន់ជ្រើសឯកសារទេ។"));
        return AudioEngine.decode(this, u);
    }

    // ---- 1) Trim screen ----
    private void buildTrimScreen(LinearLayout col) {
        final LiveDsp.Params lp = new LiveDsp.Params();
        final Runnable[] syncBox = new Runnable[1];
        Runnable liveSyncRun = new Runnable() {
            @Override public void run() {
                if (syncBox[0] != null) syncBox[0].run();
            }
        };
        LinearLayout c1 = card(T("១. ជ្រើសឯកសារ"));
        c1.addView(fileSlotRow(0, T("ឯកសារ"), "*/*", T("ជ្រើសឯកសារសម្លេង ឬវីដេអូ")));
        c1.addView(liveRow(new int[]{0}, lp, liveSyncRun));
        col.addView(c1);
        col.addView(waveformCard(0));

        final double dur = fileAt(0) == null ? 60 : Math.max(1,
                AudioEngine.probeDurationSec(this, fileAt(0)));
        LinearLayout c2 = card(T("២. កំណត់ពេលកាត់"));
        final SeekBar startSb = slider(c2, T("ចាប់ផ្តើម៖ %d (x0.1 វិនាទី)"), (int) (dur * 10), 0);
        final SeekBar endSb = slider(c2, T("បញ្ចប់៖ %d (x0.1 វិនាទី)"),
                (int) (dur * 10), (int) (dur * 10));
        c2.addView(label(T("ឬដាក់លេខវិនាទីផ្ទាល់៖")));
        LinearLayout nums = new LinearLayout(this);
        nums.setOrientation(LinearLayout.HORIZONTAL);
        final EditText startNum = numberField("0");
        final EditText endNum = numberField(String.format(Locale.US, "%.1f", dur));
        nums.addView(startNum, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        nums.addView(endNum, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        c2.addView(nums);
        c2.addView(actionButton(T("ប្រើលេខពីប្រអប់"), T("អានលេខវិនាទី"), new View.OnClickListener() {
            @Override public void onClick(View v) {
                startSb.setProgress((int) (parseNum(startNum, 0) * 10));
                endSb.setProgress((int) (parseNum(endNum, dur) * 10));
                toast(T("កំណត់ពេលហើយ"));
            }
        }));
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
        col.addView(c3);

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
                        AudioEngine.Pcm pcm = AudioEngine.trim(decodeSlot(0), start, end);
                        if (pcm.data.length == 0) throw new Exception(T("ផ្នែកដែលកាត់ទទេ។"));
                        pcm = AudioEngine.fade(pcm, fi ? fadeSec : 0, fo ? fadeSec : 0);
                        if (norm) pcm = AudioEngine.normalize(pcm, 0.95);
                        File f = new File(outputsDir(), out);
                        writeFormat(pcm, f, format);
                        return one(f);
                    }
                });
            }
        }));
    }

    // ---- 2) Split screen ----
    private void buildSplitScreen(LinearLayout col) {
        final LiveDsp.Params lp = new LiveDsp.Params();
        final Runnable[] syncBox = new Runnable[1];
        Runnable liveSyncRun = new Runnable() {
            @Override public void run() {
                if (syncBox[0] != null) syncBox[0].run();
            }
        };
        LinearLayout c1 = card(T("១. ជ្រើសឯកសារ"));
        c1.addView(fileSlotRow(0, T("ឯកសារ"), "*/*", T("ជ្រើសឯកសារសម្លេង ឬវីដេអូ")));
        c1.addView(liveRow(new int[]{0}, lp, liveSyncRun));
        col.addView(c1);
        col.addView(waveformCard(0));

        final double dur = fileAt(0) == null ? 60 : Math.max(1,
                AudioEngine.probeDurationSec(this, fileAt(0)));
        LinearLayout c2 = card(T("២. របៀបបំបែក"));
        final RadioGroup mode = radioChoice(c2, new String[]{
                T("បំបែកត្រង់ចំណុចមួយ (ជា ២ ឯកសារ)"),
                T("បំបែកស្មើគ្នា (ច្រើនឯកសារ)")}, 0);
        final SeekBar atSb = slider(c2, T("បំបែកត្រង់៖ %d (x0.1 វិនាទី)"),
                (int) (dur * 10), (int) (dur * 5));
        c2.addView(label(T("ចំនួនផ្នែកស្មើគ្នា៖")));
        final RadioGroup parts = radioChoice(c2, new String[]{T("២ ផ្នែក"), T("៣ ផ្នែក"), T("៤ ផ្នែក")}, 0);
        final CheckBox fadeEach = toggle(T("Fade in/out ខ្លីៗ គ្រប់ផ្នែក"), true);
        final double splitDur = dur;
        syncBox[0] = new Runnable() {
            @Override public void run() {
                lp.loopStartSec = 0;
                if (mode.getCheckedRadioButtonId() == 1)
                    lp.loopEndSec = atSb.getProgress() / 10.0;
                else
                    lp.loopEndSec = splitDur
                            / (parts.getCheckedRadioButtonId() + 1);
            }
        };
        c2.addView(fadeEach);
        col.addView(c2);

        final EditText nameF = outputNameField(col, "split");
        col.addView(saveFormatButtons(new FormatAction() {
            @Override public void start(final String format) {
                if (fileAt(0) == null) { toast(T("ជ្រើសឯកសារសិន")); return; }
                final boolean equal = mode.getCheckedRadioButtonId() == 2;
                final int partCount = parts.getCheckedRadioButtonId() + 1;
                final double at = atSb.getProgress() / 10.0;
                final boolean fade = fadeEach.isChecked();
                final String base = outName(nameF, "split", extFor(format)).replace(extFor(format), "");
                runJob(T("Split បំបែក"), new Job() {
                    @Override public List<File> run() throws Exception {
                        AudioEngine.Pcm pcm = decodeSlot(0);
                        double total = pcm.durationSec();
                        if (total <= 0.2) throw new Exception(T("ឯកសារខ្លីពេក បំបែកមិនបានទេ។"));
                        AudioEngine.Pcm[] pieces;
                        if (equal) {
                            pieces = AudioEngine.splitEqual(pcm, partCount);
                        } else {
                            double cut = Math.max(0.1, Math.min(at, total - 0.1));
                            pieces = new AudioEngine.Pcm[]{
                                    AudioEngine.trim(pcm, 0, cut),
                                    AudioEngine.trim(pcm, cut, total)};
                        }
                        List<File> made = new ArrayList<File>();
                        for (int i = 0; i < pieces.length; i++) {
                            AudioEngine.Pcm piece = fade
                                    ? AudioEngine.fade(pieces[i], 0.05, 0.05) : pieces[i];
                            File f = new File(outputsDir(), base + "-" + (i + 1) + extFor(format));
                            writeFormat(piece, f, format);
                            made.add(f);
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
        Runnable liveSyncRun = new Runnable() {
            @Override public void run() {
                if (syncBox[0] != null) syncBox[0].run();
            }
        };
        lp.sequence = true;
        if (files.isEmpty()) { files.add(null); files.add(null); }
        LinearLayout c1 = card(T("១. បញ្ជីឯកសារ (តាមលំដាប់ភ្ជាប់)"));
        double totalDur = 0;
        for (int i = 0; i < files.size(); i++) {
            final int slot = i;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            TextView nm = label((i + 1) + ". " + fileName(fileAt(i)));
            row.addView(nm, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(smallBtn("", T("ជ្រើសឯកសារទី ") + (i + 1), new View.OnClickListener() {
                @Override public void onClick(View v) {
                    pendingPickSlot = slot;
                    pickFile("audio/*", T("ជ្រើសឯកសារសម្លេង"));
                }
            }));
            row.addView(smallBtn("↑", T("រំកិលឡើង"), new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (slot > 0) {
                        Uri tmp = files.get(slot - 1);
                        files.set(slot - 1, files.get(slot));
                        files.set(slot, tmp);
                        openTool(OP_MERGE, true);
                    } else toast(T("នៅលើគេហើយ"));
                }
            }));
            row.addView(smallBtn("↓", T("រំកិលចុះ"), new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (slot < files.size() - 1) {
                        Uri tmp = files.get(slot + 1);
                        files.set(slot + 1, files.get(slot));
                        files.set(slot, tmp);
                        openTool(OP_MERGE, true);
                    } else toast(T("នៅក្រោមគេហើយ"));
                }
            }));
            row.addView(smallBtn("X", T("ដកចេញពីបញ្ជី"), new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (files.size() > 2) { files.remove(slot); openTool(OP_MERGE, true); }
                    else { files.set(slot, null); openTool(OP_MERGE, true); }
                }
            }));
            c1.addView(row);
            if (fileAt(i) != null) {
                double d = AudioEngine.probeDurationSec(this, fileAt(i));
                if (d > 0) totalDur += d;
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
        c1.addView(mutedLabel(T("រយៈពេលសរុបប្រហែល៖ ") + fmtSec(totalDur)));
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
                        AudioEngine.Pcm[] parts = new AudioEngine.Pcm[chosen.size()];
                        for (int i = 0; i < chosen.size(); i++) {
                            parts[i] = AudioEngine.decode(MainActivity.this, chosen.get(i));
                        }
                        AudioEngine.Pcm result = AudioEngine.concatMany(parts, xf);
                        if (norm) result = AudioEngine.normalize(result, 0.95);
                        File f = new File(outputsDir(), out);
                        writeFormat(result, f, format);
                        return one(f);
                    }
                });
            }
        }));
    }

    // ---- 4) Mix screen ----
    private void buildMixScreen(LinearLayout col) {
        final LiveDsp.Params lp = new LiveDsp.Params();
        final Runnable[] syncBox = new Runnable[1];
        Runnable liveSyncRun = new Runnable() {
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
                double[] g = new double[8]; java.util.Arrays.fill(g, 1);
                g[0] = vol1.getProgress() / 100.0;
                g[1] = vol2.getProgress() / 100.0;
                lp.trackGain = g;
                double[] d = new double[8];
                d[1] = delay.getProgress() / 10.0;
                lp.trackDelaySec = d;
            }
        };
        final CheckBox normalize = toggle(T("Normalize បន្ទាប់ពីលាយ (កុំឱ្យសម្លេងបែក)"), true);
        c2.addView(normalize);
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
                        writeFormat(result, f, format);
                        return one(f);
                    }
                });
            }
        }));
    }

    // ---- 5) Insert screen ----
    private void buildInsertScreen(LinearLayout col) {
        final LiveDsp.Params lp = new LiveDsp.Params();
        final Runnable[] syncBox = new Runnable[1];
        Runnable liveSyncRun = new Runnable() {
            @Override public void run() {
                if (syncBox[0] != null) syncBox[0].run();
            }
        };
        LinearLayout c1 = card(T("១. បទដើម និងបទបញ្ចូល"));
        c1.addView(fileSlotRow(0, T("បទដើម"), "audio/*", T("ជ្រើសបទដើម")));
        c1.addView(fileSlotRow(1, T("បទបញ្ចូល"), "audio/*", T("ជ្រើសបទបញ្ចូល")));
        c1.addView(liveRow(new int[]{0, 1}, lp, liveSyncRun));
        col.addView(c1);

        final double dur = fileAt(0) == null ? 60 : Math.max(1,
                AudioEngine.probeDurationSec(this, fileAt(0)));
        LinearLayout c2 = card(T("២. ទីតាំងបញ្ចូល"));
        final SeekBar atSb = slider(c2, T("បញ្ចូលត្រង់៖ %d (x0.1 វិនាទី)"),
                (int) (dur * 10), 0);
        final SeekBar volSb = slider(c2, T("សម្លេងបទបញ្ចូល៖ %d%%"), 150, 100);
        syncBox[0] = new Runnable() {
            @Override public void run() {
                double[] g = new double[8]; java.util.Arrays.fill(g, 1);
                g[1] = volSb.getProgress() / 100.0;
                lp.trackGain = g;
                double[] d = new double[8];
                d[1] = atSb.getProgress() / 10.0;
                lp.trackDelaySec = d;
            }
        };
        final CheckBox fadeIns = toggle(T("Fade in/out បទបញ្ចូល"), true);
        c2.addView(fadeIns);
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
                        AudioEngine.Pcm ins = AudioEngine.gain(decodeSlot(1), vol);
                        if (fade) ins = AudioEngine.fade(ins, 0.1, 0.1);
                        AudioEngine.Pcm result = AudioEngine.insert(decodeSlot(0), ins, at);
                        File f = new File(outputsDir(), out);
                        writeFormat(result, f, format);
                        return one(f);
                    }
                });
            }
        }));
    }

    // ---- 6) Multi-track screen ----
    private void buildMultiScreen(LinearLayout col) {
        final LiveDsp.Params lp = new LiveDsp.Params();
        final Runnable[] syncBox = new Runnable[1];
        Runnable liveSyncRun = new Runnable() {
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
                double[] g = new double[8]; java.util.Arrays.fill(g, 1);
                for (int i = 0; i < 4; i++)
                    g[i] = mutes[i].isChecked() ? 0
                            : vols[i].getProgress() / 100.0;
                lp.trackGain = g;
            }
        };
        LinearLayout c2 = card(T("បន្ថែម"));
        final CheckBox normalize = toggle(T("Normalize បន្ទាប់ពីលាយ"), true);
        c2.addView(normalize);
        c2.addView(mutedLabel(T("ជ្រើសយ៉ាងតិច ២ បទ។ បទដែលមិនជ្រើស ឬ Mute នឹងមិនចូលក្នុងលទ្ធផលទេ។")));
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
                runJob("Multi-track Edit", new Job() {
                    @Override public List<File> run() throws Exception {
                        AudioEngine.Pcm[] tracks = new AudioEngine.Pcm[slots.size()];
                        double[] vs = new double[slots.size()];
                        for (int i = 0; i < slots.size(); i++) {
                            tracks[i] = decodeSlot(slots.get(i));
                            vs[i] = volumes.get(i);
                        }
                        AudioEngine.Pcm result = AudioEngine.mixMany(tracks, vs);
                        if (norm) result = AudioEngine.normalize(result, 0.95);
                        File f = new File(outputsDir(), out);
                        writeFormat(result, f, format);
                        return one(f);
                    }
                });
            }
        }));
    }

    // ---- 7) Volume Booster screen ----
    private void buildVolumeScreen(LinearLayout col) {
        final LiveDsp.Params lp = new LiveDsp.Params();
        final Runnable[] syncBox = new Runnable[1];
        Runnable liveSyncRun = new Runnable() {
            @Override public void run() {
                if (syncBox[0] != null) syncBox[0].run();
            }
        };
        LinearLayout c1 = card(T("១. ជ្រើសឯកសារ"));
        c1.addView(fileSlotRow(0, T("ឯកសារ"), "audio/*", T("ជ្រើសឯកសារសម្លេង")));
        c1.addView(liveRow(new int[]{0}, lp, liveSyncRun));
        col.addView(c1);
        col.addView(waveformCard(0));

        LinearLayout c2 = card(T("២. កម្រិតសម្លេង"));
        final SeekBar gainSb = slider(c2, T("បង្កើនដល់៖ %d%%"), 200, 50);
        syncBox[0] = new Runnable() {
            @Override public void run() {
                lp.gainFactor = (100 + gainSb.getProgress()) / 100.0;
            }
        };
        // slider shows 0..200; display is offset in save (100 + progress)
        final CheckBox normalize = toggle(T("Normalize សិន មុនបង្កើន (សម្លេងស្មើ)"), false);
        c2.addView(normalize);
        infoText = mutedLabel(T("ចុច \"វិភាគកម្រិតសម្លេង\" ដើម្បីមើល Peak មុន/ក្រោយ។"));
        c2.addView(infoText);
        c2.addView(actionButton(T("វិភាគកម្រិតសម្លេង"), T("កំពុងវិភាគកម្រិតសម្លេង"),
                new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (fileAt(0) == null) { toast(T("ជ្រើសឯកសារសិន")); return; }
                final ProgressDialog pd = showProgress(T("កំពុងវិភាគ…"));
                new Thread(new Runnable() {
                    @Override public void run() {
                        String msg;
                        try {
                            AudioEngine.Pcm pcm = decodeSlot(0);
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
                                if (infoText != null) infoText.setText(m);
                                toast(T("វិភាគរួច"));
                            }
                        });
                    }
                }).start();
            }
        }));
        col.addView(c2);

        final EditText nameF = outputNameField(col, "volume");
        col.addView(saveFormatButtons(new FormatAction() {
            @Override public void start(final String format) {
                if (fileAt(0) == null) { toast(T("ជ្រើសឯកសារសិន")); return; }
                final double factor = (100 + gainSb.getProgress()) / 100.0;
                final boolean norm = normalize.isChecked();
                final String out = outName(nameF, "volume", extFor(format));
                runJob("Volume Booster", new Job() {
                    @Override public List<File> run() throws Exception {
                        AudioEngine.Pcm pcm = decodeSlot(0);
                        if (norm) pcm = AudioEngine.normalize(pcm, 0.95);
                        pcm = AudioEngine.gain(pcm, factor);
                        File f = new File(outputsDir(), out);
                        writeFormat(pcm, f, format);
                        return one(f);
                    }
                });
            }
        }));
    }

    // ---- 8) Video to MP3 screen ----
    private void buildV2Mp3Screen(LinearLayout col) {
        final LiveDsp.Params lp = new LiveDsp.Params();
        final Runnable[] syncBox = new Runnable[1];
        Runnable liveSyncRun = new Runnable() {
            @Override public void run() {
                if (syncBox[0] != null) syncBox[0].run();
            }
        };
        LinearLayout c1 = card(T("១. ជ្រើសវីដេអូ"));
        c1.addView(fileSlotRow(0, T("វីដេអូ"), "video/*", T("ជ្រើសវីដេអូ")));
        c1.addView(liveRow(new int[]{0}, lp, liveSyncRun));
        if (fileAt(0) != null) {
            c1.addView(mutedLabel(videoInfo(fileAt(0))));
        }
        col.addView(c1);

        final double dur = fileAt(0) == null ? 60 : Math.max(1,
                AudioEngine.probeDurationSec(this, fileAt(0)));
        LinearLayout c2 = card(T("២. ផ្នែកដែលយកសម្លេង (ទុកពេញ = ទាំងអស់)"));
        final SeekBar startSb = slider(c2, T("ចាប់ផ្តើម៖ %d (x0.1 វិនាទី)"), (int) (dur * 10), 0);
        final SeekBar endSb = slider(c2, T("បញ្ចប់៖ %d (x0.1 វិនាទី)"),
                (int) (dur * 10), (int) (dur * 10));
        final CheckBox normalize = toggle(T("Normalize សម្លេងដែលដកបាន"), false);
        syncBox[0] = new Runnable() {
            @Override public void run() {
                lp.loopStartSec = startSb.getProgress() / 10.0;
                lp.loopEndSec = endSb.getProgress() / 10.0;
            }
        };
        c2.addView(normalize);
        c2.addView(mutedLabel(T("ជ្រើសរក្សាទុកជា MP3 ឬ WAV នៅខាងក្រោម។ MP3 ពិត (192 kbps)។")));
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
                        AudioEngine.Pcm pcm = AudioEngine.trim(decodeSlot(0), start, end);
                        if (pcm.data.length == 0) throw new Exception(T("ផ្នែកដែលជ្រើសទទេ។"));
                        if (norm) pcm = AudioEngine.normalize(pcm, 0.95);
                        File f = new File(outputsDir(), out);
                        writeFormat(pcm, f, format);
                        return one(f);
                    }
                });
            }
        }));
    }

    private String videoInfo(Uri uri) {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(this, uri);
            String d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            String w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH);
            String h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT);
            double sec = d == null ? -1 : Long.parseLong(d) / 1000.0;
            return T("ព័ត៌មានវីដេអូ៖ រយៈពេល ") + fmtSec(sec)
                    + (w != null && h != null ? T("  •  ទំហំ ") + w + "x" + h : "");
        } catch (Exception e) {
            return T("ព័ត៌មានវីដេអូ៖ អានមិនបាន");
        } finally {
            try { r.release(); } catch (Exception ignored) { }
        }
    }

    // ---- 9) MP3 to Video screen ----
    private void buildMp32VScreen(LinearLayout col) {
        LinearLayout c1 = card(T("១. សម្លេង និងរូបភាព"));
        c1.addView(fileSlotRow(0, T("សម្លេង"), "audio/*", T("ជ្រើសឯកសារសម្លេង")));
        final LiveDsp.Params lp = new LiveDsp.Params();
        c1.addView(liveRow(new int[]{0}, lp, null));
        c1.addView(fileSlotRow(1, T("រូបភាព"), "image/*", T("ជ្រើសរូបភាព")));
        if (fileAt(1) != null) {
            ImageView iv = new ImageView(this);
            iv.setImageURI(fileAt(1));
            iv.setAdjustViewBounds(true);
            iv.setMaxHeight(dp(220));
            iv.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(220)));
            c1.addView(iv);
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
        col.addView(saveButton(T("បង្កើតវីដេអូ MP4"), new View.OnClickListener() {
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
                        File f = new File(outputsDir(), out);
                        VideoMaker.makeMp4(MainActivity.this, audio, image, f, wh[0], wh[1]);
                        return one(f);
                    }
                });
            }
        }));
    }

    // ---- 10) Noise Remover screen ----
    private void buildNoiseScreen(LinearLayout col) {
        final LiveDsp.Params lp = new LiveDsp.Params();
        final Runnable[] syncBox = new Runnable[1];
        Runnable liveSyncRun = new Runnable() {
            @Override public void run() {
                if (syncBox[0] != null) syncBox[0].run();
            }
        };
        lp.noiseOn = true;
        LinearLayout c1 = card(T("១. ជ្រើសឯកសារ"));
        c1.addView(fileSlotRow(0, T("ឯកសារ"), "audio/*", T("ជ្រើសឯកសារសម្លេង")));
        c1.addView(liveRow(new int[]{0}, lp, liveSyncRun));
        col.addView(c1);
        col.addView(waveformCard(0));

        LinearLayout c2 = card(T("២. កម្រិតសម្អាត"));
        final RadioGroup strength = radioChoice(c2, new String[]{
                T("ស្រាល — រក្សាសម្លេងដើមច្រើន"),
                T("មធ្យម — តុល្យភាព"),
                T("ខ្លាំង — ស្ងាត់ជាង តែសម្លេងអាចស្តើង")}, 1);
        final CheckBox normalize = toggle(T("Normalize បន្ទាប់ពីសម្អាត"), true);
        c2.addView(normalize);
        syncBox[0] = new Runnable() {
            @Override public void run() {
                double[] levels = {0.25, 0.5, 0.85};
                lp.noiseStrength = levels[Math.min(2,
                        Math.max(0, strength.getCheckedRadioButtonId() - 1))];
            }
        };
        c2.addView(mutedLabel(T("ការសម្អាតមូលដ្ឋាន (high-pass + noise gate)៖ ជួយសម្លេងរំខានថេរ និងសម្លេងទាបក្នុងចន្លោះស្ងាត់ មិនមែន AI ដកសម្លេងរំខានពេញលេញទេ។")));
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
                        AudioEngine.Pcm pcm = AudioEngine.noiseClean(decodeSlot(0), s);
                        if (norm) pcm = AudioEngine.normalize(pcm, 0.95);
                        File f = new File(outputsDir(), out);
                        writeFormat(pcm, f, format);
                        return one(f);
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
        Runnable liveSyncRun = new Runnable() {
            @Override public void run() {
                if (syncBox[0] != null) syncBox[0].run();
            }
        };
        lp.eqOn = true;
        LinearLayout c1 = card(T("១. ជ្រើសឯកសារ"));
        c1.addView(fileSlotRow(0, T("ឯកសារ"), "audio/*", T("ជ្រើសឯកសារសម្លេង")));
        c1.addView(liveRow(new int[]{0}, lp, liveSyncRun));
        col.addView(c1);
        col.addView(waveformCard(0));

        LinearLayout c2 = card(T("២. កែប្រេកង់ (-12 ដល់ +12 dB)"));
        final String[] bands = {T("60 Hz បាសជ្រៅ"), T("230 Hz បាស"), T("910 Hz កណ្តាល"),
                T("3.6 kHz ច្បាស់"), T("14 kHz ខ្ពស់")};
        final SeekBar[] eq = new SeekBar[5];
        for (int i = 0; i < 5; i++) eq[i] = eqSlider(c2, bands[i]);
        syncBox[0] = new Runnable() {
            @Override public void run() {
                double[] g = new double[5];
                for (int i = 0; i < 5; i++) g[i] = eq[i].getProgress() - 12;
                lp.eqDb = g;
            }
        };
        final int[][] presets = {
                {0, 0, 0, 0, 0},          // Flat
                {8, 6, 0, 2, 4},          // Bass
                {-4, -2, 5, 6, 3},        // Vocal
                {-2, 0, 2, 6, 9},         // Treble
        };
        final String[] presetNames = {T("Flat ធម្មតា"), T("Bass បាសខ្លាំង"), T("Vocal សម្លេងច្រៀង"), T("Treble ខ្ពស់ច្បាស់")};
        LinearLayout prow = new LinearLayout(this);
        prow.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < presets.length; i++) {
            final int idx = i;
            prow.addView(smallBtn(presetNames[i], T("ដាក់ Preset ") + presetNames[i],
                    new View.OnClickListener() {
                @Override public void onClick(View v) {
                    for (int b = 0; b < 5; b++) eq[b].setProgress(presets[idx][b] + 12);
                    toast("Preset " + presetNames[idx] + "");
                }
            }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        c2.addView(prow);
        final CheckBox normalize = toggle(T("Normalize បន្ទាប់ពីកែ (កុំឱ្យសម្លេងបែក)"), true);
        c2.addView(normalize);
        col.addView(c2);

        final EditText nameF = outputNameField(col, "equalizer");
        col.addView(saveFormatButtons(new FormatAction() {
            @Override public void start(final String format) {
                if (fileAt(0) == null) { toast(T("ជ្រើសឯកសារសិន")); return; }
                final double[] gains = new double[5];
                for (int i = 0; i < 5; i++) gains[i] = eq[i].getProgress() - 12;
                final boolean norm = normalize.isChecked();
                final String out = outName(nameF, "equalizer", extFor(format));
                runJob("Equalizer", new Job() {
                    @Override public List<File> run() throws Exception {
                        AudioEngine.Pcm pcm = AudioEngine.equalizer(decodeSlot(0), gains);
                        if (norm) pcm = AudioEngine.normalize(pcm, 0.95);
                        File f = new File(outputsDir(), out);
                        writeFormat(pcm, f, format);
                        return one(f);
                    }
                });
            }
        }));
    }

    // ---- 12) Text to Audio screen ----
    private void initTts() {
        if (tts != null) return;
        ttsReady = false;
        tts = new TextToSpeech(this, new TextToSpeech.OnInitListener() {
            @Override public void onInit(int status) {
                ttsReady = status == TextToSpeech.SUCCESS;
                if (ttsStatus != null) {
                    ttsStatus.setText(ttsReady
                            ? T("ម៉ាស៊ីនអានអត្ថបទ (TTS) រួចរាល់")
                            : T("ទូរស័ព្ទនេះគ្មានម៉ាស៊ីនអានអត្ថបទ (TTS) ទេ — សូមដំឡើង Google Text-to-Speech ពី Play Store។"));
                }
            }
        });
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
        tts.setPitch(pitch.getProgress() / 100f);
        tts.setSpeechRate(speed.getProgress() / 100f);
        return true;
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
        col.addView(c1);

        LinearLayout c2 = card(T("២. ភាសា និងសម្លេង"));
        final RadioGroup lang = radioChoice(c2, languageOptions(), Strings.lang);
        final SeekBar pitch = slider(c2, T("កម្ពស់សម្លេង Pitch៖ %d%%"), 200, 100);
        final SeekBar speed = slider(c2, T("ល្បឿនអាន Speed៖ %d%%"), 200, 100);
        // Re-speak instantly when pitch/speed slider is released.
        SeekBar.OnSeekBarChangeListener ttsLive =
                new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int pr,
                                                  boolean fromUser) {
                // Update the slider label (previous sibling).
                try {
                    LinearLayout par = (LinearLayout) sb.getParent();
                    int idx = par.indexOfChild(sb);
                    TextView lab = (TextView) par.getChildAt(idx - 1);
                    String fmt = sb == pitch
                            ? T("កម្ពស់សម្លេង Pitch៖ %d%%")
                            : T("ល្បឿនអាន Speed៖ %d%%");
                    lab.setText(String.format(Locale.US, fmt, pr));
                } catch (Exception ignored) { }
            }
            @Override public void onStartTrackingTouch(SeekBar sb) { }
            @Override public void onStopTrackingTouch(SeekBar sb) {
                String t = text.getText().toString().trim();
                if (!t.isEmpty() && applyTtsSettings(lang, pitch, speed)) {
                    tts.speak(t, TextToSpeech.QUEUE_FLUSH, null,
                            "pou-tts-preview");
                    toast(T("កំពុងអាន…"));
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
                String t = text.getText().toString().trim();
                if (t.isEmpty()) { toast(T("សរសេរអត្ថបទសិន")); return; }
                if (!applyTtsSettings(lang, pitch, speed)) return;
                tts.speak(t, TextToSpeech.QUEUE_FLUSH, null, "pou-tts-preview");
                toast(T("កំពុងអាន…"));
            }
        }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        btns.addView(actionButton(T("|| ឈប់អាន"), T("ឈប់អាន"), new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (tts != null) tts.stop();
                toast(T("ឈប់អានហើយ"));
            }
        }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        col.addView(btns);

        final EditText nameF = outputNameField(col, "text-to-audio");
        col.addView(saveFormatButtons(new FormatAction() {
            @Override public void start(final String format) {
                final String t = text.getText().toString().trim();
                if (t.isEmpty()) { toast(T("សរសេរអត្ថបទសិន")); return; }
                if (!applyTtsSettings(lang, pitch, speed)) return;
                busy(T("Text to Audio បង្កើតឯកសារសម្លេង"));
                final File out = new File(outputsDir(),
                        outName(nameF, "text-to-audio", extFor(format)));
                final File tmpWav = new File(outputsDir(),
                        "tts-tmp-" + stamp() + ".wav");
                final ProgressDialog pd = showProgress(T("កំពុងធ្វើ Text to Audio… សូមរង់ចាំ"));
                tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    @Override public void onStart(String id) { }
                    @Override public void onDone(String id) {
                        // Convert temp WAV to chosen format off-UI.
                        new Thread(new Runnable() {
                            @Override public void run() {
                                String err = null;
                                try {
                                    if ("mp3".equals(format)) {
                                        AudioEngine.Pcm pcm = AudioEngine.decode(
                                                MainActivity.this,
                                                android.net.Uri.fromFile(tmpWav));
                                        Mp3Encoder.encode(pcm, out);
                                        tmpWav.delete();
                                    } else if (!tmpWav.renameTo(out)) {
                                        throw new Exception(T("បង្កើតឯកសារសម្លេងមិនបានទេ — សាកអត្ថបទខ្លីជាង ឬភាសាផ្សេង។"));
                                    }
                                } catch (Throwable t) {
                                    err = t.getMessage();
                                    tmpWav.delete();
                                }
                                final String e2 = err;
                                runOnUiThread(new Runnable() {
                            @Override public void run() {
                                dismissProgress(pd);
                                if (isFinishing() || isDestroyed()) return;
                                if (e2 != null) { toast(e2); return; }
                                copyToMediaStore(out);
                                new AlertDialog.Builder(MainActivity.this)
                                        .setTitle(T("ជោគជ័យ"))
                                        .setMessage(T("រួចហើយ! ឯកសារនៅក្នុង Outputs៖\n• ") + out.getName())
                                        .setPositiveButton(T("មើល Outputs"), new android.content.DialogInterface.OnClickListener() {
                                            @Override public void onClick(android.content.DialogInterface d, int w) {
                                                busy(T("បើក Outputs ឯកសារ")); showOutputs();
                                            }
                                        })
                                        .setNegativeButton(T("នៅផ្ទាំងនេះ"), null)
                                        .show();
                            }
                                });
                            }
                        }).start();
                    }
                    @Override public void onError(String id) {
                        runOnUiThread(new Runnable() {
                            @Override public void run() {
                                dismissProgress(pd);
                                toast(T("បង្កើតឯកសារសម្លេងមិនបានទេ — សាកអត្ថបទខ្លីជាង ឬភាសាផ្សេង។"));
                            }
                        });
                    }
                });
                int r = tts.synthesizeToFile(t, null, tmpWav, "pou-tts-save");
                if (r != TextToSpeech.SUCCESS) {
                    dismissProgress(pd);
                    toast(T("ចាប់ផ្តើមបង្កើតសម្លេងមិនបានទេ"));
                }
            }
        }));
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
                if (recognizer != null) { try { recognizer.stopListening(); } catch (Exception ignored) { } }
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
        c3.addView(liveRow(new int[]{0}, new LiveDsp.Params(), null));
        c3.addView(mutedLabel(T("ចំណាំត្រង់ៗ៖ Android បំប្លែងបានតែសម្លេងនិយាយផ្ទាល់ចូលមីក្រូទេ មិនអាចអានឯកសារដោយផ្ទាល់បានទេ។ ចាក់ឯកសារស្តាប់ ហើយនិយាយតាម ឬប្រើមីក្រូខាងលើ។")));
        col.addView(c3);

        final EditText nameF = outputNameField(col, "speech-text");
        col.addView(saveButton(T("រក្សាទុកជាឯកសារអត្ថបទ"), new View.OnClickListener() {
            @Override public void onClick(View v) {
                final String t = sttResult.getText().toString();
                if (t.trim().isEmpty()) { toast(T("មិនទាន់មានអត្ថបទទេ")); return; }
                final String out = outName(nameF, "speech-text", ".txt");
                runJob(T("Speech to Text រក្សាទុកអត្ថបទ"), new Job() {
                    @Override public List<File> run() throws Exception {
                        File f = new File(outputsDir(), out);
                        FileOutputStream os = new FileOutputStream(f);
                        try { os.write(t.getBytes("UTF-8")); } finally { os.close(); }
                        return one(f);
                    }
                });
            }
        }));
    }

    private void startRecognition(RadioGroup lang) {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            toast(T("ទូរស័ព្ទនេះគ្មានសេវាបំប្លែងសម្លេងជាអត្ថបទទេ — សូមដំឡើង/បើក Google voice typing។"));
            return;
        }
        if (recognizer != null) { try { recognizer.destroy(); } catch (Exception ignored) { } }
        recognizer = SpeechRecognizer.createSpeechRecognizer(this);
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
                String msg;
                if (error == SpeechRecognizer.ERROR_NO_MATCH) msg = T("ស្តាប់មិនច្បាស់ទេ សាកនិយាយម្តងទៀត។");
                else if (error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) msg = T("មិនឮសម្លេងទេ សាកម្តងទៀត។");
                else if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) msg = T("មិនបានអនុញ្ញាតមីក្រូហ្វូនទេ។");
                else if (error == SpeechRecognizer.ERROR_NETWORK || error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT)
                    msg = T("ត្រូវការអ៊ីនធឺណិតសម្រាប់បំប្លែងសម្លេង។");
                else if (error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED
                        || error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE)
                    msg = T("ភាសានេះមិនគាំទ្រលើទូរស័ព្ទនេះទេ សាកភាសាអង់គ្លេស។");
                else msg = T("មានបញ្ហា (កូដ ") + error + T(") សាកម្តងទៀត។");
                if (sttStatus != null) sttStatus.setText(msg);
                toast(msg);
            }
            @Override public void onResults(Bundle results) {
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
        try {
            recognizer.startListening(i);
            busy(T("កំពុងស្តាប់សម្លេង"));
        } catch (Exception e) {
            toast(T("ចាប់ផ្តើមស្តាប់មិនបានទេ៖ ") + e.getMessage());
        }
    }

    // ---- 14) Voice Changer screen ----
    private void buildVoiceScreen(LinearLayout col) {
        final LiveDsp.Params lp = new LiveDsp.Params();
        final Runnable[] syncBox = new Runnable[1];
        Runnable liveSyncRun = new Runnable() {
            @Override public void run() {
                if (syncBox[0] != null) syncBox[0].run();
            }
        };
        LinearLayout c1 = card(T("១. ជ្រើសឯកសារ"));
        c1.addView(fileSlotRow(0, T("ឯកសារ"), "audio/*", T("ជ្រើសឯកសារសម្លេង")));
        c1.addView(liveRow(new int[]{0}, lp, liveSyncRun));
        col.addView(c1);
        col.addView(waveformCard(0));

        LinearLayout c2 = card(T("២. ជ្រើសសម្លេងថ្មី"));
        final RadioGroup effect = radioChoice(c2, new String[]{
                T("Deep — សម្លេងធ្ងន់ជ្រៅ"),
                T("Chipmunk — សម្លេងតូចខ្ពស់"),
                T("Robot — សម្លេងរ៉ូបូត"),
                T("Echo — សម្លេងខ្ទ័រ"),
                T("Reverb — សម្លេងដូចក្នុងបន្ទប់ធំ")}, 0);
        final SeekBar strength = slider(c2, T("កម្រិតប្តូរ៖ %d%%"), 100, 60);
        syncBox[0] = new Runnable() {
            @Override public void run() {
                lp.voiceFx = effect.getCheckedRadioButtonId() - 1;
                lp.voiceStrength = strength.getProgress() / 100.0;
            }
        };
        final CheckBox normalize = toggle(T("Normalize បន្ទាប់ពីប្តូរ"), true);
        c2.addView(normalize);
        c2.addView(mutedLabel(T("Deep/Chipmunk ប្តូរកម្ពស់សម្លេង (រយៈពេលនឹងខ្លី/វែងតាម)។ Robot/Echo/Reverb រក្សារយៈពេលប្រហែលដើម។")));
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
                        else if (fx == 2) pcm = AudioEngine.ringModulate(pcm, 30 + 70 * s, 0.3 + 0.7 * s);
                        else if (fx == 3) pcm = AudioEngine.echo(pcm, 0.25, 0.3 + 0.5 * s, 0.55);
                        else pcm = AudioEngine.reverb(pcm, s);
                        if (norm) pcm = AudioEngine.normalize(pcm, 0.95);
                        File f = new File(outputsDir(), out);
                        writeFormat(pcm, f, format);
                        return one(f);
                    }
                });
            }
        }));
    }

    // ---- 15) Recorder screen ----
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
        List<File> recs = recordings();
        if (recs.isEmpty()) {
            c2.addView(mutedLabel(T("មិនទាន់មានសម្លេងថតទេ។ ចុច ថត សិន។")));
        }
        SimpleDateFormat fmt = new SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.US);
        for (final File f : recs) {
            LinearLayout r = new LinearLayout(this);
            r.setOrientation(LinearLayout.VERTICAL);
            r.setPadding(0, dp(6), 0, dp(6));
            r.addView(label(f.getName() + "\n" + (f.length() / 1024) + " KB • "
                    + fmt.format(new Date(f.lastModified()))));
            LinearLayout btns = new LinearLayout(this);
            btns.setOrientation(LinearLayout.HORIZONTAL);
            btns.addView(smallBtn(T("ចាក់"), T("ចាក់ ") + f.getName(), new View.OnClickListener() {
                @Override public void onClick(View v) { playPreview(SimpleFileProvider.uriFor(f), 0); }
            }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            btns.addView(smallBtn("Trim", T("យកទៅកាត់ Trim"), new View.OnClickListener() {
                @Override public void onClick(View v) {
                    files.clear();
                    setFileAt(0, SimpleFileProvider.uriFor(f));
                    openTool(OP_TRIM, true);
                }
            }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            btns.addView(smallBtn(T("ចែករំលែក"), T("ចែករំលែក ") + f.getName(), new View.OnClickListener() {
                @Override public void onClick(View v) { shareFile(f); }
            }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            btns.addView(smallBtn(T("លុប"), T("លុប ") + f.getName(), new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (f.delete()) { toast(T("លុបហើយ")); openTool(OP_REC, true); }
                    else toast(T("លុបមិនបានទេ"));
                }
            }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            r.addView(btns);
            c2.addView(r);
        }
        col.addView(c2);
    }

    private List<File> recordings() {
        List<File> list = new ArrayList<File>();
        File[] all = outputsDir().listFiles();
        if (all != null) {
            for (File f : all) {
                if (f.isFile() && f.getName().startsWith("rec-")) list.add(f);
            }
        }
        File[] arr = list.toArray(new File[0]);
        Arrays.sort(arr, new Comparator<File>() {
            @Override public int compare(File a, File b) {
                return Long.compare(b.lastModified(), a.lastModified());
            }
        });
        return Arrays.asList(arr);
    }

    private String recTimerLabel() {
        long ms = System.currentTimeMillis() - recStartMs - recPausedTotalMs;
        if (recPaused) ms -= (System.currentTimeMillis() - recPauseStartMs);
        if (ms < 0) ms = 0;
        long sec = ms / 1000;
        return String.format(Locale.US, "%02d:%02d", sec / 60, sec % 60);
    }

    private final Runnable recTicker = new Runnable() {
        @Override public void run() {
            if (!recording) return;
            if (recTimerText != null) recTimerText.setText(recTimerLabel());
            if (recLevelBar != null && recorder != null && !recPaused) {
                try {
                    int amp = recorder.getMaxAmplitude();
                    recLevelBar.setProgress(Math.min(100, amp * 100 / 32767));
                } catch (Exception ignored) { }
            }
            recHandler.postDelayed(this, 120);
        }
    };

    private void startRecording() {
        if (recording) { toast(T("កំពុងថតហើយ")); return; }
        stopPlayer();
        recFile = new File(outputsDir(), "rec-" + stamp() + ".m4a");
        try {
            recorder = new MediaRecorder();
            recorder.setAudioSource(MediaRecorder.AudioSource.MIC);
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            recorder.setAudioEncodingBitRate(128000);
            recorder.setAudioSamplingRate(44100);
            recorder.setOutputFile(recFile.getAbsolutePath());
            recorder.prepare();
            recorder.start();
            recording = true;
            recPaused = false;
            recPausedTotalMs = 0;
            recStartMs = System.currentTimeMillis();
            recHandler.post(recTicker);
            toast(T("កំពុងថត… និយាយបានហើយ"));
        } catch (Exception e) {
            toast(T("ចាប់ផ្តើមថតមិនបានទេ៖ ") + e.getMessage());
            if (recorder != null) { try { recorder.release(); } catch (Exception ignored) { } recorder = null; }
            recording = false;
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
        String name = recFile == null ? "" : recFile.getName();
        try {
            recorder.stop();
            toast(T("រក្សាទុកសម្លេងថតហើយ ") + name);
            if (recFile != null) copyToMediaStore(recFile);
        } catch (Exception e) {
            toast(T("ថតខ្លីពេក ឬមានបញ្ហា — សាកថតយូរជាងនេះ។"));
            if (recFile != null && recFile.length() == 0) recFile.delete();
        } finally {
            try { recorder.release(); } catch (Exception ignored) { }
            recorder = null;
            recording = false;
            recPaused = false;
            recHandler.removeCallbacks(recTicker);
            if (recLevelBar != null) recLevelBar.setProgress(0);
            if (OP_REC.equals(currentOp)) openTool(OP_REC, true);
        }
    }

    // ---- 16) Convert to WAV screen ----
    // ---- 17) Mastering screen (v1.8) ----
    private void buildMasteringScreen(LinearLayout col) {
        final LiveDsp.Params lp = new LiveDsp.Params();
        final Runnable[] syncBox = new Runnable[1];
        Runnable liveSyncRun = new Runnable() {
            @Override public void run() {
                if (syncBox[0] != null) syncBox[0].run();
            }
        };
        lp.masterOn = true;
        LinearLayout c1 = card(T("១. ជ្រើសឯកសារ"));
        c1.addView(fileSlotRow(0, T("ឯកសារ"), "*/*", T("ជ្រើសឯកសារសម្លេង ឬវីដេអូ")));
        c1.addView(liveRow(new int[]{0}, lp, liveSyncRun));
        col.addView(c1);
        col.addView(waveformCard(0));

        LinearLayout c2 = card(T("២. Preset ស្រាប់"));
        final RadioGroup preset = radioChoice(c2, new String[]{
                T("Loud — ខ្លាំងបំផុត"), T("Clear — ច្បាស់"),
                T("Warm — ក្តៅទន់"), T("Punchy — បាសបុក")}, 0);

        LinearLayout c3 = card(T("៣. កែដោយខ្លួនឯង"));
        // loudness slider: progress 0..18 -> target -24+progress dB
        final SeekBar loudSb = slider(c3, T("កម្រិតសម្លេងគោលដៅ៖ %d (ដក ២៤ = dB)"), 18, 10);
        // ceiling: 0..6 -> -progress dB
        final SeekBar ceilSb = slider(c3, T("Limiter Ceiling៖ -%d dB"), 6, 1);
        // width: 0..200 -> /100
        final SeekBar widthSb = slider(c3, T("ទទឹង Stereo៖ %d%%"), 200, 100);
        // bass/treble: 0..24 -> -12..+12
        final SeekBar bassSb = slider(c3, T("បាស Bass៖ %d (ដក ១២ = dB)"), 24, 12);
        final SeekBar trebSb = slider(c3, T("ខ្ពស់ Treble៖ %d (ដក ១២ = dB)"), 24, 12);
        final CheckBox normalize = toggle(T("Normalize — កែសម្លេងឱ្យស្មើកម្រិត"), true);
        c3.addView(normalize);
        syncBox[0] = new Runnable() {
            @Override public void run() {
                lp.masterBassDb = bassSb.getProgress() - 12;
                lp.masterTrebDb = trebSb.getProgress() - 12;
                lp.masterWidth = widthSb.getProgress() / 100.0;
                lp.masterCeilingDb = -ceilSb.getProgress();
                lp.masterGainDb = (-24 + loudSb.getProgress()) + 14;
            }
        };
        c3.addView(actionButton(T("ប្រើ Preset ទៅលើ Slider"), T("អនុវត្ត Preset Mastering"),
                new View.OnClickListener() {
            @Override public void onClick(View v) {
                int p = preset.getCheckedRadioButtonId();
                if (p == 1) { // Loud
                    loudSb.setProgress(14); ceilSb.setProgress(1);
                    widthSb.setProgress(110); bassSb.setProgress(15); trebSb.setProgress(14);
                } else if (p == 2) { // Clear
                    loudSb.setProgress(10); ceilSb.setProgress(1);
                    widthSb.setProgress(100); bassSb.setProgress(11); trebSb.setProgress(16);
                } else if (p == 3) { // Warm
                    loudSb.setProgress(8); ceilSb.setProgress(2);
                    widthSb.setProgress(90); bassSb.setProgress(16); trebSb.setProgress(10);
                } else { // Punchy
                    loudSb.setProgress(12); ceilSb.setProgress(1);
                    widthSb.setProgress(120); bassSb.setProgress(18); trebSb.setProgress(13);
                }
                toast(T("កំណត់ Preset ហើយ"));
            }
        }));

        // AI Mastering card (v1.9): on-device analysis chooses settings.
        LinearLayout aiCard = card(T("AI Mastering — វិភាគ និងកំណត់ស្វ័យប្រវត្តិ"));
        aiCard.addView(mutedLabel(T("AI វិភាគសម្លេងក្នុងទូរស័ព្ទផ្ទាល់ (មិនប្រើអ៊ីនធឺណិត) ហើយជ្រើស Preset និងការកំណត់ល្អបំផុតឱ្យ។ កែដោយខ្លួនឯងនៅខាងក្រោមបាន។")));
        final TextView aiResult = mutedLabel(T("ជ្រើសឯកសារ រួចចុច AI Mastering"));
        aiCard.addView(aiResult);
        aiCard.addView(actionButton(T("AI Mastering ឥឡូវ"), T("AI កំពុងវិភាគសម្លេង"),
                new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (fileAt(0) == null) { toast(T("ជ្រើសឯកសារសិន")); return; }
                final ProgressDialog pd = showProgress(T("AI កំពុងវិភាគសម្លេង…"));
                new Thread(new Runnable() {
                    @Override public void run() {
                        try {
                            AudioEngine.Pcm pcm = decodeSlot(0);
                            final AudioEngine.AiMaster a = AudioEngine.aiAnalyze(pcm);
                            runOnUiThread(new Runnable() {
                                @Override public void run() {
                                    if (isFinishing() || isDestroyed()) return;
                                    pd.setMessage(T("AI កំពុងអនុវត្តការកំណត់…"));
                                }
                            });
                            // Apply chosen settings to preset + sliders.
                            final String[] presetNames = {
                                    T("Loud — ខ្លាំងបំផុត"), T("Clear — ច្បាស់"),
                                    T("Warm — ក្តៅទន់"), T("Punchy — បាសបុក")};
                            runOnUiThread(new Runnable() {
                                @Override public void run() {
                                    dismissProgress(pd);
                                    if (isFinishing() || isDestroyed()) return;
                                    preset.check(a.preset + 1);
                                    loudSb.setProgress((int) Math.round(a.targetDb + 24));
                                    ceilSb.setProgress((int) Math.round(-a.ceilingDb));
                                    widthSb.setProgress((int) Math.round(a.width * 100));
                                    bassSb.setProgress((int) Math.round(a.bassDb + 12));
                                    trebSb.setProgress((int) Math.round(a.trebleDb + 12));
                                    normalize.setChecked(true);
                                    aiResult.setText(String.format(Locale.US,
                                            T("AI វិភាគរួច\nLoudness៖ %.1f dBFS  •  Peak៖ %.1f dBFS\nDynamic Range៖ %.1f dB\nBass %.0f%%  •  Mid %.0f%%  •  Treble %.0f%%\nទទឹង Stereo៖ %.2f\nAI ជ្រើស៖ %s\nគោលដៅ %.0f dB, Ceiling %.1f dB, Bass %+.1f, Treble %+.1f, Width %.0f%%\nរួចចុចរក្សាទុកជា MP3/WAV នៅខាងក្រោម។"),
                                            a.loudnessDb, a.peakDb, a.dynamicRangeDb,
                                            a.bassPct, a.midPct, a.treblePct,
                                            a.stereoWidth, presetNames[a.preset],
                                            a.targetDb, a.ceilingDb, a.bassDb,
                                            a.trebleDb, a.width * 100));
                                    toast(T("AI Mastering រួចហើយ"));
                                }
                            });
                        } catch (final Throwable t) {
                            runOnUiThread(new Runnable() {
                                @Override public void run() {
                                    dismissProgress(pd);
                                    aiResult.setText(T("វិភាគមិនបានទេ៖ ") + t.getMessage());
                                    toast(T("វិភាគមិនបានទេ៖ ") + t.getMessage());
                                }
                            });
                        }
                    }
                }).start();
            }
        }));
        col.addView(aiCard);
        col.addView(c2);
        col.addView(c3);

        LinearLayout c4 = card(T("៤. វិភាគសម្លេង"));
        final TextView analysis = mutedLabel(T("ជ្រើសឯកសារ រួចចុចវិភាគ"));
        c4.addView(analysis);
        c4.addView(actionButton(T("វិភាគ Peak / Loudness"), T("វិភាគសម្លេង Mastering"),
                new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (fileAt(0) == null) { toast(T("ជ្រើសឯកសារសិន")); return; }
                final ProgressDialog pd = showProgress(T("កំពុងវិភាគសម្លេង… សូមរង់ចាំ"));
                new Thread(new Runnable() {
                    @Override public void run() {
                        String msg;
                        try {
                            AudioEngine.Pcm pcm = decodeSlot(0);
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
                                analysis.setText(m);
                                toast(T("វិភាគរួចហើយ"));
                            }
                        });
                    }
                }).start();
            }
        }));
        col.addView(c4);

        final EditText nameF = outputNameField(col, "mastered");
        col.addView(saveFormatButtons(new FormatAction() {
            @Override public void start(final String format) {
                if (fileAt(0) == null) { toast(T("ជ្រើសឯកសារសិន")); return; }
                final double target = -24 + loudSb.getProgress();
                final double ceil = -ceilSb.getProgress();
                final double width = widthSb.getProgress() / 100.0;
                final double bass = bassSb.getProgress() - 12;
                final double treb = trebSb.getProgress() - 12;
                final boolean norm = normalize.isChecked();
                final String out = outName(nameF, "mastered", extFor(format));
                runJob(T("AI Mastering សម្លេងចុងក្រោយដោយ AI"), new Job() {
                    @Override public List<File> run() throws Exception {
                        AudioEngine.Pcm pcm = AudioEngine.mastering(
                                decodeSlot(0), bass, treb, width, target, ceil);
                        if (norm) pcm = AudioEngine.normalize(pcm,
                                Math.pow(10.0, ceil / 20.0));
                        File f = new File(outputsDir(), out);
                        writeFormat(pcm, f, format);
                        return one(f);
                    }
                });
            }
        }));
    }

    private void buildWavScreen(LinearLayout col) {
        LinearLayout c1 = card(T("១. ជ្រើសឯកសារ"));
        c1.addView(fileSlotRow(0, T("ឯកសារ"), "*/*", T("ជ្រើសឯកសារសម្លេង ឬវីដេអូ")));
        final LiveDsp.Params lp = new LiveDsp.Params();
        c1.addView(liveRow(new int[]{0}, lp, null));
        col.addView(c1);

        final double dur = fileAt(0) == null ? -1
                : AudioEngine.probeDurationSec(this, fileAt(0));
        LinearLayout c2 = card(T("២. ទម្រង់ WAV ចេញ"));
        final int[] rates = {16000, 22050, 44100, 48000};
        final RadioGroup rate = radioChoice(c2, new String[]{
                T("16,000 Hz — ឯកសារតូច (សម្លេងនិយាយ)"),
                T("22,050 Hz — មធ្យម"),
                T("44,100 Hz — ស្តង់ដារតន្ត្រី"),
                T("48,000 Hz — វីដេអូ/អាជីព")}, 2);
        final RadioGroup chans = radioChoice(c2, new String[]{
                T("Stereo — ២ ឆានែល"), T("Mono — ១ ឆានែល (តូចជាង)")}, 0);
        c2.addView(mutedLabel(T("16-bit PCM WAV (RIFF) — គុណភាពពេញ មិនបង្ហាប់។")));
        final TextView estimate = mutedLabel("");
        c2.addView(estimate);
        Runnable updateEstimate = new Runnable() {
            @Override public void run() {
                if (dur <= 0) {
                    estimate.setText(T("ទំហំប៉ាន់ស្មាន៖ ជ្រើសឯកសារសិន"));
                } else {
                    int r = rates[Math.min(3, rate.getCheckedRadioButtonId() - 1)];
                    int ch = chans.getCheckedRadioButtonId() == 1 ? 2 : 1;
                    double mb = dur * r * ch * 2 / 1048576.0;
                    estimate.setText(String.format(Locale.US,
                            T("ទំហំប៉ាន់ស្មាន៖ %.1f MB (រយៈពេល %s)"), mb, fmtSec(dur)));
                }
            }
        };
        rate.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(RadioGroup g, int id) {
                RadioButton rb = (RadioButton) g.findViewById(id);
                if (rb != null) toast(T("ជ្រើស៖ ") + rb.getText());
                updateEstimate.run();
            }
        });
        chans.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(RadioGroup g, int id) {
                RadioButton rb = (RadioButton) g.findViewById(id);
                if (rb != null) toast(T("ជ្រើស៖ ") + rb.getText());
                updateEstimate.run();
            }
        });
        updateEstimate.run();
        col.addView(c2);

        final EditText nameF = outputNameField(col, "converted");
        col.addView(saveFormatButtons(new FormatAction() {
            @Override public void start(final String format) {
                if (fileAt(0) == null) { toast(T("ជ្រើសឯកសារសិន")); return; }
                final int r = rates[Math.min(3, rate.getCheckedRadioButtonId() - 1)];
                final int ch = chans.getCheckedRadioButtonId() == 1 ? 2 : 1;
                final String out = outName(nameF, "converted", extFor(format));
                runJob("Convert to WAV", new Job() {
                    @Override public List<File> run() throws Exception {
                        AudioEngine.Pcm pcm = AudioEngine.resample(decodeSlot(0), r, ch);
                        File f = new File(outputsDir(), out);
                        writeFormat(pcm, f, format);
                        return one(f);
                    }
                });
            }
        }));
    }

    // ------------------------------------------------------------------
    // MediaStore copy (best-effort)
    // ------------------------------------------------------------------
    private void copyToMediaStore(File f) {
        try {
            boolean video = f.getName().toLowerCase().endsWith(".mp4");
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, f.getName());
            v.put(MediaStore.MediaColumns.MIME_TYPE, mimeFor(f));
            if (Build.VERSION.SDK_INT >= 29) {
                v.put(MediaStore.MediaColumns.RELATIVE_PATH,
                        (video ? "Movies" : "Music") + "/AudioEditor");
            }
            Uri collection = video
                    ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                    : MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
            Uri uri = getContentResolver().insert(collection, v);
            if (uri == null) return;
            OutputStream os = null;
            FileInputStream in = null;
            try {
                os = getContentResolver().openOutputStream(uri);
                if (os == null) throw new java.io.IOException("no stream");
                in = new FileInputStream(f);
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
                os.flush();
            } catch (Throwable t) {
                try { getContentResolver().delete(uri, null, null); } catch (Throwable ignored) { }
                throw t;
            } finally {
                if (in != null) try { in.close(); } catch (Exception ignored) { }
                if (os != null) try { os.close(); } catch (Exception ignored) { }
            }
        } catch (Throwable ignored) {
            // App-folder copy in Outputs is the primary result.
        }
    }
}
