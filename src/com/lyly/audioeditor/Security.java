package com.lyly.audioeditor;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Hacker protection helpers (Lyly v1.11: "Protect from hacker").
 * Pure logic, JVM-testable.
 *
 * PRO expiry and the local account record are stored with an
 * HMAC-SHA256 tag, so editing SharedPreferences by hand (for
 * example setting a far-future PRO expiry) does not grant PRO:
 * the tag will not match. The HMAC key and the expected signing
 * certificate hash are XOR-obfuscated byte arrays, not plain
 * strings, so they are not visible in a strings dump.
 *
 * Honest limit: client-side protection raises the bar; it is
 * not 100%. A determined attacker with the APK can extract the
 * key. Real PRO verification needs Play Billing with
 * server-side purchase verification later.
 */
public final class Security {
    private Security() { }

    // XOR-obfuscated (0x5A) HMAC key, never stored as plain text.
    private static final int[] KEY_X = {
            22, 35, 54, 35, 27, 47, 62, 51, 53, 31, 62, 51, 46, 53, 40,
            123, 18, 23, 27, 25, 121, 104, 106, 104, 108, 126, 63, 57,
            40, 63, 46, 17, 63, 35};

    // XOR-obfuscated (0x5A) expected signing-cert SHA-256 (hex).
    // v1.12 signing key (audioeditor.keystore). If Play App
    // Signing is used, update to Google app-signing cert hash.
    private static final int[] CERT_X = {
            111, 56, 109, 59, 63, 108, 99, 63, 62, 105, 110, 104, 108, 106,
            62, 63, 107, 62, 108, 56, 62, 56, 106, 63, 60, 106, 106, 108,
            62, 104, 107, 105, 56, 109, 56, 60, 57, 110, 63, 63, 111, 109,
            106, 59, 59, 110, 110, 111, 111, 104, 109, 56, 109, 56, 57, 63,
            110, 105, 98, 56, 57, 105, 104, 56};

    private static byte[] unxor(int[] a) {
        byte[] b = new byte[a.length];
        for (int i = 0; i < a.length; i++) b[i] = (byte) (a[i] ^ 0x5A);
        return b;
    }

    /** Expected signing certificate SHA-256 hex (lowercase). */
    public static String expectedCertSha256() {
        return new String(unxor(CERT_X), StandardCharsets.UTF_8);
    }

    /** True when the running APK cert matches the expected one. */
    public static boolean certMatches(String actualSha256Hex) {
        if (actualSha256Hex == null) return false;
        return constantTimeEquals(expectedCertSha256(),
                actualSha256Hex.trim().toLowerCase(java.util.Locale.US));
    }

    /** HMAC-SHA256 hex tag for a value, domain-separated. */
    public static String tag(String domain, String value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(unxor(KEY_X), "HmacSHA256"));
            byte[] out = mac.doFinal((domain + "|" + (value == null ? "" : value))
                    .getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(out.length * 2);
            for (byte x : out) sb.append(String.format("%02x", x & 0xff));
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    /** Verify an HMAC tag in constant time. */
    public static boolean verifyTag(String domain, String value, String tagHex) {
        if (tagHex == null || tagHex.isEmpty()) return false;
        return constantTimeEquals(tag(domain, value), tagHex);
    }

    // ---- PRO storage integrity ----
    public static String proTag(long untilMs, String email) {
        return tag("pro_until", untilMs + "|" + norm(email));
    }

    public static boolean proValid(long untilMs, String email, String tagHex) {
        return untilMs > 0 && verifyTag("pro_until",
                untilMs + "|" + norm(email), tagHex);
    }

    public static String proTestTag(String email) {
        return tag("pro_test", "on|" + norm(email));
    }

    public static boolean proTestValid(String email, String tagHex) {
        return verifyTag("pro_test", "on|" + norm(email), tagHex);
    }

    // ---- PRO subscription (Play Billing pro_monthly) ----
    public static String proSubTag(String email) {
        return tag("pro_sub", "pro_monthly|" + norm(email));
    }

    public static boolean proSubValid(String email, String tagHex) {
        return verifyTag("pro_sub", "pro_monthly|" + norm(email), tagHex);
    }

    // ---- Account record integrity ----
    public static String accountTag(String name, String email,
                                    String salt, String hash) {
        return tag("account", norm(name) + "|" + norm(email)
                + "|" + (salt == null ? "" : salt)
                + "|" + (hash == null ? "" : hash));
    }

    public static boolean accountValid(String name, String email,
                                       String salt, String hash, String tagHex) {
        return verifyTag("account", norm(name) + "|" + norm(email)
                + "|" + (salt == null ? "" : salt)
                + "|" + (hash == null ? "" : hash), tagHex);
    }

    private static String norm(String s) {
        return s == null ? "" : s.trim().toLowerCase(java.util.Locale.US);
    }

    static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) return false;
        return MessageDigest.isEqual(
                a.getBytes(StandardCharsets.UTF_8),
                b.getBytes(StandardCharsets.UTF_8));
    }
}
