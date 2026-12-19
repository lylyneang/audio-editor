# Audio Editor — Build Ledger

| Date | File | Size (bytes) | SHA256 | Package | Version | Signing cert |
|---|---|---|---|---|---|---|
| 2026-12-16 | AudioEditor-v1.0-code1-20261216.apk | 45889 | f8bc9ddb3fdcffa3e1e6384bd0c23f144dacd13b127b3c817951600e72881a61 | com.lyly.audioeditor | 1.0 (code 1) | Debug keystore `debug.keystore`, alias `audioeditor-debug`, cert SHA-256 b3abe521cbcc3a09f177723f12de79da7f12042b9dd1c1bd209ac363f32f813b (CN=Audio Editor Debug, O=Lyly, C=KH) |

Notes: sideload test build, not a Play Store release key. Verified with
apksigner (v2+v3) and aapt2 dump badging. Not yet run on Lyly's Vivo Y21.
| 2026-12-17 | AudioEditor-v1.1-code2-20261217.apk | 45889 | ca52c39a9ff953dd026daabb6883f49c350a06caa275e100d7d7755e52c265ea | com.lyly.audioeditor | 1.1 (code 2) | Same debug keystore/cert as v1.0 (b3abe521…f813b) — installs over v1.0, no uninstall needed |

v1.1 self-test round (Lyly: "សាកប្រើខ្លួនឯង មុនផ្ញើមក" + every button must
show work in progress): APK re-verified (apksigner v2+v3, aapt2 badging/
xmltree, dexdump 28 classes); full code audit of all 4 sources; JVM PCM
tests 42/42 pass (tests/TestMain.java: original-style ops + edge cases +
synthetic trim→merge→mix→gain→insert→split pipeline). Bugs fixed:
progress feedback on every button/tile (pressed state + Khmer "កំពុងធ្វើ…"
toast, named progress dialog during long ops, success/error dialog);
dialog-after-destroy guard; external-storage-null fallback (app + provider);
picker state save/restore + persistable URI grant + cancel cleanup; Trim
range validation and Split very-short-file guard in Khmer; same-second
output overwrite (millisecond stamp); provider concrete MIME + projection;
MediaStore orphan cleanup/stream close; decode memory cap 400M→200M samples
+ gentler buffer growth; Outputs files-only; ad banner refresh after saving
AdMob ID; all engine/video error messages in Khmer. Still not run on
Lyly's Vivo Y21 (no emulator in sandbox) — codec paths compile-verified only.
| 2026-12-17 | AudioEditor-v1.2-code3-20261217.apk | 62273 | 7119c7007c32cf3c7b47d8758433577f188cadaf517ada9df71b43f89950aec8 | com.lyly.audioeditor | 1.2 (code 3) | Same debug keystore/cert as v1.0/v1.1 (b3abe521…f813b) — installs over v1.1, no uninstall needed |

v1.2 (Lyly: every button must have its own next screen with more
functions; pictures first): each of the 10 home tiles opens a dedicated
full screen with sub-functions (Trim waveform/fade/normalize, Split
point-or-equal-parts, Merge list reorder/crossfade, Mix volumes/delay,
Insert position/volume, Multi-track 4 tracks volume/mute, Volume
gain/normalize/peak analysis, Video-to-MP3 info/trim-range, MP3-to-Video
image preview/resolution choice incl. 1080p, Noise strength levels).
Preview images in previews-v1.2/ (11 PNGs 720x1280 + contact sheet,
PIL-drawn design previews). Self-test: JVM PCM tests 97/97 pass,
apksigner v2+v3 verify, aapt2 badging, API>24 grep clean (RELATIVE_PATH
guarded API29). Not run on Vivo Y21 — codec/1080p paths compile-verified
only.
| 2026-12-17 | AudioEditor-v1.3-code4-20261217.apk | 78657 | 5ddbe6682a99b37176734a4e450963283e20ac1346b65e04848f248e7108e7c0 | com.lyly.audioeditor | 1.3 (code 4) | Same debug keystore/cert as v1.0-v1.2 (b3abe521…f813b) — installs over v1.2, no uninstall needed |

v1.3 (Lyly: add the 5 Creative tiles below + Convert to WAV): new
"Creative" home section — Equalizer (5-band biquad EQ 60/230/910/3.6k/14k
Hz, presets Flat/Bass/Vocal/Treble), Text to Audio (Android TTS, Khmer/
English, pitch/speed, speak preview + synthesizeToFile save), Speech to
Text (mic SpeechRecognizer, Khmer/English, copy/share/save .txt; file
transcription honestly not possible via Android recognizer — play + note),
Voice Changer (Deep/Chipmunk pitch, Robot ring-mod, Echo, Reverb +
strength), Recorder (MediaRecorder AAC, pause/resume, timer, level meter,
list play/share/delete/send-to-Trim); plus Convert to WAV in Audio
Processing (16k/22.05k/44.1k/48k, mono/stereo, 16-bit PCM RIFF, size
estimate). RECORD_AUDIO runtime permission with Khmer explanation;
manifest queries for TTS/recognition services. Format Converter +
Compressor from screenshot NOT added (not ordered). Preview images in
previews-v1.3/ (home + 6 new screens + contact sheet, PIL design previews).
Self-test: JVM tests 132/132 pass (EQ/pitch/echo/ring/reverb/WAV header),
apksigner v2+v3 verify, aapt2 badging/permissions. TTS/STT depend on
device services (Khmer voice/recognition may be missing on Vivo Y21 —
honest in-app errors). Not run on Vivo Y21.
| 2026-12-17 | AudioEditor-v1.4-code5-20261217.apk | 144193 | 533dc0d9ce71dd33d311f8b5d8549b5b2952f23f8afc6cf84a9d7a8196610e3b | com.lyly.audioeditor | 1.4 (code 5) | Same debug keystore/cert as v1.0-v1.3 (b3abe521…f813b) — installs over v1.3, no uninstall needed. 10 languages, 423 keys x 10 = 4230 strings |
| 2026-12-17 | AudioEditor-v1.5-code6-20261217.apk | 156481 | d6b7a8f34f8d4eee36a791f76ce7a877616bbe89c5cdbf410ed8b31a51aef420 | com.lyly.audioeditor | 1.5 (code 6) | Same debug keystore/cert as v1.0-v1.4 (b3abe521…f813b) — installs over v1.4, no uninstall needed |

v1.5 (Lyly: top-left Settings screen with name, account, email, password,
watch ads): hamburger ☰ top-left opens dedicated Settings screen —
profile header (avatar initial, editable name, account status), local-only
account (email validation, password + confirm, show/hide eye; stored as
salted SHA-256 hash in SharedPreferences, never plaintext, no server yet —
stated in-app), log in/log out, change password (old verified), Watch Ads
section (simulated N Zone/Pou house ad, 5s countdown + progress bar, close
enabled after finish, grants PRO unlock 24h stored locally; real ads still
need AdMob ID/SDK — labeled in-app), Language shortcut, PRO status row,
About/version row. isPro() now also honors watch-ads pro_until_ms.
50 new string keys: 473 keys x 10 languages = 4730 strings, 0 missing,
0 placeholder mismatches, 0 unwrapped Khmer literals. JVM tests 155/155
pass (132 + 23 Account email/hash/verify). apksigner v2+v3 verify,
aapt2 badging v1.5 code6. Previews in previews-v1.5/ (Settings Khmer +
English, Watch Ads, contact sheet; PIL design previews). Not run on
Vivo Y21.
| 2026-12-17 | AudioEditor-v1.6-code7-20261217.apk | 160577 | f4a3f2e982c1a22b59c292990caa3b169bb20b8aa2f57ed93b685b30818617ee | com.lyly.audioeditor | 1.6 (code 7) | Same debug keystore/cert as v1.0-v1.5 (b3abe521…f813b) — installs over v1.5, no uninstall needed |

v1.6 (Lyly: Settings add Free plan + Upgrade below it; then make Watch Ads
and Free Plan area prettier): Settings Plan section below Watch Ads, above
shortcuts/About — current-plan card (Free plan with honest features/limits:
all features usable, ads shown, watch ads unlock PRO 24h; PRO plan with
expiry when test toggle or watch-ads 24h active) and below it a prominent
gold Upgrade card/button (benefits + price placeholder) opening the PRO
screen, busy feedback on tap. Polish round: gradient rounded cards
(teal Watch Ads, green Free / gold-purple PRO, gold-brown Upgrade), round
icon bubbles (▶/✓/♛/⬆), pill badges (gold "Reward: PRO 24 hours ♛",
green expiry pill, FREE/PRO + "current plan in use" pills), divider,
clear hierarchy/spacing, dark navy theme kept. 16 new string keys:
489 keys x 10 languages = 4890 strings, 0 missing, 0 placeholder
mismatches (verified by script; translations.md regenerated). JVM tests
155/155 pass, apksigner v2+v3 verify, aapt2 badging v1.6 code7. Previews
in previews-v1.6/ (Settings Khmer + English showing polished Watch Ads /
Free Plan / Upgrade, contact sheet; PIL design previews, not phone
screenshots). Not run on Vivo Y21.
| 2026-12-17 | AudioEditor-v1.7-code8-20261217.apk | 164673 | 4041006a010d8e03ca78943f7621ef770b993a2a1a95efb7743df36a6cd8b30e | com.lyly.audioeditor | 1.7 (code 8) | Same debug keystore/cert as v1.0-v1.6 (b3abe521…f813b) — installs over v1.6, no uninstall needed |

v1.7 (Lyly: before entering the app must create an account first, then
keep that account visible in Settings; "រួច Build"): account gate on
launch — no account -> Create Account screen first (logo/name/email/
password+confirm/language shortcut/already-have-account login toggle,
translated validation, busy feedback, shell hidden, back exits app);
account exists + logged out -> login gate; logged in -> enters.
Migration for v1.5/v1.6 accounts via Account.gateState() pure logic +
member-since stamp if missing. Settings top shows account clearly:
avatar initial, name, email, status, member-since date, edit name,
change password, log out (returns to login gate), delete account
(confirm dialog, clears acct_* -> create gate). Password stored only as
salted SHA-256 hash, never plaintext. 18 new keys, 1 version key
replaced: 506 keys x 10 languages = 5060 strings, 0 missing T()
literals, 0 placeholder mismatches (script-verified; translations.md
regenerated). JVM tests 159/159 pass (155 + 4 gate/migration).
apksigner v2+v3 verify, aapt2 badging v1.7 code8 minSdk24 target34.
Previews in previews-v1.7/ (create Khmer + English, login Khmer,
settings showing account, contact sheet; PIL design previews, not phone
screenshots). Local account only, no server/password recovery. Not run
on Vivo Y21.

v1.8 code9 (Lyly: add Mastering; before saving, Save-as MP3/WAV
buttons below that actually work; correction: only screens whose
work saves as audio files, not every screen):
AudioEditor-v1.8-code9-20261217.apk, 295,841 bytes,
sha256 c9e88da0ba233a9c89e1912f32bf52d0964e9903859e06dacba05edd1a6102f4,
com.lyly.audioeditor v1.8 code9 minSdk24 target34, same debug cert
(install over v1.7). Mastering tile (Audio Processing) + own screen:
presets Loud/Clear/Warm/Punchy, loudness target, limiter ceiling,
stereo width, bass/treble, normalize, waveform, Peak/Loudness
analysis; PCM chain EQ->width->compression->limiter.
MP3/WAV save buttons below on audio-output screens only: Trim,
Split, Merge, Mix, Insert, Multi-track, Volume Booster, Video to
MP3, Noise Remover, Equalizer, Text to Audio, Voice Changer,
Convert to WAV, Mastering (14 screens). NOT on Recorder (m4a),
Speech to Text (text), MP3 to Video (mp4), Settings/PRO/Language/
Outputs/Home. Real MP3 via bundled LAME 3.100 (LGPL, license in
native/LICENSE-LAME.txt, About credits LAME) arm64 libmp3enc.so
235,488 B in APK lib/arm64-v8a, 192 kbps; host-verified same code:
stereo+mono MP3 ffprobe mp3/duration/bitrate OK, frame sync ff fb,
ffmpeg decode OK. Non-arm64: clear translated error, WAV still works.
34 new keys: 540 keys x 10 = 5400 strings, 0 missing/placeholder
mismatch (script-verified, translations.md regenerated).
JVM tests 169/169 (159 + 10 mastering). apksigner v2+v3, aapt2
badging v1.8 code9, native lib in APK. Previews previews-v1.8/.
Not run on Vivo Y21 (no emulator); MP3 native path host-verified only.

v1.9 code10 (Lyly: Free plan pressing any work button pops an ad first,
then enters the work screen; Mastering/Convert to WAV/Equalizer/Voice
Changer add crown symbol as PRO plan; then "Mastering make with ai"):
AudioEditor-v1.9-code10-20261217.apk, 304,033 bytes,
sha256 960c290b1b804ecb75a54e971fee34b30683be53ae5b06702c5108272c3280ac,
com.lyly.audioeditor v1.9 code10 minSdk24 target34, same debug cert
(install over v1.8). Free-plan interstitial: every feature tile tap
shows full-screen simulated house ad (N Zone/Pou, 5s countdown +
progress, close enabled after, Watch Ads -> PRO 24h screen, Upgrade ->
PRO screen) then enters the work screen; PRO (test toggle or watch-ads
24h) enters directly; Back cancels entry. No extra ads elsewhere.
Crown on Mastering (already), Convert to WAV, Equalizer, Voice Changer
(now all crown; usable on Free after ad, consistent no-hard-gate).
AI Mastering: tile renamed "AI Mastering" crown; AI button analyzes
on-device (loudness/peak/dynamic range/spectral bass-mid-treble/stereo
width), chooses preset+target/ceiling/EQ/width, applies to sliders,
shows analysis + chosen settings, progress steps analyzing->applying;
manual controls remain below. Honest on-device algorithm, no internet.
24 new keys: 564 x 10 = 5640 strings, 0 missing/placeholder mismatch.
JVM tests 178/178 (169 + 9 AI decisions). apksigner v2+v3, aapt2
badging v1.9 code10, native lib in APK. Previews previews-v1.9/.
Not run on Vivo Y21 (no emulator).

v1.10 code11 (Lyly: "ឃើញតែប្រអប់ មានន័យមិច" — sees only boxes;
then "រួចបៀល" build/deliver):
AudioEditor-v1.10-code11-20261217.apk, 299,937 bytes,
sha256 c0388b8107ab772e47ce0135485c4286d1bd9c7716f6828c98d2e8aac7e166ff,
com.lyly.audioeditor v1.10 code11 minSdk24 target34, same debug cert
b3abe521...f813b (install over v1.9). Cause: (1) preview PNGs were
drawn with a Khmer-only font, so all Latin/symbol text rendered as
tofu boxes in the pictures Lyly saw; (2) in-app crown/robot/emoji/
symbol glyphs (chess queen, robot, globe, eye, play/pause/record,
scissors, sliders, folder, chart, floppy, house, joined-squares,
wavy dash, heavy plus, up/down black arrows, check, star, trigram)
are not guaranteed in Vivo Y21 / Android 11 fonts and can show as
boxes. Fix: audited every symbol in MainActivity + Strings (all 10
languages) and removed/replaced all risky glyphs. Premium tiles now
show a gold "PRO" pill badge (text) instead of crown; tile icons are
ASCII letter badges (AI/EQ/VC/WAV/TR/REC/...); AI Mastering uses "AI"
badge/text, no robot; hamburger drawn as 3 bars; language button is
code only (KM); password eye is Show/Hide text; settings bubbles are
AD/PRO/FREE/UP text; play/pause/stop/check/plus are text/ASCII.
Remaining non-ASCII is standard punctuation (em dash, bullet,
ellipsis, arrow, single guillemet, up/down arrows) in Roboto/Noto
plus CJK punctuation in CJK translations. Features unchanged.
560 keys x 10 = 5600 strings (4 duplicate keys merged after symbol
removal), 0 missing T() literals, 0 placeholder mismatches,
translations.md regenerated UTF-8. JVM tests 178/178. apksigner
v2+v3 verify, aapt2 badging v1.10 code11, native LAME lib in APK.
Previews previews-v1.10/ redrawn with mixed Khmer+Latin fonts (no
boxes; verified visually). Not run on Vivo Y21 (no emulator).

v1.11 code12 (Lyly: "កន្លែងមើល watch ads ទទួលបាន Pro plane ត្រូវដាក់
៣ ads"; then "Protect from hacker"; then "រួច Build"):
AudioEditor-v1.11-code12-20261217.apk, 308,210 bytes,
sha256 bb0e7bb5aa7737a221cae9d80ac2b0b6c2c97b9e74f7295078a970daa2dc2761,
com.lyly.audioeditor v1.11 code12 minSdk24 target34, same debug cert
b3abe521...f813b (install over v1.10). Cancelled persistent-banner
attempt reverted first (BannerAds.java + rotation + its tests/keys
removed; static house banner under title = v1.10 behaviour).
Watch Ads for PRO now requires 3 ads in a row (each simulated house
ad 5s, progress "Ads ទី 1/3, 2/3, 3/3", overall progress bar);
PRO 24h granted only after the 3rd; quit/back mid-way = no reward,
toast shows watched x/3. Settings/plan/interstitial text updated to
"watch 3 ads". Free interstitial before work screen unchanged (1 ad).
Hacker protection: signing-cert SHA-256 check at launch (repackaged
APK blocked with dialog; expected cert XOR-obfuscated — update
Security.CERT_X for Play Store release key), debugger detection
warning, root detection warning (su paths/test-keys/Magisk pkgs),
PRO expiry + PRO test toggle + account record stored with
HMAC-SHA256 tags (hand-edited prefs do not grant PRO / fail account
integrity at login; one-time migration stamps v1.10 values),
allowBackup=false, usesCleartextTraffic=false + network security
config cleartext off, only launcher activity exported (provider
exported=false), HMAC key XOR-obfuscated. Honest: client protection
raises the bar, not 100%; real PRO needs Play Billing server-side
verification later.
573 keys x 10 = 5730 strings, 0 missing T() literals, 0 placeholder
mismatches, no tofu symbols. JVM tests 194/194 (178 + 6 WatchAds +
10 Security HMAC/tamper). apksigner v2+v3 verify, aapt2 badging
v1.11 code12, native LAME lib + network config in APK.
Previews previews-v1.11/ (watch ads 1/3 + settings card + contact
sheet, mixed Khmer+Latin fonts, no boxes). Not run on Vivo Y21.

## v1.12 code13 — 2026-12-17 (real AdMob + Play Billing)
AudioEditor-v1.12-code13-20261217.apk, 5,702,682 bytes,
sha256 7b1a85fec9ff1509f451573dba73ab71d51746b8d43f069aa134f1875ef146e3,
com.lyly.audioeditor v1.12 code13 minSdk24 target34.
NEW signing key (audioeditor.keystore, cert SHA-256
5b7ae69e...8bc32b; Security.CERT_X updated to match).
Different key from v1.11 debug cert: uninstall v1.11 first,
account/PRO data on phone is lost.
Gradle migration (AGP 8.5.2, layout unchanged: src/ res/
manifest root native/lib), GitHub Actions private repo
lylyneang/audio-editor run 49886471278 success.
Real Google AdMob: UMP consent first, adaptive banner top
(Free only), interstitial 1 per feature entry (never blocks),
rewarded 3 earned = PRO 24h. Google TEST IDs in AdsConfig
+ manifest until Lyly's real AdMob IDs. Play Billing 7.1.1
subscription pro_monthly ($2/month in Play Console), buy +
restore + acknowledge, PRO stored HMAC-locked (pro_sub_tag).
Simulated ads + PRO test toggle + AdMob-ID field removed.
INTERNET/AD_ID/BILLING permissions. Privacy policy text
in-app 10 languages + UMP privacy options; hosted URL
still empty (AdsConfig.PRIVACY_POLICY_URL).
594 keys x 10 = 5940 strings, 0 missing T() literals.
JVM tests 202/202. Not run on Vivo Y21; test ads + billing
need phone / Play Console product to verify end to end.

## v1.13 code14 — 2026-12-17 (real AdMob IDs)
AudioEditor-v1.13-code14-20261217.apk, 5,702,686 bytes,
sha256 3549f0d1bf8cf54482ed38db3913a967c7b47a58be4ead61c92394fdd9f1655c,
com.lyly.audioeditor v1.13 code14 minSdk24 target34, same signing
key as v1.12 (install over v1.12 OK; uninstall v1.11 first).
Lyly REAL AdMob IDs in AdsConfig + manifest: app
ca-app-pub-4152645272793712~6059970174, banner .../9113654718,
interstitial .../6487491379, rewarded .../6842568802 (verified
strings in classes2.dex + manifest, no Google test IDs left).
Privacy policy URL https://lylyneang.github.io/audio-editor-privacy/
GitHub Actions run 49891231182 success; JVM tests step in CI
202/202 PASS (real-ids check updated). WARNING: never tap own
ads (invalid traffic ban). Ads limited until AdMob app review /
Play Store listing approved. Not run on Vivo Y21.
| 2026-12-17 | AudioEditor-v1.15-code16-20261217.apk | 5719066 | 010b11c8ac2616c03e60a9682fabfcd49e2b69fbcab37f09eb379b30fbad160b | com.lyly.audioeditor | 1.15 (code 16) | Same keystore/cert as v1.12-v1.14 (5b7ae69e...8bc32b) — installs over v1.12+, no uninstall |

v1.15 LIVE PREVIEW (Lyly: work screens must show result immediately,
e.g. Voice Changer changes sound instantly during playback; then
"do the other work too"): real-time AudioTrack streaming DSP
(LiveDsp pure-Java + LivePreview multi-track player). True-live
while playing, position never resets, A/B effect toggle + seek +
position on every live row: Voice Changer presets/strength
(Deep/Chipmunk read-rate pitch, Robot/Echo/Reverb DSP), Equalizer
5 bands + presets, Volume Booster gain, Noise Remover strength
(HP+gate approx), Trim loop region, AI Mastering sliders/presets/AI
(bass/treble/width/ceiling/loudness approx), Split loop first part,
Merge sequence + crossfade, Mix volumes/delay, Insert position/
volume (live overlay preview; export splices exactly), Multi-track
volumes/mute, Video-to-MP3 loop region, MP3-to-Video/WAV/STT-file
live playback. Instant-after-process: every export success dialog
now has Play-now button; TTS pitch/speed release re-speaks instantly;
STT partial results already live; Recorder level meter already live.
Preview cap 8 minutes/track (stated in UI). Export MP3/WAV unchanged
offline paths. TEST AdMob IDs in this phone-test build (safe to tap,
no earnings); real IDs kept in AdsConfig comment + git history for
release restore. New strings x10 languages. Tests 219/219 PASS
(+17 live DSP). GitHub Actions run 49953315810 success, commit
94d1ba38. Verified: aapt2 package/version/target35, apksigner cert,
test IDs present x4 in dex/manifest, real IDs absent, LivePreview/
LiveDsp in dex. NOT phone-tested (no Vivo Y21 here) — live feel,
AudioTrack latency and decode of his files need his phone test.
| 2026-12-17 | AudioEditor-v1.16-code17-20261217.apk | 5702686 | 8f80fa218a016caff62cefde9f918fa938392a1a5bebce617c953797a97ee357 | com.lyly.audioeditor | 1.16 (code 17) | Same keystore/cert as v1.12+ — installs over, no uninstall |

v1.16 (Lyly batch): no working panel/toast anywhere; waveform
display deleted entirely; work screens short labels only (long
info paragraphs removed, presets Loud/Clear/Warm/Punchy, voice
Deep/Chipmunk/Robot/Echo/Reverb, EQ Flat/Bass/Vocal/Treble);
AI Mastering renamed Sound Mastering (correct English) with
stronger chain: high-pass 30Hz, 5-band EQ, de-esser, stereo
width, compressor threshold/ratio, loudness toward -14 LUFS
approx, limiter ceiling; live preview same chain; Auto apply
and every export auto-play result immediately. TEST AdMob IDs.
GitHub Actions run 50015816752 success, commit 57b868db.
Verified in APK dex: Sound Mastering present; AI Mastering /
working-panel / waveform strings absent; test IDs present,
real IDs absent. NOT phone-tested (no Vivo Y21 here).
| 2026-12-19 | AudioEditor-v1.17-code18-20261219.apk | 6532813 | 06126e5e5229a7f9b807b282d050d935e066c9fa5dd4389f843f1d161edc2804 | com.lyly.audioeditor | 1.17 (code 18) | Same keystore/cert as v1.12+ (5b7ae69e...8bc32b) — installs over v1.12+, no uninstall |

v1.17 (Lyly: fix all 70 audit issues, then Build once;
PRO = no ads only, all features free): groups A-D fixes +
integration. Play blockers cleared: targetSdk/compileSdk 36
(AGP 8.13.2, Gradle 8.13, CI installs android-36 platform +
build-tools 36), Play Billing 8.3.0 (PendingPurchasesParams,
auto-reconnection, QueryProductDetailsResult), AdMob 25.5.0,
UMP 4.0.0. Signing-cert check no longer bricks Play App
Signing builds: upload cert or configured
Security.PLAY_SIGNING_CERT_SHA256 (still empty — fill from
Play Console App integrity) pass silently; unknown cert
warns once and app stays usable. TEST AdMob IDs in this
build (safe to tap, no earnings; real IDs only in AdsConfig
comment for release restore). JVM tests 362/362 (357 + 5
cert/string), strings 577 keys x 10 languages complete,
no working-panel / waveform / AI Mastering strings in
source or dex; Sound Mastering + test IDs verified in dex,
real IDs absent. GitHub Actions run 50508354029 success,
commits c1d04fa0 + 55b089ef; APK/AAB delivered as release
v1.17-code18 assets because the account Actions artifact
storage quota is full (old audio-editor artifacts deleted;
tienlen/n-zone artifacts untouched). AAB beside APK:
AudioEditor-v1.17-code18-20261219.aab, 6215456 bytes,
sha256 dd708c41b22e93c77b29e4bc97f7b9227b4a27aa35d740abc490949a290d923d.
Verified locally: aapt2 package/versionCode18/versionName
1.17/targetSdk36/compileSdk36, apksigner cert identical to
v1.16, native libmp3enc.so arm64 present. NOT phone-tested
— install once and check on the phone (see handoff list).
| 2026-12-19 | AudioEditor-v1.18-code19-20261219.apk | 6532813 | ce190d42d6e052745adf75eccb45f39d71d3da4840677dfe3310b5769978ceec | com.lyly.audioeditor | 1.18 (code 19) | Same keystore/cert as v1.12+ (5b7ae69e...8bc32b) — installs over v1.17, no uninstall |

v1.18 (urgent bug: Lyly «បើកមិនចេញ កន្លែងការងារ» — work
screens would not open on Vivo Y21): root cause was the
free-plan interstitial gate latching forever when show()
neither presented the ad nor fired dismiss/fail (guard
interstitialShowing/pendingOp cleared only in the ad
callback; goHome cleared only pendingOp). Fix fail-open:
onAdShowed callback + 4s watchdog, onResume recovery,
stale-guard recovery on next tap, goHome/Outputs clear both
fields, generation-guarded idempotent finisher, try/catch
around ad show (interstitial + rewarded) and ads/billing
init, openTool safety net with toast, frequency cap burned
only on actual presentation, loaded interstitial discarded
after 50 min. TEST AdMob IDs, PRO = no ads only.
Regression tests +7 gate/watchdog/resume/string; JVM tests
369/369 local + CI. GitHub Actions run 50510421691 success,
commit 1746879d. Verified: aapt2 package/versionCode19/
versionName1.18/targetSdk36, apksigner cert identical to
v1.17, dex contains watchdog/recovery strings + test IDs,
real IDs absent, libmp3enc.so arm64 present. AAB beside
APK: AudioEditor-v1.18-code19-20261219.aab, 6218908 bytes,
sha256 0d782e082d64434f83cd5b2da3fa4158f06bf0c41f048422e74376e5fb523ddc.
NOT phone-tested — Lyly to confirm tiles open on Vivo Y21.
| 2026-12-20 | AudioEditor-v1.19-code20-20261219.apk | 6532813 | 21536c52d1e4d2e66d952241bf5756241dc404850f013e94a1c0564e21d2a6a7 | com.lyly.audioeditor | 1.19 (code 20) | Same keystore/cert as v1.12+ (5b7ae69e...8bc32b) — installs over v1.18, no uninstall |

v1.19 (Lyly batch): work screens open immediately (no ad
before entry, slow internet never blocks work); small Save
buttons (MP3/WAV); Free save waits for ads first — PRO
features (Multi-track, Split, Volume Booster, MP3 to Video,
Noise Remover, Convert to WAV, Sound Mastering, Text to
Audio, Speech to Text, Voice Changer; small PRO badge)
watch 3 interstitials in a row, non-PRO features 1; wait
max 30s per ad with Ads 1/3..3/3 on the Save button, then
short error + tap Save again, never save early; PRO (paid
or 24h) saves immediately. Watch Ads raised 3 -> 5 rewarded
= PRO 24h, text x10 languages. Every output copied +
verified to public Music/Movies/Download AudioEditor
(MediaStore, retry, short error on failure, Outputs
backfill, share guard). TEST AdMob IDs. GitHub Actions run
50515623967 success, commit c855fa45. AAB beside APK:
AudioEditor-v1.19-code20-20261219.aab, 6222658 bytes,
sha256 a9fd264a3a2e310b3a4ec84ed56fb8ffccefdb483b0f8181be8d21f1fec3eab3.
Verified dex: test IDs present, real IDs absent, Ads count
+ Watch Ads 5 text present, libmp3enc.so arm64, manifest
1.19/com.lyly.audioeditor. NOT phone-tested.
| 2026-12-20 | AudioEditor-v1.20-code21-20261220.apk | 6532813 | a0b39923e897618ecc1b54128287c74b84d7471ec530b034a853ed844b0acaf0 | com.lyly.audioeditor | 1.20 (code 21) | Same keystore/cert as v1.12+ — installs over v1.19, no uninstall |

v1.20 (Lyly: work screens still would not open; banner
blocking the app; no internet = PRO features closed,
only non-PRO open; offline tell ads immediately, do not
wait): ads/billing/UMP consent initialise ONCE per
process (v1.17 retried consent on every home/resume);
no ads work on tile-tap path; banner fixed 320x50 in a
clipped 50dp slot, collapsed until loaded, waits for
internet in background, never overlays/blocks tiles;
tile children non-clickable; openTool builds screen
before swapping views, error type shown in toast;
version "v1.20" shown under title. Offline: PRO tiles
dimmed, tap shows "ត្រូវការ Internet" (10 languages) and
does not open (everyone incl. paid PRO); non-PRO tiles
open offline; Save/Watch Ads offline tell immediately,
no ad load/wait, Free does not save. TEST AdMob IDs.
NEW CI job: API 30 emulator (Vivo Y21 Android 11)
UiAutomator real tile tap -> work screen, PASS run
50519703271 (build + tile-tap-test success), commit
07c6c9bd. AAB beside APK 6224147 bytes sha256
d8a6bfedfec05f5562c3c50c84a930f90d9b315262dd3647f48605662e04c723.
Verified dex: v1.20 + Internet-required text + test IDs,
real IDs absent, libmp3enc.so arm64. NOT yet phone-tested.
| 2026-12-20 | AudioEditor-v1.21-code22-20261220.apk | 6532813 | (see release) | com.lyly.audioeditor | 1.21 (code 22) | Same keystore/cert as v1.12+ — installs over v1.20, no uninstall |

v1.21 (Lyly: Merge cannot select songs): ROOT CAUSE —
Merge pick button shipped with EMPTY text and transparent
background (invisible 48dp blank beside each file row), so
there was no visible way to pick. Mix/Insert/Multi-track
use fileSlotRow with visible Choose-file buttons (OK).
Fix: visible bordered "ជ្រើស/Choose" button (10 languages)
plus the file-name row itself is tappable. Emulator API 30
test extended: scroll Merge tile into view, tap, two pick
buttons visible, tap CHOOSE, system picker opens — PASS
run 50528610332 (build + tile-tap-test success), commit
923bd448. TEST AdMob IDs. NOT yet phone-tested.
