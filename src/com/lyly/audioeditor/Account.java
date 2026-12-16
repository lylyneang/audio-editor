package com.lyly.audioeditor;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.regex.Pattern;

/**
 * Local-only account helpers (v1.5 Settings). No server: the email and a
 * salted SHA-256 hash of the password are stored on the phone only.
 * The plaintext password is never stored or logged. Pure JVM logic so it
 * can be unit-tested in tests/TestMain.java.
 */
public final class Account {

    private static final Pattern EMAIL = Pattern.compile(
            "^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$");
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private Account() { }

    /** Gate states before entering the app (v1.7). */
    public static final int GATE_CREATE = 0;
    public static final int GATE_LOGIN = 1;
    public static final int GATE_ENTER = 2;

    /**
     * Pure gate/migration decision: no account -> create first;
     * account exists but logged out -> login; logged in -> enter.
     * Existing v1.5/v1.6 accounts migrate through the same rule.
     */
    public static int gateState(boolean hasAccount, boolean loggedIn) {
        if (!hasAccount) return GATE_CREATE;
        return loggedIn ? GATE_ENTER : GATE_LOGIN;
    }

    /** True when the trimmed value looks like a valid email address. */
    public static boolean isValidEmail(String email) {
        if (email == null) return false;
        String e = email.trim();
        return e.length() >= 5 && e.length() <= 254 && EMAIL.matcher(e).matches();
    }

    /** Password rule: at least 6 characters. */
    public static boolean isValidPassword(String password) {
        return password != null && password.length() >= 6;
    }

    /** New random salt as 32 hex chars (16 bytes). */
    public static String newSalt() {
        byte[] b = new byte[16];
        RANDOM.nextBytes(b);
        return toHex(b);
    }

    /** Salted SHA-256 of the password, as lowercase hex. Never the plaintext. */
    public static String hashPassword(String password, String saltHex) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update(fromHex(saltHex));
            md.update((password == null ? "" : password).getBytes(StandardCharsets.UTF_8));
            return toHex(md.digest());
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /** Constant-time check of a password against a stored salt + hash. */
    public static boolean verify(String password, String saltHex, String expectedHashHex) {
        if (password == null || saltHex == null || expectedHashHex == null) return false;
        String actual = hashPassword(password, saltHex);
        return MessageDigest.isEqual(
                actual.getBytes(StandardCharsets.UTF_8),
                expectedHashHex.getBytes(StandardCharsets.UTF_8));
    }

    static String toHex(byte[] bytes) {
        char[] out = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            out[i * 2] = HEX[(bytes[i] >> 4) & 0xF];
            out[i * 2 + 1] = HEX[bytes[i] & 0xF];
        }
        return new String(out);
    }

    static byte[] fromHex(String hex) {
        if (hex == null || (hex.length() % 2) != 0) return new byte[0];
        byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++) {
            int hi = Character.digit(hex.charAt(i * 2), 16);
            int lo = Character.digit(hex.charAt(i * 2 + 1), 16);
            if (hi < 0 || lo < 0) return new byte[0];
            out[i] = (byte) ((hi << 4) | lo);
        }
        return out;
    }
}
