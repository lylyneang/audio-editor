# Audio Editor (Lyly)

Android app built for Lyly, based on Lyly's screenshot layout (dark navy,
colorful rounded tiles, Create / Outputs). Original UI; no copied ads or
branding.

- Package: `com.lyly.audioeditor`, versionName 1.11, versionCode 12
- minSdk 24, targetSdk 34. Built with manual toolchain (aapt2/d8/apksigner),
  no Gradle. Rebuild: `./build.sh`
- Signing: generated debug keystore (`debug.keystore`, alias
  `audioeditor-debug`). Sideload test build — a Play Store release needs
  Lyly's own release keystore. Keep this keystore for updates, or uninstall
  the old app before installing a differently-signed build.

## Features
Free: Trim, Merge, Volume Booster, Video to MP3 (outputs .m4a/AAC — phones
have no built-in MP3 encoder), MP3 to Video (audio + still image → MP4).
PRO (crown): Multi-track Edit, Mix, Split, Insert, Noise Remover (basic
noise gate). Outputs are saved in the app outputs folder, listed under
Outputs with play/share, and copied to Music/AudioEditor or
Movies/AudioEditor when possible.

## PRO and Ads (placeholders, honest state)
- PRO screen shows benefits and a price placeholder. Real payment needs
  Google Play Billing + a product in Play Console, which do not exist yet;
  the buy button explains this in Khmer. A local "unlock for testing"
  toggle in the PRO screen lets Lyly test all PRO features now.
- Ad banner area under the title currently shows a house ad for N Zone /
  Pou. Real ads need Lyly's AdMob ad unit ID (settings field in the PRO
  screen stores it) plus the AdMob SDK integrated at Play Store release.

## v1.1 self-test (2026-12-17)
Every button/tile shows immediate progress feedback (pressed state +
Khmer "កំពុងធ្វើ…" message; long operations keep a named progress dialog
until the success/error message). JVM PCM tests: `tests/TestMain.java`
(42 checks). See BUILD_LEDGER.md for the full audit/fix list. Not yet run
on Lyly's Vivo Y21.

## v1.2 dedicated screens (2026-12-17)
Every home button opens its own full screen with additional sub-functions:
Trim (waveform, start/end sliders + numeric, fade in/out, normalize),
Split (split point or equal 2/3/4 parts), Merge (file list add/remove/
reorder, crossfade, total duration), Mix (per-track volume, track-2 delay),
Insert (position + volume + fade), Multi-track (4 tracks, volume + mute),
Volume Booster (100-300% gain, normalize, peak analysis), Video to MP3
(video info, trim range), MP3 to Video (image preview, resolution choice
720x1280/1080x1920/1280x720/1920x1080/auto), Noise Remover (strength
light/medium/strong). Back returns home; every button shows progress
feedback. Preview images: previews-v1.2/ (design previews, PIL-drawn).
JVM PCM tests: 97 checks, all pass. Not yet run on Lyly's Vivo Y21.

## v1.3 Creative + Convert to WAV (2026-12-17)
New "Creative" section: Equalizer (5-band EQ + presets), Text to Audio
(Android TTS, Khmer/English, pitch/speed, save .wav), Speech to Text
(mic recognition, copy/share/save .txt), Voice Changer
(Deep/Chipmunk/Robot/Echo/Reverb), Recorder (pause/resume, timer, level
meter, send to Trim). Plus Convert to WAV (sample rate/channels choice,
16-bit PCM RIFF). RECORD_AUDIO permission requested with Khmer
explanation. TTS/STT depend on device services. Previews:
previews-v1.3/. JVM tests: 132 checks, all pass. Not yet run on Vivo Y21.

## v1.4 Ten languages (2026-12-17)
10 languages: Khmer (default), English, Indonesian, Chinese (Simplified),
Vietnamese, Thai, Singapore (English (Singapore), locale en-SG; shares
English wording — Malay is a separate language, not used for Singapore
here), Korean, Japanese, French. Globe button in header opens Language
screen (native names), choice persists and applies immediately (recreate).
All user-facing strings translated via Strings.java table: 423 keys x 10
languages = 4230 strings; full table in translations.md. TTS/STT language
pickers offer all 10 locales with honest missing-voice errors.
Self-test: JVM tests 132/132 pass, apksigner v2+v3 verify, aapt2 badging,
audit: 0 unwrapped Khmer literals, 0 missing keys, 0 placeholder
mismatches. Previews in previews-v1.4/. Not yet run on Vivo Y21.

## v1.5 Settings + Watch Ads (2026-12-17)
Top-left hamburger opens a dedicated Settings screen: profile (avatar
initial, editable name, account status), local-only account with email +
password (confirm, show/hide; salted SHA-256 hash in SharedPreferences,
never plaintext, no server yet — stated in-app), log in/log out, change
password, and Watch Ads (simulated N Zone/Pou house ad, 5s countdown,
grants PRO unlock for 24h; real ads still need AdMob ID/SDK). Language
shortcut, PRO status, About rows included. 473 keys x 10 languages =
4730 strings. Previews: previews-v1.5/. JVM tests: 155 checks, all pass.
Not yet run on Vivo Y21.

## v1.6 Free plan + Upgrade in Settings (2026-12-17)
Settings gains a Plan section below Watch Ads: current-plan card (Free
plan — all features usable, ads shown, watch ads unlock PRO 24h; or PRO
plan with expiry when active) and below it a gold Upgrade card/button
(benefits + price placeholder) opening the PRO screen. Watch Ads / Free
Plan / Upgrade cards polished: gradient rounded cards, icon bubbles,
pill badges (Reward: PRO 24 hours, FREE/current-plan, expiry), divider,
gold PRO accent on dark navy. 489 keys x 10 languages = 4890 strings.
Previews: previews-v1.6/. JVM tests: 155 checks, all pass. Not yet run
on Vivo Y21.

## v1.7 Create account before entering (2026-12-17)
First launch (no account) shows Create Account first (logo, name, email,
password + confirm, language shortcut, "already have account" login
toggle); app cannot be entered until account is created/logged in.
Account persisted locally (name, email, salted SHA-256 hash only, member-
since date) and clearly visible at top of Settings (avatar, name, email,
status, member since, edit name, change password, log out -> login gate,
delete account with confirm -> create gate). Existing v1.5/v1.6 accounts
migrate: logged in skips gate, logged out shows login. 506 keys x 10
languages = 5060 strings. Previews: previews-v1.7/. JVM tests: 159
checks, all pass. Local account only — no server/recovery. Not yet run
on Vivo Y21.

## v1.8 Mastering + Save as MP3/WAV (2026-12-17)
Mastering screen (presets Loud/Clear/Warm/Punchy, loudness target,
limiter ceiling, stereo width, bass/treble, normalize, Peak/Loudness
analysis). Audio-output screens have Save-as MP3 / Save-as WAV
buttons below (14 screens; not Recorder/Speech-to-Text/MP3-to-Video/
Settings). Real MP3 via bundled LAME 3.100 (LGPL, native/) arm64,
192 kbps. 540 keys x 10 languages = 5400 strings. JVM tests 169/169.
Previews: previews-v1.8/. APK AudioEditor-v1.8-code9-20261217.apk.

## v1.9 Free-plan ad first + crowns + AI Mastering (2026-12-17)
Free plan: tapping any feature tile pops a full-screen simulated house
ad first (5s countdown, close after, Watch Ads / Upgrade buttons), then
enters the work screen; PRO enters directly. Crown on Mastering,
Convert to WAV, Equalizer, Voice Changer. AI Mastering button analyzes
audio on-device (loudness/peak/dynamic range/bass-mid-treble/stereo
width), auto-chooses preset/settings, applies to sliders, shows results;
manual controls below. 564 keys x 10 = 5640 strings. JVM tests 178/178.
Previews: previews-v1.9/. APK AudioEditor-v1.9-code10-20261217.apk.

## v1.10 tofu-box fix (2026-12-17)
Lyly saw only boxes: preview pictures used a Khmer-only font (Latin
text became tofu) and crown/robot/emoji symbol glyphs can be tofu
on the Vivo Y21. All risky symbols removed from UI + all 10
languages: gold "PRO" pill badges instead of crown, ASCII letter
badges on tiles (AI/EQ/VC/WAV/...), drawn 3-bar hamburger,
Show/Hide password button, AD/PRO/FREE/UP settings bubbles.
560 keys x 10 = 5600 strings. JVM tests 178/178.
Previews: previews-v1.10/ (mixed Khmer+Latin fonts, no boxes).
APK AudioEditor-v1.10-code11-20261217.apk.

## v1.11 Watch Ads x3 + hacker protection (2026-12-17)
Watch Ads for PRO requires watching 3 ads in a row (5s each,
progress 1/3-3/3); PRO 24h only after the 3rd; quitting mid-way
gives no reward. Free interstitial before a work screen is still
1 ad. Hacker protection: signing-cert check (repackaged APK
blocked), debugger/root warnings, PRO + account data stored with
HMAC tags so editing prefs cannot grant PRO, allowBackup=false,
cleartext traffic off. Client protection raises the bar, not 100%;
real PRO verification needs Play Billing server-side later.
573 keys x 10 = 5730 strings. JVM tests 194/194.
Previews: previews-v1.11/. APK AudioEditor-v1.11-code12-20261217.apk.


## v1.12 build (Gradle)
`./gradlew assembleRelease` (JDK 17). Signing via env
KEYSTORE_PATH/KEYSTORE_PASS/KEY_PASS/KEY_ALIAS, else unsigned.
CI: private GitHub repo lylyneang/audio-editor, workflow
build.yml, secrets KEYSTORE_B64/KEYSTORE_PASS/KEY_PASS.
AdMob TEST IDs in AdsConfig.java + AndroidManifest.xml;
replace all with Lyly's real IDs before release. PRO
subscription product id: pro_monthly ($2/month).
