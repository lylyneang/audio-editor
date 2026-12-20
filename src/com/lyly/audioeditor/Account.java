package com.lyly.audioeditor;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.regex.Pattern;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Local-only account helpers. No server: the email and a
 * PBKDF2-HMAC-SHA256 hash of the password are stored on the
 * phone only. The plaintext password is never stored or
 * logged. Pure JVM logic so it can be unit-tested.
 *
 * Migration: v1.16 and older stored a single-round salted
 * SHA-256 hex hash. verify() still accepts that legacy form;
 * needsUpgrade() tells the caller to re-hash with PBKDF2
 * after a successful login, so existing accounts keep
 * working and get stronger storage without a reset.
 */
public final class Account {

    private static final Pattern EMAIL = Pattern.compile(
            "^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$");
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final char[] HEX = "0123456789abcdef".toCharArray();

    /** Minimum length for NEW passwords (old shorter ones still log in). */
    public static final int MIN_PASSWORD = 8;
    /** PBKDF2 work factor for new hashes. */
    public static final int PBKDF2_ITERATIONS = 120000;
    private static final String PBKDF2_PREFIX = "pbkdf2$";

    private Account() { }

    /** Gate states before entering the app (v1.7). */
    public static final int GATE_CREATE = 0;
    public static final int GATE_LOGIN = 1;
    public static final int GATE_ENTER = 2;

    /**
     * Pure gate/migration decision (v1.25 offline rule):
     * a cached logged-in session (local or Firebase server)
     * always enters, even with no local password record and
     * no internet -- login once, then use the app offline.
     * Logged out with an account -> login; no account at
     * all -> create first.
     */
    public static int gateState(boolean hasAccount, boolean loggedIn) {
        if (loggedIn) return GATE_ENTER;
        return hasAccount ? GATE_LOGIN : GATE_CREATE;
    }

    /** True when the trimmed value looks like a valid email address. */
    public static boolean isValidEmail(String email) {
        if (email == null) return false;
        String e = email.trim();
        return e.length() >= 5 && e.length() <= 254 && EMAIL.matcher(e).matches();
    }

    /** New-password rule: at least MIN_PASSWORD characters. */
    public static boolean isValidPassword(String password) {
        return password != null && password.length() >= MIN_PASSWORD;
    }

    /** New random salt as 32 hex chars (16 bytes). */
    public static String newSalt() {
        byte[] b = new byte[16];
        RANDOM.nextBytes(b);
        return toHex(b);
    }

    /**
     * PBKDF2-HMAC-SHA256 of the password, stored as
     * "pbkdf2$<iterations>$<hex>". Never the plaintext.
     */
    public static String hashPassword(String password, String saltHex) {
        byte[] dk = pbkdf2(password == null ? "" : password,
                fromHex(saltHex), PBKDF2_ITERATIONS);
        return PBKDF2_PREFIX + PBKDF2_ITERATIONS + "$" + toHex(dk);
    }

    /** Legacy single-round salted SHA-256 (pre-Group-C storage). */
    static String legacyHash(String password, String saltHex) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update(fromHex(saltHex));
            md.update((password == null ? "" : password)
                    .getBytes(StandardCharsets.UTF_8));
            return toHex(md.digest());
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /** True when a stored hash is legacy and should be re-hashed. */
    public static boolean needsUpgrade(String storedHash) {
        return storedHash == null || !storedHash.startsWith(PBKDF2_PREFIX);
    }

    /**
     * Constant-time check of a password against a stored salt +
     * hash. Accepts both the PBKDF2 form and the legacy hex form.
     */
    public static boolean verify(String password, String saltHex,
                                 String expectedHash) {
        if (password == null || saltHex == null || expectedHash == null) {
            return false;
        }
        String actual;
        if (expectedHash.startsWith(PBKDF2_PREFIX)) {
            int iter = parseIterations(expectedHash);
            if (iter <= 0) return false;
            actual = PBKDF2_PREFIX + iter + "$"
                    + toHex(pbkdf2(password, fromHex(saltHex), iter));
        } else {
            actual = legacyHash(password, saltHex);
        }
        return MessageDigest.isEqual(
                actual.getBytes(StandardCharsets.UTF_8),
                expectedHash.getBytes(StandardCharsets.UTF_8));
    }

    private static int parseIterations(String stored) {
        try {
            String[] parts = stored.split("\\$");
            if (parts.length != 3) return -1;
            int iter = Integer.parseInt(parts[1]);
            // Bound the work a tampered record can demand.
            return iter >= 1000 && iter <= 1000000 ? iter : -1;
        } catch (Exception e) {
            return -1;
        }
    }

    /**
     * PBKDF2-HMAC-SHA256, 32-byte output, implemented with Mac
     * directly: SecretKeyFactory "PBKDF2WithHmacSHA256" only
     * exists on Android API 26+, and minSdk is 24.
     */
    private static byte[] pbkdf2(String password, byte[] salt, int iter) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            byte[] pw = password.getBytes(StandardCharsets.UTF_8);
            if (pw.length == 0) pw = new byte[]{0};
            mac.init(new SecretKeySpec(pw, "HmacSHA256"));
            mac.update(salt);
            mac.update(new byte[]{0, 0, 0, 1}); // block index 1
            byte[] u = mac.doFinal();
            byte[] out = u.clone();
            for (int i = 1; i < iter; i++) {
                u = mac.doFinal(u);
                for (int j = 0; j < out.length; j++) out[j] ^= u[j];
            }
            return out;
        } catch (Exception e) {
            throw new IllegalStateException("PBKDF2 unavailable", e);
        }
    }

    public static String toHex(byte[] bytes) {
        char[] out = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            out[i * 2] = HEX[(bytes[i] >> 4) & 0xF];
            out[i * 2 + 1] = HEX[bytes[i] & 0xF];
        }
        return new String(out);
    }

    public static byte[] fromHex(String hex) {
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
