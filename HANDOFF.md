# Audio Editor — Handoff to connect real Ads / ប្រគល់ជូនដើម្បីភ្ជាប់ Ads ពិត

Owner / ម្ចាស់៖ **Lyly**. App version in this package / ជំនាន់ក្នុងកញ្ចប់នេះ៖
**v1.11, versionCode 12** (`AudioEditor-v1.11-code12-20261217.apk` included /
មាន APK រួមមកជាមួយ).

**Task / ការងារ៖** replace the simulated (house) ads with real Google AdMob
ads, and connect PRO payment with Google Play Billing, without breaking
anything else. / ជំនួស Ads សាកល្បងដោយ Ads ពិតពី Google AdMob ហើយភ្ជាប់
ការបង់លុយ PRO តាម Google Play Billing ដោយមិនធ្វើឱ្យមុខងារផ្សេងខូច។

---

## 1. App facts / ព័ត៌មានកម្មវិធី

- Package name: **`com.lyly.audioeditor`** — NEVER change it. Changing it
  makes a different app; existing users cannot update. /
  **កុំប្តូរ package name ដាច់ខាត** បើប្តូរ អ្នកប្រើចាស់ update មិនបានទេ។
- minSdk 24, targetSdk 34, portrait, single Activity, plain Java (no
  Kotlin, no Gradle project — see build below). UI is built in code
  (no layout XML). Dark navy theme, gold "PRO" text badges.
- 10 languages, default Khmer: ខ្មែរ, English, Bahasa Indonesia,
  中文（简体）, Tiếng Việt, ไทย, English (Singapore), 한국어, 日本語,
  Français. All strings live in `src/com/lyly/audioeditor/Strings.java`
  (Khmer text is the key; 573 keys × 10 = 5,730 strings) and the full
  table is in `translations.md`. Any new user-facing string MUST be
  added in all 10 languages.
- **No emoji / symbol glyphs** (♛ 🤖 etc.) in UI text: they render as
  empty boxes (tofu) on the owner's Vivo Y21. Use text badges
  (PRO / AI / EQ / VC / WAV / AD / FREE / UP) instead. /
  **កុំប្រើ emoji/និមិត្តសញ្ញា** ក្នុងកម្មវិធី វាលោតជាប្រអប់ទទេលើទូរស័ព្ទ
  Vivo Y21 របស់ម្ចាស់។ ប្រើស្លាកអក្សរ PRO/AI ជំនួស។
- Every button must show working feedback ("កំពុងធ្វើ…") and every
  feature tile has its own screen. Keep this behaviour. /
  គ្រប់ប៊ូតុងត្រូវបង្ហាញថាកំពុងធ្វើ ហើយគ្រប់មុខងារមានផ្ទាំងរបស់ខ្លួន។
- Account gate: first launch requires creating a local account
  (name/email/password; salted SHA-256 hash only, stored on-device,
  no server). Account stays visible in Settings (top-left ☰ drawn as
  3 lines). Do not remove the gate.
- Features: Trim, Multi-track, Merge, Mix, Insert, Split,
  Volume Booster, Video to MP3, MP3 to Video, Noise Remover,
  Equalizer, Text to Audio, Speech to Text, Voice Changer, Recorder,
  Convert to WAV, AI Mastering (on-device analysis). Audio-output
  screens have working **Save as MP3 / Save as WAV** buttons at the
  bottom (14 screens; not on Recorder/Speech-to-Text/MP3-to-Video).
  MP3 encoding uses bundled LAME 3.100 (`native/`, LGPL — keep
  `native/LICENSE-LAME.txt` and the in-app credit).
- Hacker protection (`Security.java`): signing-cert check at startup
  (repackaged app closes itself), debugger/root warnings, PRO and
  account data HMAC-locked in SharedPreferences (`isPro()` in
  `MainActivity.java` requires a valid HMAC tag), `allowBackup=false`,
  cleartext off. Client protection is not 100%; real PRO must also be
  verified via Play Billing (server-side if possible).

## 2. Source layout / រចនាសម្ព័ន្ធកូដ

```
AndroidManifest.xml
build.sh                      manual build (see §3)
src/com/lyly/audioeditor/
  MainActivity.java           all screens + simulated ads (see §4)
  Strings.java                10-language string table
  AudioEngine.java            PCM audio processing
  VideoMaker.java             MP3-to-Video / video helpers
  Account.java                local account hashing/validation
  WatchAds.java               3-ads reward logic (REQUIRED = 3)
  Security.java               cert check, HMAC tags, root/debug checks
  Mp3Encoder.java             JNI wrapper for LAME
  SimpleFileProvider.java     file sharing provider
res/                          launcher icons + network_security_config.xml
native/                       LAME: jni/mp3enc.c, build-native.sh,
                              lib/arm64-v8a/libmp3enc.so (prebuilt),
                              lame-src/lame-3.100.tar.gz, LICENSE-LAME.txt
tests/TestMain.java           JVM tests (194/194 passing at v1.11)
README.md, BUILD_LEDGER.md, translations.md
AudioEditor-v1.11-code12-20261217.apk   latest test APK
```

## 3. Build / របៀប Build

Manual toolchain, no Gradle: `aapt2 compile/link` → `javac` (Java 8,
bootclasspath android-34 `android.jar`) → `d8` → zip `classes.dex` +
`lib/arm64-v8a/libmp3enc.so` into APK → `zipalign` → `apksigner`.
See `build.sh`. Paths in it assume `~/Android/Sdk` (build-tools 34.0.0,
platform android-34) and `~/Android/jdk-11`; adjust to your machine.

**Signing / ការចុះហត្ថលេខា៖** the owner's debug keystore is **not** in
this package (never share keystores/passwords). `build.sh` in this
package reads the keystore path/passwords from environment variables
`KEYSTORE`, `KEYSTORE_PASS`, `KEY_PASS`. Consequences you must handle:

- A build signed with a different key will NOT install over the owner's
  current v1.11 — the owner must uninstall first (account/PRO data on
  the phone is lost). Say so clearly when delivering a test APK. /
  បើចុះហត្ថលេខាដោយកូនសោផ្សេង ដំឡើងពីលើ v1.11 មិនបាន ត្រូវលុបចាស់សិន
  ហើយទិន្នន័យគណនី/PRO ក្នុងទូរស័ព្ទនឹងបាត់។ ប្រាប់ម្ចាស់ឱ្យច្បាស់។
- For Play Store, Lyly needs their own release keystore (keep it safe
  forever) + an AAB. The $25 Play Developer fee is per account, not
  per app; one account can publish many apps.
- **`Security.java` contains the expected signing-cert SHA-256
  (XOR-obfuscated, near the top of the file). You MUST update it to the
  new signing certificate's hash**, otherwise the app will think it was
  repackaged and close itself. Get the hash with
  `apksigner verify --print-certs` (SHA-256 digest) or `keytool -list -v`.
  If Play App Signing is used, the hash must be Google's app-signing
  cert, not the upload key. / **ត្រូវ update cert hash ក្នុង Security.java**
  ឱ្យត្រូវនឹងកូនសោថ្មី បើមិនដូច្នោះកម្មវិធីនឹងបិទខ្លួនឯង។

Version rules / ច្បាប់ជំនាន់៖ every delivered build gets a unique
filename `AudioEditor-vX.Y-codeN-YYYYMMDD.apk`, `versionCode` +1 each
time (next is code 13), versionName bumped, and a new entry in
`BUILD_LEDGER.md` (size, SHA-256, package, version, signing cert).
Never deliver different bytes under a filename the owner already has.

## 4. Where the simulated ads are / Ads សាកល្បងនៅកន្លែងណា

All in `MainActivity.java`. There is no AdMob SDK yet; an AdMob unit-ID
text field exists in PRO > Ads Settings (pref `admob_unit_id`) as a
placeholder only.

1. **Banner (top)** — `makeAdBanner()` (~line 683), a static house-ad
   strip under the title, shown/hidden via `bannerView`. Owner's
   decision: banner runs always at the **top** for Free plan, to be
   done properly when real Ads connect. Replace with a real AdMob
   banner (adaptive size) in the same top position; hide it for PRO.
2. **Interstitial before work screens** — `showInterstitialAd(op)`
   (~line 2140). Free plan: tapping any feature tile pops a full-screen
   simulated ad (5 s countdown) first, then opens the work screen;
   Back cancels entry. PRO enters directly. Replace with a real AdMob
   interstitial: preload it, show on tile tap, open the work screen on
   ad close/dismiss; if the ad fails to load, open the work screen
   anyway (never block the user). Keep exactly 1 interstitial per
   feature entry, no extra ad placements.
3. **Watch Ads → PRO 24h** — `showWatchAdsScreen()` (~line 2232) +
   `WatchAds.java` (`REQUIRED = 3`). User watches **3 ads in a row**
   (progress Ad 1/3, 2/3, 3/3); only after the 3rd completes is
   PRO granted for **24 hours** (stored as `pro_until_ms` + HMAC tag
   `pro_hmac`). Quitting mid-way = no reward, message shows how many
   were watched. Replace each simulated ad with a real AdMob
   **rewarded** ad; count an ad only on the earned-reward callback;
   keep 3 rewarded = PRO 24h exactly. / មើល **៣ Ads** ទើបបាន
   **PRO 24h** រាប់តែពេលទទួលរង្វាន់ពិត បោះបង់កណ្តាលផ្លូវមិនបាន PRO។

PRO rules / ច្បាប់ PRO៖ PRO users see **no ads at all** (no banner, no
interstitial). `isPro()` is the single check — route all ad decisions
through it. Settings shows Free plan card with an Upgrade card below
it, plus the Watch Ads card; keep that layout.

## 5. What you must do / ការងារដែលត្រូវធ្វើ

1. Get Lyly's AdMob account IDs from Lyly (app ID + banner /
   interstitial / rewarded unit IDs). Never hardcode someone else's
   IDs; use Google test IDs during development, real IDs only in the
   release build Lyly approves. Add `INTERNET` permission and the
   AdMob app ID meta-data to the manifest (currently no INTERNET
   permission — the app is offline except ads/TTS/STT).
2. Integrate the Google Mobile Ads SDK. Note: this project has no
   Gradle; either add the SDK AARs manually to the manual build or
   migrate to a Gradle project — if you migrate, keep package name,
   versionCode continuity, resources, native lib, and all behaviour,
   and document the new build in README.
3. Replace the three simulated placements as described in §4. Remove
   or repurpose the placeholder AdMob-ID settings field. Update all
   "simulated ad" wording in all 10 languages.
4. Play Billing for PRO: create the PRO product in Play Console with
   Lyly (price is Lyly's decision), wire the Upgrade button to a real
   purchase, restore purchases, and grant PRO through the same
   HMAC-locked storage. Remove/disable the local PRO test toggle in
   release builds.
5. Privacy policy (required by Play + AdMob): host a page, link it in
   Play Console and in-app; complete Play Data Safety form (ads IDs,
   account data stays on-device). Add consent (UMP) if serving EEA/UK.
6. Update `Security.java` cert hash for the signing key actually used
   (§3), bump version (next code 13), unique APK/AAB filename, ledger
   entry.
7. Keep: 10 languages complete for every new string (verify key count
   × 10, zero missing), no emoji/tofu, every button shows feedback,
   account gate, MP3/WAV save buttons, AI Mastering, hacker
   protection. Run `tests/TestMain.java` (194 tests) and add tests for
   new pure logic (e.g. rewarded counting).
8. Test on a real low-end phone equivalent to the owner's **Vivo Y21**
   (Helio P35, 4 GB RAM, Android 11, arm64): install-over or clean
   install as applicable, account creation, banner always on top
   (Free), interstitial before a work screen, 3 rewarded ads → PRO
   24h, PRO = no ads, save MP3 and WAV, switch all 10 languages.
   Codec/native paths were only host-verified before; the on-phone
   test is the real test. Report honestly what was and was not tested.
9. Deliver to Lyly: pictures of changed screens first (label previews
   as previews, not phone screenshots), then the APK/AAB with download
   link + expiry, filename to ignore (previous build), and whether
   uninstall-first is needed. Explain in Khmer, short and clear;
   Lyly communicates in short Khmer messages and judges by visible
   proof. / ផ្ញើរូបភាពមុន រួច APK ពន្យល់ជាភាសាខ្មែរខ្លីៗច្បាស់ៗ។

## 6. Money notes for Lyly / រឿងលុយ (already explained to owner)

PRO money and AdMob money are paid by Google to Lyly's bank account
(Play: after Google's cut, monthly; AdMob: at $100 threshold), after
bank + tax setup in Play Console/AdMob. Ad rates are not guaranteed:
2026 benchmarks per 1,000 views in Cambodia/Asia are roughly rewarded
$1.10–$2.50, interstitial $0.80–$1.10, banner $0.08–$0.12; US viewers
pay much more. Do not promise fixed income.

## v1.24 code25 (2026-12-20) — Firebase email verification
Register sends a Firebase verification email; Settings account card shows
verified/unverified with RESEND (60s gap) + CHECK AGAIN (reload, no
re-login). Existing users are prompted at next login (dismissible, app
never locked; cached starts at most once/day). Server PRO (Firestore
proGrants/{email} / users/{uid}) applies ONLY when the email is verified:
client gate in ProLogic.serverGrantApplies + ServerAuth reload/forced
token refresh, and firestore.rules now require email_verified=true
(publish the updated rules in Firebase Console). Paid subscription and
Watch-Ads PRO are unaffected. TEST AdMob IDs.
