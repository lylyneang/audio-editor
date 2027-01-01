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

    // XOR-obfuscated (varying mask) HMAC key material, never stored as plain text.
    private static final int[] KEY_X = {
            22, 6, 200, 176, 175, 102, 92, 52, 237, 226, 168, 152, 98, 84, 18,
            164, 226, 130, 181, 90, 29, 81, 184, 159, 228, 211, 121, 34,
            20, 238, 196, 158, 159, 102};

    // XOR-obfuscated (varying mask) expected signing-cert SHA-256 (hex).
    // v1.12+ upload signing key (audioeditor.keystore). The
    // Play App Signing cert goes in PLAY_SIGNING_CERT_SHA256
    // below; unknown certs warn once, they do not brick.
    private static final int[] CERT_X = {
            111, 29, 147, 168, 139, 37, 1, 56, 230, 148, 248, 195, 32, 11,
            4, 224, 155, 171, 194, 123, 90, 1, 184, 200, 180, 199, 44,
            119, 2, 185, 129, 230, 152, 40, 38, 15, 237, 135, 189, 152,
            23, 112, 92, 240, 215, 239, 52, 16, 127, 93, 163, 219, 233,
            97, 75, 40, 70, 164, 132, 131, 101, 24, 98, 23};

    private static byte[] unxor(int[] a) {
        byte[] b = new byte[a.length];
        for (int i = 0; i < a.length; i++) {
            b[i] = (byte) (a[i] ^ ((0x5A + i * 37) & 0xFF));
        }
        return b;
    }

    private static byte[] derivedKeyCache;

    /**
     * HMAC key derived from the embedded material by iterated
     * SHA-256 (10,000 rounds, domain-separated), so the stored
     * tags are not keyed by the raw embedded bytes. Cached:
     * derivation runs once per process. Honest limit stays:
     * the material ships in the APK, so this raises the bar
     * for casual prefs editing; it is not server verification.
     */
    private static synchronized byte[] derivedKey() {
        if (derivedKeyCache != null) return derivedKeyCache;
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update("audioeditor-hmac-v2|".getBytes(StandardCharsets.UTF_8));
            byte[] k = md.digest(unxor(KEY_X));
            for (int i = 1; i < 10000; i++) k = md.digest(k);
            derivedKeyCache = k;
            return k;
        } catch (Exception e) {
            return unxor(KEY_X);
        }
    }

    /**
     * Play App Signing certificate SHA-256 hex (lowercase, no
     * colons). FILL THIS IN from Play Console > Release > Setup
     * > App integrity > App signing key certificate (SHA-256)
     * once the app is created there. Empty = not configured =
     * never accepted as a known cert (an empty actual hash can
     * never match it). Until it is filled, Play-signed builds
     * fall into CERT_UNKNOWN below: warn once, do not brick.
     */
    public static final String PLAY_SIGNING_CERT_SHA256 = "";

    /** Cert is the upload key or the configured Play key. */
    public static final int CERT_KNOWN = 0;
    /** Cert is neither known key (or unreadable). */
    public static final int CERT_UNKNOWN = 1;

    /** Expected upload signing certificate SHA-256 hex. */
    public static String expectedCertSha256() {
        return new String(unxor(CERT_X), StandardCharsets.UTF_8);
    }

    /**
     * Decide what a signing cert means. Known certs (upload
     * key, or the Play App Signing key once configured above)
     * pass silently. Anything else is CERT_UNKNOWN: the caller
     * warns the user ONCE and keeps the app usable instead of
     * locking everyone out.
     *
     * Trade-off (deliberate): the old behaviour bricked the
     * app on any mismatch, which would also brick every
     * legitimate Play Store install, because Play re-signs
     * with Google's app-signing key, not the upload key
     * (audit issue 10). Warn-once cannot stop a determined
     * repackager (client checks never could; see class doc),
     * but it still tells the user the copy is not recognised,
     * and filling in PLAY_SIGNING_CERT_SHA256 restores a
     * silent pass for genuine Play installs.
     */
    public static int certStatus(String actualSha256Hex,
                                 String playSigningCertSha256) {
        if (actualSha256Hex == null) return CERT_UNKNOWN;
        String actual = actualSha256Hex.trim()
                .toLowerCase(java.util.Locale.US).replace(":", "");
        if (actual.isEmpty()) return CERT_UNKNOWN;
        if (constantTimeEquals(expectedCertSha256(), actual)) {
            return CERT_KNOWN;
        }
        if (playSigningCertSha256 != null) {
            String play = playSigningCertSha256.trim()
                    .toLowerCase(java.util.Locale.US).replace(":", "");
            if (!play.isEmpty() && constantTimeEquals(play, actual)) {
                return CERT_KNOWN;
            }
        }
        return CERT_UNKNOWN;
    }

    /** certStatus against the configured Play signing cert. */
    public static int certStatus(String actualSha256Hex) {
        return certStatus(actualSha256Hex, PLAY_SIGNING_CERT_SHA256);
    }

    /** True only for a known cert (upload or configured Play). */
    public static boolean certMatches(String actualSha256Hex) {
        return certStatus(actualSha256Hex) == CERT_KNOWN;
    }

    private static String hmac(byte[] key, String domain, String value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            byte[] out = mac.doFinal((domain + "|" + (value == null ? "" : value))
                    .getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(out.length * 2);
            for (byte x : out) sb.append(String.format("%02x", x & 0xff));
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    /** HMAC-SHA256 hex tag for a value, domain-separated (v2 key). */
    public static String tag(String domain, String value) {
        return hmac(derivedKey(), domain, value);
    }

    /**
     * Verify an HMAC tag in constant time. Accepts the current
     * derived-key tag and the legacy raw-key tag, so PRO and
     * account records stored by older builds keep working;
     * anything re-stamped gets the v2 tag.
     */
    public static boolean verifyTag(String domain, String value, String tagHex) {
        if (tagHex == null || tagHex.isEmpty()) return false;
        return constantTimeEquals(tag(domain, value), tagHex)
                || constantTimeEquals(
                        hmac(unxor(KEY_X), domain, value), tagHex);
    }

    // ---- PRO storage integrity ----
    public static String proTag(long untilMs, String email) {
        return tag("pro_until", untilMs + "|" + norm(email));
    }

    public static boolean proValid(long untilMs, String email, String tagHex) {
        return untilMs > 0 && verifyTag("pro_until",
                untilMs + "|" + norm(email), tagHex);
    }

    /**
     * Server-grant PRO tag, domain-separated from the
     * Watch-Ads pro_until tag (v1.25 hardening): a tag
     * earned one way can never be transplanted into the
     * other cache slot. Email-bound + expiry-bound.
     * There is deliberately NO client PRO test toggle:
     * the old pro_test helpers were removed in v1.25.
     */
    public static String serverProTag(long untilMs, String email) {
        return tag("server_pro_until",
                untilMs + "|" + norm(email));
    }

    public static boolean serverProValid(long untilMs,
                                         String email,
                                         String tagHex) {
        return untilMs > 0 && verifyTag("server_pro_until",
                untilMs + "|" + norm(email), tagHex);
    }

    /**
     * Guard-required PRO tags (clock-tamper fix): grants
     * stamped with the v2 domains are only honoured while
     * the HMAC-protected clock high-water mark below is
     * present and valid, so deleting the guard record to
     * reset time fails closed. Legacy-domain tags are
     * accepted once for migration and re-stamped to v2.
     */
    public static String proTagV2(long untilMs, String email) {
        return tag("pro_until_v2", untilMs + "|" + norm(email));
    }

    public static boolean proValidV2(long untilMs, String email,
                                     String tagHex) {
        return untilMs > 0 && verifyTag("pro_until_v2",
                untilMs + "|" + norm(email), tagHex);
    }

    public static String serverProTagV2(long untilMs,
                                        String email) {
        return tag("server_pro_until_v2",
                untilMs + "|" + norm(email));
    }

    public static boolean serverProValidV2(long untilMs,
                                           String email,
                                           String tagHex) {
        return untilMs > 0 && verifyTag("server_pro_until_v2",
                untilMs + "|" + norm(email), tagHex);
    }

    // ---- Clock high-water mark integrity ----
    // Stored record: highest effective time ever observed
    // (epoch ms) + the monotonic elapsed-realtime and boot
    // count at that moment, HMAC-tagged as one record so
    // editing any field (e.g. lowering the mark after
    // setting the phone clock back) is detected.

    public static String clockTag(long highWaterMs,
                                  long elapsedAtMarkMs,
                                  long bootCount) {
        return tag("pro_clock_hwm_v1", highWaterMs + "|"
                + elapsedAtMarkMs + "|" + bootCount);
    }

    public static boolean clockValid(long highWaterMs,
                                     long elapsedAtMarkMs,
                                     long bootCount,
                                     String tagHex) {
        return highWaterMs > 0 && elapsedAtMarkMs >= 0
                && bootCount >= -1
                && verifyTag("pro_clock_hwm_v1", highWaterMs
                        + "|" + elapsedAtMarkMs + "|" + bootCount,
                        tagHex);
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

    /**
     * Account tag including the recovery-question record, so
     * the question/answer hash cannot be swapped by editing
     * prefs. Records without a recovery question (empty q)
     * also verify against the legacy 4-field tag.
     */
    public static String accountTag2(String name, String email,
                                     String salt, String hash,
                                     String question, String qSalt,
                                     String qHash) {
        return tag("account2", norm(name) + "|" + norm(email)
                + "|" + (salt == null ? "" : salt)
                + "|" + (hash == null ? "" : hash)
                + "|" + (question == null ? "" : question.trim())
                + "|" + (qSalt == null ? "" : qSalt)
                + "|" + (qHash == null ? "" : qHash));
    }

    public static boolean accountValid2(String name, String email,
                                        String salt, String hash,
                                        String question, String qSalt,
                                        String qHash, String tagHex) {
        if (verifyTag("account2", norm(name) + "|" + norm(email)
                + "|" + (salt == null ? "" : salt)
                + "|" + (hash == null ? "" : hash)
                + "|" + (question == null ? "" : question.trim())
                + "|" + (qSalt == null ? "" : qSalt)
                + "|" + (qHash == null ? "" : qHash), tagHex)) {
            return true;
        }
        boolean noRecovery = (question == null || question.trim().isEmpty())
                && (qHash == null || qHash.isEmpty());
        return noRecovery && accountValid(name, email, salt, hash, tagHex);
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
