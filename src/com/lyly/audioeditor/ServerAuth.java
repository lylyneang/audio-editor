package com.lyly.audioeditor;

import android.content.Context;

import com.google.android.gms.tasks.OnCompleteListener;
import com.google.android.gms.tasks.Task;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.auth.AuthResult;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.EmailAuthProvider;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.auth.GetTokenResult;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * Server account: Firebase Auth (Email/Password), project
 * audio-editor-bdd88. Account lives on the Firebase server:
 * register/login on any phone, password reset by email.
 * Firebase caches the signed-in user on-device, so a logged-in
 * account keeps working offline. Config mirrors
 * google-services.json in the project root (manual init, no
 * google-services Gradle plugin needed). The API key is a
 * public app identifier, not a secret.
 */
public final class ServerAuth {
    public interface Done { void run(boolean ok, String error); }

    private static boolean started;

    /** Trusted server time (Firestore Date header) from the
     *  latest Server PRO check, 0 when unavailable. Used
     *  to repair/advance the clock high-water mark and to
     *  judge grant expiry without trusting the wall clock. */
    private static volatile long lastServerNowMs;

    public static long lastServerNowMs() {
        return lastServerNowMs;
    }

    private ServerAuth() { }

    public static synchronized void init(Context ctx) {
        if (started) return;
        started = true;
        try {
            if (FirebaseApp.getApps(ctx).isEmpty()) {
                FirebaseOptions options = new FirebaseOptions.Builder()
                        .setApiKey("AIzaSyAITn0o47dHYQ1xt_Am9o3KvxxtQU1vjwY")
                        .setApplicationId("1:276962867895:android:042c1874ef7ed103562b32")
                        .setProjectId("audio-editor-bdd88")
                        .setGcmSenderId("276962867895")
                        .setStorageBucket("audio-editor-bdd88.firebasestorage.app")
                        .build();
                FirebaseApp.initializeApp(ctx, options);
            }
        } catch (Throwable ignored) {
            // Server account unavailable: local account still works.
        }
    }

    private static FirebaseAuth auth() {
        try { return FirebaseAuth.getInstance(); }
        catch (Throwable t) { return null; }
    }

    /** Cached server user email (works offline), or "". */
    public static String currentEmail() {
        try {
            FirebaseAuth a = auth();
            FirebaseUser u = a == null ? null : a.getCurrentUser();
            return u == null || u.getEmail() == null
                    ? "" : u.getEmail();
        } catch (Throwable t) {
            return "";
        }
    }

    /**
     * Register, then send the Firebase verification email
     * (v1.24). Done ok=true means the account was created;
     * error is "" when the verification email was sent, or
     * "verify-send-failed" when only the email failed (the
     * account still exists and RESEND can retry). The app
     * stays usable while unverified; only Server PRO waits.
     */
    public static void register(String email, String password,
                                final Done done) {
        FirebaseAuth a = auth();
        if (a == null) { done.run(false, "no-server"); return; }
        a.createUserWithEmailAndPassword(email, password)
                .addOnCompleteListener(
                        new OnCompleteListener<AuthResult>() {
            @Override public void onComplete(Task<AuthResult> t) {
                if (!t.isSuccessful()) {
                    done.run(false, errorOf(t));
                    return;
                }
                sendVerificationEmail(new Done() {
                    @Override public void run(boolean ok,
                                              String error) {
                        done.run(true, ok ? ""
                                : "verify-send-failed");
                    }
                });
            }
        });
    }

    /**
     * Cached verification state (works offline):
     * ProLogic.VERIFY_NO_SERVER_USER / VERIFY_UNVERIFIED /
     * VERIFY_VERIFIED. May be stale after the user taps the
     * link in their mail app: reloadVerification() refreshes.
     */
    public static int emailVerifiedState() {
        try {
            FirebaseAuth a = auth();
            FirebaseUser u = a == null ? null : a.getCurrentUser();
            if (u == null) return ProLogic.VERIFY_NO_SERVER_USER;
            return u.isEmailVerified()
                    ? ProLogic.VERIFY_VERIFIED
                    : ProLogic.VERIFY_UNVERIFIED;
        } catch (Throwable t) {
            return ProLogic.VERIFY_NO_SERVER_USER;
        }
    }

    /** Send (or resend) the verification email. */
    public static void sendVerificationEmail(final Done done) {
        FirebaseAuth a = auth();
        FirebaseUser u = a == null ? null : a.getCurrentUser();
        if (u == null) { done.run(false, "no-server-user"); return; }
        if (u.isEmailVerified()) { done.run(true, ""); return; }
        u.sendEmailVerification().addOnCompleteListener(
                new OnCompleteListener<Void>() {
            @Override public void onComplete(Task<Void> t) {
                done.run(t.isSuccessful(), errorOf(t));
            }
        });
    }

    public interface VerifyDone {
        /** ok=false: check failed (offline), state is the
         *  cached state; ok=true: state is fresh from server. */
        void run(boolean ok, int state, String error);
    }

    /**
     * CHECK AGAIN: reload the user from Firebase so a link
     * tapped in the mail app is seen without re-login.
     */
    public static void reloadVerification(final VerifyDone done) {
        FirebaseAuth a = auth();
        FirebaseUser u = a == null ? null : a.getCurrentUser();
        if (u == null) {
            done.run(false, ProLogic.VERIFY_NO_SERVER_USER,
                    "no-server-user");
            return;
        }
        u.reload().addOnCompleteListener(
                new OnCompleteListener<Void>() {
            @Override public void onComplete(Task<Void> t) {
                done.run(t.isSuccessful(), emailVerifiedState(),
                        errorOf(t));
            }
        });
    }

    public static void login(String email, String password,
                             final Done done) {
        FirebaseAuth a = auth();
        if (a == null) { done.run(false, "no-server"); return; }
        a.signInWithEmailAndPassword(email, password)
                .addOnCompleteListener(
                        new OnCompleteListener<AuthResult>() {
            @Override public void onComplete(Task<AuthResult> t) {
                done.run(t.isSuccessful(), errorOf(t));
            }
        });
    }

    public static void resetPassword(String email, final Done done) {
        FirebaseAuth a = auth();
        if (a == null) { done.run(false, "no-server"); return; }
        a.sendPasswordResetEmail(email).addOnCompleteListener(
                new OnCompleteListener<Void>() {
            @Override public void onComplete(Task<Void> t) {
                done.run(t.isSuccessful(), errorOf(t));
            }
        });
    }

    /** Cached server user uid (works offline), or "". */
    public static String currentUid() {
        try {
            FirebaseAuth a = auth();
            FirebaseUser u = a == null ? null : a.getCurrentUser();
            return u == null ? "" : u.getUid();
        } catch (Throwable t) {
            return "";
        }
    }

    public interface ProDone {
        /** untilMs: 0 = checked, no grant; -1 = check failed
         *  (offline/rules) keep cache;
         *  ProLogic.SERVER_PRO_UNVERIFIED = email not verified,
         *  grant held (clear cache, prompt to verify);
         *  else grant expiry. */
        void run(long untilMs);
    }

    /**
     * Free PRO granted by the owner on the Server: read
     * Firestore proGrants/{email} and users/{uid} via REST
     * with the signed-in user's ID token. Rules allow a
     * user to read only their own grant; only the owner
     * (Firebase Console) can write. Never blocks the app.
     */
    public static void checkServerPro(final ProDone done) {
        FirebaseAuth a = auth();
        final FirebaseUser u = a == null ? null : a.getCurrentUser();
        if (u == null || u.getEmail() == null) {
            done.run(-1);
            return;
        }
        // Reload first: a verification link tapped in the
        // mail app must count without re-login. Reload
        // failure (offline) keeps the cached state; a cached
        // unverified user is held, never granted.
        u.reload().addOnCompleteListener(
                new OnCompleteListener<Void>() {
            @Override public void onComplete(Task<Void> rt) {
                if (!u.isEmailVerified()) {
                    done.run(ProLogic.SERVER_PRO_UNVERIFIED);
                    return;
                }
                fetchServerPro(u, done);
            }
        });
    }

    private static void fetchServerPro(final FirebaseUser u,
                                       final ProDone done) {
        // Force-refresh so the ID token carries the fresh
        // email_verified claim Firestore rules check.
        u.getIdToken(true).addOnCompleteListener(
                new OnCompleteListener<GetTokenResult>() {
            @Override public void onComplete(
                    Task<GetTokenResult> t) {
                if (!t.isSuccessful() || t.getResult() == null
                        || t.getResult().getToken() == null) {
                    done.run(-1);
                    return;
                }
                final String token = t.getResult().getToken();
                final String email = u.getEmail()
                        .trim().toLowerCase(java.util.Locale.US);
                final String uid = u.getUid();
                new Thread(new Runnable() {
                    @Override public void run() {
                        lastServerNowMs = 0L;
                        long best = 0;
                        boolean anyOk = false;
                        String[] docs = {
                            "proGrants/" + enc(email),
                            "users/" + enc(uid)};
                        for (String doc : docs) {
                            String json = firestoreGet(doc, token);
                            if (json == null) continue;
                            anyOk = true;
                            // Judge expiry by trusted server
                            // time when the response carried
                            // it, so a clock set back cannot
                            // resurrect an expired grant.
                            long now = lastServerNowMs > 0
                                    ? lastServerNowMs
                                    : System.currentTimeMillis();
                            best = ProLogic.bestGrant(best,
                                    ProLogic.parseServerGrant(
                                            json, now));
                        }
                        done.run(anyOk ? best : -1);
                    }
                }).start();
            }
        });
    }

    private static String enc(String seg) {
        try {
            return URLEncoder.encode(seg, "UTF-8")
                    .replace("+", "%20");
        } catch (Exception e) {
            return seg;
        }
    }

    /** Firestore REST GET; "{}" on 404, null on failure. */
    private static String firestoreGet(String doc, String token) {
        HttpURLConnection c = null;
        try {
            URL url = new URL("https://firestore.googleapis.com"
                    + "/v1/projects/audio-editor-bdd88/databases"
                    + "/(default)/documents/" + doc);
            c = (HttpURLConnection) url.openConnection();
            c.setConnectTimeout(10000);
            c.setReadTimeout(10000);
            c.setRequestProperty("Authorization",
                    "Bearer " + token);
            int code = c.getResponseCode();
            long serverDate = c.getHeaderFieldDate("Date", 0L);
            if (serverDate > 0) {
                lastServerNowMs = Math.max(lastServerNowMs,
                        serverDate);
            }
            if (code == 404) return "{}";
            if (code != 200) return null;
            BufferedReader r = new BufferedReader(
                    new InputStreamReader(c.getInputStream(),
                            StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) sb.append(line);
            r.close();
            return sb.toString();
        } catch (Exception e) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /**
     * Delete the Firebase server account (Play requirement:
     * in-app delete must delete the server account too).
     * Re-authenticates with the password first because
     * Firebase requires a recent login for deletion.
     * No server user: succeeds (nothing to delete).
     */
    public static void deleteAccount(String password,
                                     final Done done) {
        FirebaseAuth a = auth();
        final FirebaseUser u = a == null ? null : a.getCurrentUser();
        if (u == null) { done.run(true, ""); return; }
        final Runnable del = new Runnable() {
            @Override public void run() {
                u.delete().addOnCompleteListener(
                        new OnCompleteListener<Void>() {
                    @Override public void onComplete(Task<Void> t) {
                        done.run(t.isSuccessful(), errorOf(t));
                    }
                });
            }
        };
        if (password == null || password.isEmpty()
                || u.getEmail() == null) {
            del.run();
            return;
        }
        u.reauthenticate(EmailAuthProvider.getCredential(
                u.getEmail(), password))
                .addOnCompleteListener(
                        new OnCompleteListener<Void>() {
            @Override public void onComplete(Task<Void> t) {
                if (t.isSuccessful()) del.run();
                else done.run(false, errorOf(t));
            }
        });
    }

    public static void signOut() {
        try {
            FirebaseAuth a = auth();
            if (a != null) a.signOut();
        } catch (Throwable ignored) { }
    }

    private static String errorOf(Task<?> t) {
        if (t.isSuccessful()) return "";
        Exception e = t.getException();
        return e == null ? "error" : String.valueOf(e.getMessage());
    }
}
