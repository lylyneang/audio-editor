package com.lyly.audioeditor;

import android.content.Context;

import com.google.android.gms.tasks.OnCompleteListener;
import com.google.android.gms.tasks.Task;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.auth.AuthResult;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;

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

    public static void register(String email, String password,
                                final Done done) {
        FirebaseAuth a = auth();
        if (a == null) { done.run(false, "no-server"); return; }
        a.createUserWithEmailAndPassword(email, password)
                .addOnCompleteListener(
                        new OnCompleteListener<AuthResult>() {
            @Override public void onComplete(Task<AuthResult> t) {
                done.run(t.isSuccessful(), errorOf(t));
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
