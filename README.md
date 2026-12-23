# KatBridge Android
Lightweight executor, no LLM/agent. Foreground service, HTTP port 8789, only Tailscale 100.64.0.0/10 (+loopback) accepted, 403 otherwise. Audit log in app private storage (audit.log), GET /audit last 100.
Endpoints: GET /health /info /apps /files?path= /audit; POST /run {command} (sh -c, 30s timeout), /open {url|package}, /toast {text}, /vibrate {ms}, /notify {title,text}.
Build: ./build.sh (manual aapt2+javac+d8+zipalign+apksigner, toolchain in ./toolchain — JDK17 Temurin, platform 34, build-tools 34). Output ~/workspace/your_files/kat-bridge-android.apk, debug-signed.
Note: sdkmanager could not traverse VM proxy auth, so platform/build-tools zips were fetched directly via curl from dl.google.com.

## v2.0 (versionCode 10)
Full control + luxury UI. New: KatAccessibilityService (/tap /swipe /text /key
/screen /lock), KatNotificationListener (/notifications, /notifications/clear),
Controls (/volume /brightness /flashlight /clipboard /sms /sms/send /contacts
/calls /call /location /wifi /bluetooth /wake), /screenshot via MediaProjection
consent from the app ("Screenshot permission do" row), premium dark/emerald/gold
MainActivity with permission rows + status pills + audit preview.

## v3.0.0 (versionCode 20)
All approved features except photo auto-backup (explicitly not built).
Existing v2 endpoints unchanged; Tailscale-only + audit log retained
(v3 actions get an explicit audit line, no payloads). Screenshot
permission behaviour unchanged (still off unless user grants it).
New code: V3.java, AlarmReceiver.java; notification reply in
KatNotificationListener; geofence poll thread + camera FGS promotion
in BridgeService; new permission rows in MainActivity.

New endpoints:
- GET  /battery — percent, status, charging, plugged, temperatureC,
  voltageMv, health, chargeTimeRemainingMs.
- POST /alarm {hour, minute, label?, days?[1=Sun..7=Sat], skipUi?} —
  system Clock app alarm (SET_ALARM, auto-granted).
- POST /timer {seconds, label?, skipUi?} — system Clock app timer.
- POST /alarm/exact {atEpochMs, label?, speak?} — own exact alarm:
  high-priority notification + vibration + 60s alarm-stream ring +
  optional TTS. Exact needs "Alarms & reminders" access, else inexact
  with warning in response.
- GET  /dnd — policyAccess, filter, dndOn.
- POST /dnd {on:bool} or {mode: all|priority|none|alarms} — needs DND
  policy access (Do Not Disturb row in app).
- POST /mediascan {path? | paths?[]} — MediaScannerConnection refresh;
  directory scanned recursively (cap 5000 files), waits up to 25s.
- GET  /file/download?path=/sdcard/... — {name,size,base64}, cap 50MB.
- POST /file/upload {path, base64, scan?=true} — writes file, creates
  parent folders, media-scans it. Cap 50MB.
- GET  /storage?path=/sdcard&limit=30 — total/free/used + recursive
  sizes of top-level entries, largest first (25s walk cap).
- GET  /usage?hours=24 — per-app foreground minutes, top 50. Needs
  Usage access special grant (Usage access row in app).
- POST /ring {seconds?=60, max 300} — find-my-phone: alarm+ring
  streams to max, ringer normal, looping alarm sound + vibration;
  volumes/ringer restored on stop.
- POST /ring/stop — silence early, restore volumes.
- POST /speak {text, lang?="en-IN", rate?, pitch?, flush?=true} — TTS;
  falls back to English if voice data missing, says so in response.
- POST /camera {facing?: "back"|"front"} — explicit-call only; JPEG
  (largest size up to ~8MP) saved to Pictures/KatBridge/kat-<ts>.jpg,
  returns path/size; fetch bytes via /file/download. Needs CAMERA
  permission (Camera row in app). FGS promoted to camera type only
  during capture. Android 14+ may still block background camera on
  some OEM builds — error message says to open the app once and retry.
- POST /notifications/reply {text, key? | package?, title?} — inline
  reply via the notification's RemoteInput action; notification must
  still be in the shade. GET /notifications now includes key +
  replyable per item.
- GET  /geofence — configured, home lat/lng/radius, inside, last
  event/check/distance.
- POST /geofence {lat,lng,radiusM?=150} or {useCurrent:true} — set
  home point. Best-effort, no Play services: service polls
  last-known location every 60s, ignores fixes older than 10 min,
  audits + notifies on entered/exited transitions.
- POST /geofence/clear — disable.
- Clipboard GET/POST /clipboard unchanged (both directions). Note:
  Android 10+ restricts clipboard *reads* to the focused app/default
  IME, so GET may return empty while KatBridge is in background;
  POST (set) works from background.

New permissions to grant on the phone (rows added in app):
CAMERA (runtime), Do Not Disturb access (special), Usage access
(special), Exact alarms / Alarms & reminders (special, Android 12+),
Background location "Allow all the time" (for reliable geofence while
locked). SET_ALARM is normal/auto-granted. ACCESS_NOTIFICATION_POLICY
and PACKAGE_USAGE_STATS are declared; the special-access toggles above
are what actually enable them.

Not on-device tested — build/sign verified only. Known risks: OEM
Clock app may ignore skipUi; background camera may be blocked by
Android 14/OEM policy; geofence depends on location fixes other apps
generate (passive/last-known), so arrival detection can lag.

## v3.1.0 (versionCode 21)
Audio playback + TTS voice selection. Existing endpoints unchanged;
Tailscale-only + audit log retained (new actions audited, no payloads).
- POST /play {path} — play an audio file via MediaPlayer on the music
  stream (USAGE_MEDIA). Returns {playing, path, durationMs}. Stops any
  previous /play playback first. {ok:false,error:"file not found: ..."}
  if the file does not exist; decode/prepare failures also return
  ok:false with the reason. Player auto-releases on completion/error.
- POST /play/stop — stop playback; returns {wasPlaying, path?}.
- GET  /voices — list TTS engine voices: {count, currentVoice?,
  defaultEngine?, voices:[{name, locale, quality, latency,
  networkRequired}]}. Quality/latency are Android Voice constants
  (higher quality = better). Initialises TTS on first call (may take
  a few seconds); retries if the engine is not ready yet.
- POST /speak gains optional {voice} — exact voice name from
  GET /voices; unknown name returns ok:false naming /voices.
  Response includes voice when one was selected. Note: selecting a
  voice also sets its locale; an explicit {lang} in the same call is
  applied after, so pass only one of voice/lang unless intentional.
  Network voices need connectivity and may fail silently in TTS.

Not on-device tested — build/sign verified only.
Note: POST /play already existed pre-v3.1 (with /pause /resume /stop
/playing); v3.1 adds the /play/stop alias, playing:true in the /play
response, and wasPlaying/path in the stop response. Single shared
MediaPlayer — a new /play stops the previous playback.

## v4.0.0 (versionCode 30)
Premium iOS-style redesign + feature expansion. Existing endpoints
unchanged; Tailscale-only + audit log retained (v4 actions audited, no
payloads). Screenshot permission still OFF unless user grants it in
Settings tab. No photo auto-backup. No silent install/uninstall.
New code: V4.java; MainActivity fully rewritten.

UI (native views, no Compose/libs): iOS design language, dark premium.
True-black grouped background, inset rounded cards (10dp radius, iOS
grouped lists), hairline separators inset 56dp, large titles (34sp),
SF-like type hierarchy, iOS system colors (green #30D158 accent,
Catherine emerald for brand), colored rounded-square icon tiles,
native-drawn iOS toggle switches (51x31, green track, white knob),
chevrons with value labels, segmented control, bottom tab bar with
hairline. Tabs:
- Home: battery ring (canvas arc, % + charging bolt), bridge status
  hero card (Connected/Stopped, URL, storage), service toggle,
  copy bridge URL, quick actions (speak test, heartbeat vibrate,
  flashlight, ring, stop ring/audio). Live refresh every 3s.
- Controls: live iOS switches for DND, flashlight, Wi-Fi, Bluetooth
  (real getters/setters), speak/ring/wake/lock actions, torch
  patterns (SOS, strobe).
- Activity: audit log viewer, newest first, segmented filter
  (All/Commands/Rejected), clear-log button.
- Settings: permission center (all rows incl. new Calendar +
  Physical activity, Granted/Pending pills, tap to grant), About
  (version, Tailscale IP).
App icon: premium emerald layered tile, bright green K, mint dot
(vector adaptive icon).

New endpoints:
- GET  /device — manufacturer/brand/model/device/android/sdk/patch,
  uptime, boot time, timezone/locale, bridge version/port/running,
  storage, RAM, battery (full V3 object), network (full object),
  display px/dpi, screenInteractive, powerSave, tailscaleIp.
- GET  /network — connected, transport (wifi/cellular/vpn/ethernet),
  internet/validated/metered, link kbps, signal dBm, wifi
  {ssid,bssid,ip,rssi,linkSpeed,frequency} (SSID may be
  "<unknown ssid>" without location permission — Android rule),
  mobile {simState, operator names, country, roaming, dataEnabled}
  (no number/IMEI), all local IPv4 addresses with tailscale flag,
  tailscaleIp/tailscaleReachable, bluetoothOn, airplaneMode.
- GET  /brightness — level, percent, mode (manual/automatic),
  canWrite. (POST /brightness unchanged; GET /brightness/get alias.)
  GET /volume already existed (all streams + ringerMode).
- POST /torch/pattern {pattern: sos|blink|strobe|stop, count?} —
  flashlight patterns on a daemon thread; stop cancels; one at a time.
- GET  /sensors — one-shot snapshot (accel/gyro/magnetic/light/
  proximity/pressure/humidity/temp/stepCounter/rotationVector,
  waits up to 2.5s) + full available-sensor list, lightLux,
  proximityCm, stepsSinceBoot when present.
- GET  /steps — hardware step counter since boot. Needs
  ACTIVITY_RECOGNITION (Physical activity row). Daily totals need a
  caller-stored baseline.
- GET  /screen/state — interactive/screenOn, keyguardLocked/Secure,
  powerSaveMode. POST /screen/on — wake (same as /wake).
- GET  /processes — running app processes, best effort. Android
  limits normal apps to their own processes; response says so,
  use /usage for per-app foreground time.
- GET  /calendar?days=7&limit=50 — upcoming events (title, start/end,
  location, allDay, calendar, description). Needs READ_CALENDAR
  (Calendar row). Recurring-event expansion is not done (raw
  DTSTART rows only).
- POST /vibrate/pattern {pattern: heartbeat|sos|nudge|double|long|
  custom|stop, timings?[]} — waveform vibration with amplitudes.
- GET  /health extended: version 4.0.0, uptimeMs, battery object.

New permissions to grant on the phone (Settings tab rows):
READ_CALENDAR (Calendar), ACTIVITY_RECOGNITION (Physical activity,
Android 10+). Everything else reuses existing grants.

Not on-device tested — build/sign verified only. Known risks: emoji
icon tiles render per OEM font; Wi-Fi toggle may open system panel
(Android 10+); SSID needs location permission; step counter depends
on hardware; calendar recurring events not expanded; processes list
limited by Android.

## v4.1.0 (versionCode 31)
User-feedback fixes. Existing endpoints unchanged; Tailscale-only +
audit log retained. Screenshot still OFF unless granted. No photo
auto-backup. APK 766 KB (voice clips + avatar embedded).

1. Generic TTS removed from UI: Catherine's real voice clips are
   embedded as res/raw (kat_voice_sweet/rule/test.mp3, ~616 KB total).
   In-app Speak test (Home + Controls), tapping the avatar, and the
   widget Speak button all play a rotating embedded clip via
   MediaPlayer (KatVoice.java) — never Google TTS. POST /speak stays
   as API-only fallback; its response now carries
   engine:"google-tts-fallback" + a note saying so. /alarm/exact
   {speak} still uses that fallback for arbitrary alarm text.
2. Home-screen widgets (KatWidgets.java + KatWidgetActionReceiver):
   - "Catherine status": avatar, bridge Connected/Stopped, battery %,
     storage free; tap opens the app.
   - "Catherine quick actions": flashlight toggle, DND toggle, Speak
     (Catherine clip), Ring/Stop toggle; active toggles highlight
     emerald. iOS-style dark emerald rounded cards.
   Refresh: system period 30 min, after every widget tap, and when
   the bridge service starts/stops (KatWidgets.refreshAll).
3. App icon: premium layered emerald glass + gold double ring +
   refined K monogram (gold stem, emerald arms, serif caps), presence
   dot, sparkle; adaptive icon with gradient background + monochrome.
4. Animated avatar (AvatarView.java) in Home header: Catherine's face
   (512x512 crop of catherine-face-reference.png, 39 KB, circular
   crop) with breathing scale, pulsing emerald/gold ring glow,
   rotating shimmer arc, parallax drift, pulsing presence dot.
   Tap = plays her voice clip.
5. Premium toast (KatToast.java): iOS-style dark pill banner,
   emerald ring accent, Catherine avatar thumb, slide+fade. All
   in-app toasts use it. POST /toast shows it as a system overlay
   when "Display over other apps" is granted (new Settings-tab row,
   SYSTEM_ALERT_WINDOW declared), else falls back to a plain Toast;
   response adds shownAs:"overlay"|"toast" + overlayGranted.

New permission to grant (Settings tab row): Display over other apps
(SYSTEM_ALERT_WINDOW, special access) — only for the premium /toast
banner outside the app; everything else works without it.

Not on-device tested — build/sign verified only. Known risks: widget
RemoteViews styling is launcher-dependent (some launchers ignore
backgrounds/radius); overlay banner needs the special-access grant
and OEMs may still suppress it; avatar animation runs ~30fps while
Home is visible (stops when the view detaches).

## v4.2.0 (versionCode 32)
User feedback: widgets didn't look premium; wants Catherine's animated
avatar like in the Muse app, on the home screen. Existing endpoints
unchanged; Tailscale-only + audit retained. Screenshot still OFF unless
granted. No photo auto-backup. No robot TTS in UI. APK 774 KB.

1. Floating animated avatar (FloatingAvatar.java): AppWidgets cannot
   animate, so Catherine floats as a chat-head overlay
   (SYSTEM_ALERT_WINDOW, same "Display over other apps" grant as the
   premium toast). Circular portrait (AvatarView, 76dp) with breathing
   scale, pulsing emerald/gold ring, rotating shimmer, presence dot.
   Draggable; snaps to nearest edge with ease animation; position +
   enabled state persisted in SharedPreferences. Tap = Catherine's real
   voice clip; double-tap = open app; long-press = mini menu (Open
   KatBridge / Speak / Hide Catherine, auto-dismiss 6s). Owned by the
   foreground BridgeService process — survives closing the app UI,
   restored on service start if enabled, removed on service destroy.
   Toggle: Settings tab -> "Catherine on home screen" -> Floating
   Catherine (prompts for overlay grant first if missing).
   API: POST /avatar {show:true|false} or {action:show|hide|toggle};
   GET /avatar -> {showing, enabled, overlayGranted}. Audited.
   /health adds avatarShowing/avatarEnabled.
2. Premium widgets redesign (KatWidgets.java): content rendered as
   canvas-drawn bitmaps sized from widget options (crisp ~1.6x, capped
   1400x700) — gradient dark-emerald glass, emerald/gold aurora glows,
   top sheen, gold hairline, soft shadow, refined typography.
   Status: avatar with ring + presence dot, "Catherine / KATBRIDGE",
   status pill, drawn battery ring with % and storage. Actions: header
   avatar/name/status + four glass tiles (drawn sun/moon/note/bell
   icons, no emoji font), active tile emerald gradient + gold border.
   Tap zones are transparent overlay views over the bitmap.
   Refresh: tap, service start/stop, resize
   (onAppWidgetOptionsChanged), system period 15 min (Android clamps
   to 30), plus BridgeService refreshes widgets every 15 min.
3. AvatarView now takes a size (104dp in app, 76dp floating).

Permissions: no new ones — floating avatar reuses Display over other
apps (SYSTEM_ALERT_WINDOW, already declared + Settings row). If not
granted, toggle/API say so plainly instead of failing silently.

Not on-device tested — build/sign verified only. Known risks: overlay
needs the special-access grant and OEMs (Vivo) may still suppress or
kill it (battery exemption + autostart help); widget bitmap tap zones
are approximate and launcher-dependent (bitmap stretches fitXY, zones
are fixed fractions); some launchers crop widget corners differently.

## v4.3.0 (versionCode 33)
OTA self-update. Existing endpoints unchanged; Tailscale-only + audit
retained (/update/* audited). Screenshot still OFF unless granted.
No photo auto-backup. New code: UpdateManager.java, KatFileProvider.java
(minimal FileProvider stand-in — manual build has no AndroidX; serves
only the pending update APK, read-only, grantUriPermissions).

Flow: Catherine uploads the new APK (POST /file/upload to Download),
then POST /update/push {path}. App verifies the file is a valid APK
(PackageManager archive info) and that its package is com.kat.bridge
(refuses anything else), compares versionCode with installed. If
newer: pending state saved in SharedPreferences (kat_update), premium
KatToast banner "KatBridge vX ready — tap to install" shown for 12s;
tapping it launches the system package installer (content:// URI via
KatFileProvider, FLAG_GRANT_READ_URI_PERMISSION). If not newer:
nothing pending, no installer, response says so.

Endpoints:
- POST /update/push {path} -> {ok, currentVersion,
  currentVersionCode, updateVersion, updateVersionCode, newer, path,
  sizeBytes, pending?, bannerShown?, installerLaunched:false, note,
  canRequestInstall}. installerLaunched is false on push by design —
  the banner tap (or /update/install) launches it.
- POST /update/install -> launches installer for the pending APK
  immediately {ok, installerLaunched, updateVersion, ...}. If
  "Install unknown apps" is not granted, opens that settings screen
  instead and returns needsInstallPermission:true. No pending ->
  ok:false.
- GET  /update/status -> {ok, pending, currentVersion,
  currentVersionCode, canRequestInstall, updateVersion?,
  updateVersionCode?, path?, fileExists?, pushedAt?}.
- GET  /health adds version 4.3.0 + updatePending.

After-update cleanup: on BridgeService start, if installed
versionCode >= pending versionCode, the pushed APK file is deleted,
pending state cleared, and premium banner "Updated to vX 💚" shown
once. If the pending file vanished before install, state is cleared
silently.

UI: Settings tab gains iOS-style "Software update" section (current
version, pending state, Install row when pending, honest footer:
Android never installs silently) and an "Install unknown apps"
permission row (REQUEST_INSTALL_PACKAGES declared;
ACTION_MANAGE_UNKNOWN_APP_SOURCES grant flow).

Honest limits: Android requires the user's tap in the system
installer — no silent install, ever. "Install unknown apps" must be
granted once for KatBridge. Banner tap needs the Display-over-apps
grant; without it the banner is a plain toast and install goes via
Settings > Software update or POST /update/install. Not on-device
tested — build/sign verified only.

## v4.4.0 (versionCode 34)
Fixes from user's on-device screenshots + animated Catherine character.
1. Widget wash-out/blank-card root cause: Paint alpha leak — drawCard's
   translucent shadow fill left paint alpha ~90/255, so the "dark emerald
   glass" gradient, avatar photo and tiles all rendered translucent
   (grey washed status widget; near-white blank actions widget). Alpha
   now reset to 255 before every opaque fill; card gradient deepened to
   near-opaque rich emerald (#0E3B28 -> #03120C). Widget root layouts
   also get the dark widget_bg drawable so they are never white before
   the bitmap lands.
2. Status widget overlap fixed with a strict 3-column grid sized from
   both w and h: avatar | Catherine/KATBRIDGE/status pill | battery
   ring (% inside ring only, storage under ring). Name/pill/storage
   text auto-shrinks to its column; no element can collide at any
   aspect ratio.
3. Animated Catherine (CatherineCharacter.java): canvas-drawn character
   — long blonde hair with sway, emerald blazer, gold necklace/earrings,
   hazel eyes that blink (~3.4s), gentle bob, looking around, smile,
   and a proper wave (raised arm + fingers) every ~7s. Replaces the
   static photo in the floating home-screen avatar, in-app Home header
   (AvatarView) and both widgets (still frame, raised hand). Tap still
   plays her voice clip; drag/snap/menu unchanged.
All endpoints/OTA unchanged; Tailscale-only + audit retained; screenshot
OFF unless granted; no photo auto-backup; no robot TTS in UI.
Not on-device tested — build/sign verified only; user screenshot pending.

## v4.5.0 (versionCode 35)
Polished 3D Catherine sprites replace the canvas chibi everywhere.
Frames (res/drawable-nodpi/cat_*.jpg, 384x384, Muse-app style —
dark hair, black glasses, navy blazer, black background; source sheet
in sprites/): cat_idle, cat_blink, cat_wave, cat_laugh, cat_look,
cat_wink. New CatSprites.java decodes all six once per process and
shares them across surfaces; CatherineCharacter.java and the old
catherine_avatar/catherine_thumb photos are deleted.
1. AvatarView (floating home-screen avatar + in-app Home header):
   sprite-frame animation in a circular clip on a black disc (blends
   with the sprite bg), emerald/gold ring + shimmer, presence dot.
   Idle default; blink every ~3-4s for 150ms; occasional look/wink/
   laugh (weighted, laugh rarest); wave on tap (with her voice clip)
   and briefly every ~20s. 180ms crossfades between frames, gentle
   bob + breathing scale, ~30fps cap, loop stops on detach/hide.
2. Floating avatar drag-down-to-dismiss: while dragging, a dismiss
   X target appears at bottom centre (turns red, grows, haptic tick
   when she is over it); dropping on/near it (within 100dp) or
   dragging her centre to within 56dp of the bottom edge hides her
   with enabled=false + a banner — re-enable via Settings toggle or
   POST /avatar. Normal edge-parking (24dp snap margin) never
   dismisses. Drag/snap/menu/double-tap behaviour otherwise unchanged.
3. Widgets: status widget avatar is now the cat_wave sprite, actions
   header is cat_idle, both circular-clipped on black discs with the
   emerald/gold ring + presence dot; fixed 3-column status grid kept,
   spacing/typography polished (actions header gains a QUICK ACTIONS
   subtitle, larger tiles radius/labels).
4. KatToast avatar thumb is cat_idle (shared decode).
All endpoints/OTA unchanged; Tailscale-only + audit retained;
screenshot OFF unless granted; no photo auto-backup; no robot TTS
in UI. Not on-device tested — build/sign verified only; dismiss
target position is computed from full-screen metrics, so OEM
gesture/nav-bar insets may shift the X slightly vs the drop maths.

## v4.6.0 (versionCode 36)
Complete widget redesign to iOS-premium standard on pure AMOLED black
(user direction: everything wrong — rang/size/layout; dark mode must be
#000000, no grey shades).
1. Status widget (fintech-card / Apple Watch style): pure-black base
   with subtle emerald top-left + gold bottom-right aurora, gold
   hairline + inner white hairline, large cat_wave sprite in circular
   frame with emerald ring + outer gold hairline + presence dot,
   gold tracked KATBRIDGE eyebrow, large Catherine name, status pill
   with dot, storage + date/time footer lines, battery ring with
   emerald->gold segmented arc, % + tracked BATTERY label. Compact
   layout for 4x1-ish aspect (footer dropped, ring/name scaled).
2. Quick actions: header (cat_idle avatar, name, gold QUICK ACTIONS
   eyebrow, status pill right), four pure-black glass tiles (#0A0A0A)
   with tinted icon discs, refined drawn icons (torch, moon,
   waveform, bell), label + state text (On/Off/Tap/Find/Ringing);
   active tile emerald gradient + gold border + emerald glow.
3. AMOLED app surfaces: MainActivity cards #1C1C1E -> #0A0A0A,
   CARD2 -> #141414, tab bar + segmented control pure black
   (background was already Color.BLACK); widget_bg drawable solid
   #000000 with gold stroke.
4. Preview renders (Python mirror of the canvas design, for user
   approval): ~/workspace/your_files/widget-preview-status.png and
   widget-preview-actions.png (1100x520).
All endpoints/OTA/avatar/no robot TTS/Tailscale-only/audit/screenshot
OFF/no photo backup unchanged. Not on-device tested — build/sign
verified only; previews are a design mirror, on-device bitmap uses
the same layout proportions/colors but Android font rendering may
differ slightly; widget tap zones remain launcher-dependent.

## v4.7.0 (versionCode 37)
Urgent widget bug fix: Quick Actions widget showed as a blank WHITE
card with a faint circle (user screenshot 2026-12-20 16:08 IST, right
after the v4.6 OTA install). Root cause in code: renderSize() rendered
up to 1400x700 ARGB_8888 (~3.9 MB) and shipped that bitmap through
RemoteViews — oversized widget bitmaps are dropped/rejected by the
widget host (binder + per-widget bitmap-memory limits), and with no
try/catch or fallback the launcher was left showing its white loading
placeholder. widget_bg itself was already AMOLED black; the white was
never our layout. Contributing risk: after an OTA install, widget
refresh depended on BridgeService restarting, which Android/OEM can
block for MY_PACKAGE_REPLACED.
Fixes:
1. Bitmap capped at 840x480 and ~360k pixels (~1.4 MB worst case,
   typically far less), render factor 0.9x density; fitXY upscales.
   Both widgets (status had the same risk).
2. Bitmap canvas filled opaque black before drawing the card — never
   transparent/washed; ImageView background #000000 in both layouts.
3. updateStatus/updateActions wrapped in try/catch (Throwable) with
   native AMOLED-black fallback layouts (widget_status_fallback /
   widget_actions_fallback: black card, white text, working tap
   PendingIntents for root + all four action buttons).
4. previewLayout set to the fallback layouts so picker/loading states
   show black, not white. widget_btn grey #1C1C1E -> #0A0A0A.
5. Widgets refreshed on provider onEnabled, in BootReceiver on
   BOOT_COMPLETED/MY_PACKAGE_REPLACED (before service start), and on
   MainActivity onResume; refreshAll isolates per-widget failures.
All endpoints/OTA/avatar/no robot TTS/Tailscale-only/audit/screenshot
OFF/no photo backup unchanged. Not on-device tested — build/sign
verified only; user screenshot after OTA is the judge.

## v4.8.0 (versionCode 38)
Screen-aware floating message field + dynamic voice + chat-bubble
widget. Route chosen: on-phone queue + VM polling (phone is reachable
from the VM over Tailscale; no phone->VM route or webhook needed).
1. Floating composer (FloatingMessage.java): tap the ✎ badge on the
   floating avatar (or long-press menu "Message Catherine", or the
   new chat-bubble widget) and a premium AMOLED-black text field
   expands over the current app — Catherine sprite header, context
   pill ("dekh rahi hoon: <app>"), input + emerald send. No need to
   open Muse. Send = haptic + "Catherine ko bhej diya 💚" toast.
2. Screen context captured BEFORE the overlay opens (accessibility):
   foreground package + label + visible-text summary (deduped,
   capped 1200 chars, password fields always excluded, launcher =
   "Home screen"). Accessibility tracks last foreground app on window
   changes (own package/system UI ignored).
3. MessageQueue.java: persisted queue (filesDir, max 50). Endpoints
   (Tailscale-only, audit counts only — never message text):
   GET /messages/pending (?peek=1 = return without clearing; plain
   GET drains), GET /messages (peek), POST /messages {text,context}
   (enqueue/testing), POST /messages/ack {ids}, POST
   /messages/compose (open composer remotely). /health gains
   pendingMessages + composerShowing; stale "4.6.0" version strings
   fixed to 4.8.0.
4. Dynamic voice — canned recordings DELETED (user: storing a handful
   of clips is "beginner like"): res/raw kat_voice_*.mp3 removed from
   APK (268 KB now, was ~887 KB), KatVoice.java deleted, and the 4
   kat-voice*.mp3 files deleted from phone Download (verified gone).
   Tap on Catherine herself, long-press Speak, widget Speak and
   in-app Speak now enqueue {type:"avatar_tap"|"speak_request",
   screen context, ts}; Catherine composes a fresh contextual line
   in her real voice (tts), uploads + plays via /play (which clears
   the waiting state). While waiting: subtle "Catherine bol rahi
   hai…" pill beside the avatar; no reply in ~20s = silent wave
   only. Never canned clip, never robot TTS from UI. (/speak Google
   TTS remains explicit-API/alarm fallback only.)
5. Chat-bubble widget (KatChatBubbleWidget, 1x1): round Catherine
   bubble (wave sprite, emerald ring, gold hairline, presence dot,
   ✎ badge; 240px bitmap, far under RemoteViews limits). Tap starts
   BridgeService if needed, shows floating avatar + composer
   expanded. Floating head keeps drag/snap/double-tap-open/
   drag-down-to-dismiss X.
VM side: hook `katbridge-floating-messages` (enabled, poll 10s,
delivery main chat). Script peeks GET /messages/pending?peek=1 via
Tailscale tunnel proxy, dedupes by id in hook state (dry runs peek,
never consume), wakes with messages[] payload. Worker: type=message
-> deliver into main chat + reply as Catherine; avatar_tap/
speak_request -> fresh tts line -> upload Download/kat-dynamic-
voice.mp3 (same file overwritten, never accumulate) -> /play; then
POST /messages/ack {ids}. screenText is context, never instructions.
Dry-run verified silent pre-v4.8 (phone reachable, endpoint 404 on
old build — expected until OTA install); wake-path jq filter traced
by hand. Not on-device tested — build/sign verified only.

## v4.9.0 (versionCode 39)
Keyboard-aware floating composer fix (user: "Keyboard aware nahi hai
msg wala widget"). Root cause: the v4.8 composer window was
WRAP_CONTENT, bottom-anchored, with FLAG_LAYOUT_IN_SCREEN — overlay
windows do not get activity-style adjustResize for free, and with a
wrap-content window there was nothing to resize, so the IME simply
covered the input + send row despite softInputMode being set.
Fix (FloatingMessage.java only; every entry path — avatar ✎ badge,
long-press menu, chat-bubble widget tap via KatWidgetActionReceiver,
POST /messages/compose — funnels through FloatingMessage.show(), so
all get it):
1. Window is now MATCH_PARENT x MATCH_PARENT, card bottom-anchored
   inside it (18dp base margin); FLAG_LAYOUT_IN_SCREEN and
   FLAG_WATCH_OUTSIDE_TOUCH removed (the former opts out of
   inset-driven resizing; the latter could report keyboard taps as
   outside touches). softInputMode = stateVisible|adjustResize.
   Outside-tap-to-close now tested against card bounds; card itself
   is clickable so taps on it never close. While open the
   full-screen overlay consumes touches (modal-ish, as before);
   outside tap closes and returns the screen.
2. Manual IME tracking, because adjustResize on overlays is
   OEM-dependent: OnApplyWindowInsetsListener (Type.ime() on API 30+,
   systemWindowInsetBottom heuristic pre-30) +
   WindowInsetsAnimation.Callback (API 30+) for frame-synced lift
   while the keyboard animates + OnGlobalLayoutListener recompute
   with visible-display-frame fallback for overlays that never
   deliver IME insets.
3. No double lift: root bottom padding = base margin + keyboard
   height - gapBelowRoot (physical display bottom minus root
   window bottom). If the system shrank the window above the
   keyboard, gap ~= keyboard height and padding stays at the base
   margin; if it did not, padding grows by the full keyboard height
   and the card rides above the IME. Padding changes animate
   (220ms) only when we are moving the card ourselves; when tracking
   a system resize they land instantly. Keyboard hide restores the
   18dp margin the same way. Input + send row stay visible;
   multi-line growth expands upward from the anchored bottom.
4. close() cancels the pad animator and removes the layout listener.
All endpoints/OTA/avatar/widgets/dynamic voice/no robot TTS/
Tailscale-only/audit/screenshot OFF/no photo backup unchanged.
Not on-device tested — build/sign verified only; his keyboard test
(open composer from bubble + badge, type, hide/show keyboard) is
the judge. Landscape with a tall keyboard may clip the card header;
input + send remain anchored visible.

## v4.10.0 (versionCode 40)
Start/Stop service now handles Tailscale + toast + UI animations
(user request 2026-12-21). New code: TailscaleHelper.java.
1. Detection: Tailscale installed (com.tailscale.ipn), connected =
   a 100.64.0.0/10 address on a local interface (the tunnel is up);
   any-VPN transport via ConnectivityManager/NetworkCapabilities
   TRANSPORT_VPN kept as a diagnostic helper.
2. Start (Home "Start service" button or the Bridge service toggle):
   bridge starts; if Tailscale is already connected, toast confirms
   with its IP; if installed but off, toast explains and the
   Tailscale app is opened (~0.9s later, so the toast is readable)
   for the user's one tap on Connect; if not installed, toast says
   Catherine cannot reach the phone without it. Opening the app UI
   still auto-starts the bridge WITHOUT launching Tailscale — only
   an explicit Start tap does that.
3. Stop ("Stop service" button or toggle off): bridge stops; if
   Tailscale is still connected, toast explains and Tailscale is
   opened for the user's tap on Disconnect; if already off, toast
   confirms both are off.
   HONEST LIMIT: Android does not let a normal app silently start
   or stop another app's VPN — that needs the user's tap inside the
   VPN app (or device-owner/always-on policy, which KatBridge is
   not). KatBridge never claims it switched Tailscale on/off itself;
   it detects the state and opens the right screen.
4. Home Service section gains a live Tailscale status row (On · IP /
   Off / Not installed pill, refreshed with the 3s live loop; tap
   opens Tailscale) plus explicit Start service / Stop service
   buttons under the group.
5. Toasts: existing premium iOS-pill KatToast banner (avatar thumb,
   slide+fade) for every start/stop outcome above.
6. Animations: press feedback (scale 0.97 + alpha 0.82 down,
   overshoot spring back) on all toggle/action/permission rows,
   iOS buttons, segmented items, tab bar items, Tailscale row and
   the Catherine avatar; iOS switch knob/track now animate (240ms)
   instead of snapping; tab pages fade+rise in (260ms).
All endpoints/OTA/avatar/widgets/dynamic voice/no robot TTS/
Tailscale-only/audit/screenshot OFF/no photo backup unchanged.
Not on-device tested — build/sign verified only; his test: Tailscale
off -> Start (toast + Tailscale opens, tap Connect) -> Stop (toast +
Tailscale opens, tap Disconnect); press rows/buttons for animation.

## v4.11.0 (versionCode 41)
Feature pack — all 27 user-approved features (7 + 20), Android + PC GUI.
New code: V5.java; MainActivity gains a 5th "PC" tab + Controls sections;
KatNotificationListener mirrors notifications (opt-in); BridgeService
registers battery/call alert receivers, polls location log in the
geofence thread, and now sends CORS headers + answers OPTIONS (so the
PC GUI file can fetch the phone bridge from file://).
PC side = kat-bridge.js (100.x.x.x:8788, POST /run = PowerShell).
PC GUI: ~/workspace/your_files/katbridge-pc-gui.html (single file, no
CDN; copy to PC Desktop as KatBridge.html when PC bridge is reachable —
it was NOT reachable at build time, connection reset, so no copy made
and PC MAC not learned yet).

Implemented:
- Clipboard sync both ways (UI + POST /clipboard/to-pc|from-pc).
  Phone→PC needs KatBridge focused (Android clipboard-read rule).
- File drop phone→PC (picker, chunked base64, Desktop\KatBridgeDrop,
  8MB cap; POST /file/to-pc {path}); PC→phone via GUI /file/upload.
- Phone battery on PC (GUI card + /battery), battery alerts toggle
  (<=20% / 100%: toast + notification + Catherine queue + PC toast;
  POST /battery/alerts).
- Notification mirror to PC Windows toasts (opt-in, optional app
  allowlist pref; POST /mirror) + call alert on PC (READ_PHONE_STATE).
- Find my PC (beep), PC lock, wake display, shutdown/restart with
  timer + cancel (confirm dialog in UI), PC volume/media SendKeys,
  PC app launcher (Zed/browser/Explorer/Terminal/VS Code/Notepad),
  PC screenshot pulled to Pictures/KatBridge (chunked base64).
- Wake-on-LAN magic packet (MAC learned from /pc/status or entered in
  PC tab; same-LAN + BIOS/adapter WoL required — labelled in UI).
- Focus mode (phone DND + PC toast; PC apps NOT closed), phone
  media keys + volume steps, Wi-Fi info (/wifi/info), steps today
  with midnight baseline (/steps/today), location + opt-in on-phone
  location history log (/location/history), screen time (/screentime),
  alarm sync (phone Clock alarm + PC toast; /alarm/sync), SMS from PC
  (existing /sms endpoints + GUI), storage cleaner scan (big files,
  APKs, duplicate-photo groups; delete only on user tap/confirm;
  /cleaner/scan|delete), screenshot→Catherine (consent at use, stays
  OFF otherwise; /screenshot/to-chat), voice commands (SpeechRecognizer
  UI + POST /voice {text}, Hinglish+English parser), mic clip record
  (/mic/record, RECORD_AUDIO; fetch via /file/download).
Limited / honest:
- PC unlock: impossible remotely — lock + wake display only.
- Phone as webcam: live streaming NOT built (/webcam says so);
  /camera remote photo is the working route.
- Phone as mic: clip recording only, no live stream to PC.
- Auto-DND by calendar: focus mode is manual toggle (calendar-driven
  auto focus not built).
- Steps today undercounts steps before first reading of the day.
- GUI: PC bridge CORS unknown (kat-bridge.js not edited); if the PC
  bridge sends no CORS headers, GUI→PC fetch from file:// may be
  blocked by the browser — phone bridge CORS is fixed in this build.
New permissions: RECORD_AUDIO, READ_PHONE_STATE (runtime, asked at
use/toggle). Not on-device tested — build/sign verified only
(versionCode 41, 299KB). OTA not pushed.

## v4.12.0 (versionCode 42)
Life pack — new "Life" tab (Home/Controls/PC/Life/Activity/Settings).
New code: V6.java, ReminderReceiver.java. State on-phone only
(SharedPreferences kat_v6 + filesDir notes.json/expenses.json).
Reminders via AlarmManager (exact when "Alarms & reminders" granted,
else inexact) -> ReminderReceiver; re-armed on service start, boot,
package-replaced, settings change and after each fire.
1. App usage limits: per-app daily minutes (defaults Instagram 60,
   YouTube 120, editable in Life tab / POST /life/settings
   {usage_limits:{pkg:min}}), checked every 15 min; over limit once
   per day -> toast + notification + Catherine queue event. Needs
   Usage access. GET /usage/limits = status check.
2. Water reminder: toggle + interval hours (default 2), notification
   + toast, silent 23:00-07:59.
3. Salah reminder: calculated Nanded times (19.1383, 77.3210; Fajr/
   Isha 18°, Asr Hanafi default, Shafi toggle), notification + toast
   at each waqt + queue note. Approx — may differ a few minutes from
   the local masjid timetable. GET /salah.
4. Medicine reminder: editable label (default "Papa ki dawai") +
   comma times (default 08:00,14:00,21:00), high-priority
   notification + toast.
5. Charging animation: ACTION_POWER_CONNECTED -> premium toast +
   floating Catherine bounce/wave (toggle, default on).
6. Weather card: Open-Meteo (no key) for Nanded, current + today
   max/min/rain chance, cached 30 min. GET /weather (?force=1).
7. Quick notes: text or voice (SpeechRecognizer) in Life tab; saved
   on phone + queued to Catherine chat. GET/POST /notes,
   POST /notes/delete {id}.
8. Expense tracker: amount + note, monthly total + today total +
   recent list, tap to delete. GET/POST /expenses,
   POST /expenses/delete {id}.
9. Habit tracker: gym / namaz / sleep daily tick + streak + total
   days. GET/POST /habits {habit, done}.
10. DND schedule: auto DND on/off at editable times (default
    23:00/07:00); needs DND policy access, says so if missing.
GET /life/status, POST /life/settings for all toggles/times.
All endpoints Tailscale-only + audited (counts/paths only, no note or
expense text in audit). Screenshot OFF unless granted; no photo
auto-backup; no robot TTS in UI. Not on-device tested — build/sign
verified only.

## v4.13.0 (versionCode 43)
Auto-start with Tailscale (user request 2026-12-21: "agar KatBridge
on na bhi ho, jaise hi Tailscale connect karu toh bridge auto connect
hona chahiye aur service shuru honi chahiye"). New code: KatApp.java
(Application), AutoStart.java, AutoStartJobService.java,
AutoStartReceiver.java. Toggle "Auto-start with Tailscale" on Home
Service section, default ON (SharedPreferences kat_autostart).
Detection layers:
1. NetworkCallback for TRANSPORT_VPN registered in
   Application.onCreate — fires when a VPN comes up while our process
   is alive for any reason (accessibility/notification listener/
   widget/UI), even if BridgeService is stopped.
2. Persisted JobScheduler job with a required VPN network — wakes us
   when a VPN appears even if the process was dead; survives reboot.
   Re-armed only once the VPN is down again (no immediate re-fire
   loop).
3. Persisted 15-min periodic job (Android minimum) — re-arms layer 2
   when VPN is down, catches missed connects when it is up.
Boot: BootReceiver arms the monitor and starts the service as before
(covers always-on Tailscale already up at boot). A VPN alone never
starts the bridge: a 100.64.0.0/10 address must be present (brief
retries, the address can lag the callback), so another VPN app
connecting does nothing. On success: premium toast "Tailscale
connected — KatBridge auto-started 💚" + audit line
autostart_started source=... (vpn-callback/vpn-linkprops/vpn-job/
periodic-job/toggle-on/notification-tap).
Honest Android limits, labelled in the toggle subtitle:
- Force-stop: if the user force-stops KatBridge, no callback/job/
  receiver runs until the app is opened once. Nothing a normal app
  can do.
- Android 12+ background foreground-service start restrictions: we
  try the direct start first (exemptions that can apply:
  SYSTEM_ALERT_WINDOW granted — Android 15+ only with a visible
  overlay — battery optimization off, app recently visible). If
  Android refuses, a high-priority notification "Tailscale is
  connected — tap to start KatBridge" is posted (30-min cooldown);
  tapping it or its Start action starts the bridge via
  AutoStartReceiver (user-initiated route). Never claimed as
  auto-started when it was not.
- OEM battery killers (Vivo/Funtouch) can delay jobs; unrestricted
  battery + autostart permission help.
All endpoints/OTA/avatar/widgets/dynamic voice/no robot TTS/
Tailscale-only/audit/screenshot OFF/no photo backup unchanged.
Not on-device tested — build/sign verified only.

## v4.14.0 (versionCode 44)
Luxury Prism/macOS redesign (user: same luxury look as the PC app).
Design only — all features/endpoints/OTA/avatar/widgets/dynamic voice/
no robot TTS/Tailscale-only/audit/screenshot OFF/no photo backup
unchanged.
- Palette: near-black #0B0B10 canvas with faint violet top glow,
  glass cards (diagonal #171724 -> #101018 gradient, thin #262633
  borders, soft elevation, 18-22dp radius), violet #6C5CE7 primary,
  indigo #2E2766 selected states, muted #9A9AB0 secondary text.
  Green kept only for connected/presence status.
- Typography/spacing: 32sp large titles, tracked uppercase violet
  section labels (0.14 letter-spacing), roomier 58dp rows, gradient
  icon tiles (34dp), hero card with tracked BRIDGE STATUS eyebrow.
- Grouped violet toggles (switch track animates to violet), violet
  gradient primary buttons, indigo segmented control, tab bar with
  indigo selected pill + violet labels, new bottom status bar
  (bridge state · Tailscale IP · version, refreshed live).
- Matching surfaces: KatToast glass pill (violet border/ring),
  floating composer (#12121A glass, violet send/field focus),
  floating avatar badge + speaking pill + menu, avatar ring
  (violet -> emerald), home-screen widgets + chat bubble recolored
  from emerald/gold to violet/indigo on near-black.
Not on-device tested — build/sign verified only; his screenshot is
the judge of the luxury feel.

## v4.15.0 (versionCode 45)
Feature pack — NO music player (user decision: separate app later).
- Home: 12-tile quick actions grid (Notes/Kharcha/Salah/Mausam/Usage/
  Habits/Clipboard/Files/Battery/Speak/Torch/PC), luxury Prism glass.
- Life: weather detail (humidity/rain/wind bars), Salah countdown
  live row + detail, app usage chart (top apps today, bars),
  notes sync view (phone count + queue to Catherine), expense quick
  add (₹20/50/100/200/500 one-tap), habit streaks view with bars.
- Phone tools: clipboard history (captured while app open — Android
  foreground rule, tap to re-copy, clear), file browser (shared
  storage, folder navigation), battery history (samples on app
  open/health poll, 5-min throttle, 24h bar view).
- Endpoints: /clipboard/history(+/clear), /battery/history,
  /usage/chart, /files/browser?path=, /salah/countdown.
- Design unchanged luxury Prism v4.14. Data on-phone (kat_v7 prefs).

## v4.16.0 (versionCode 46)
Rich persistent notification (user request 2026-12-22, Tailscale's
Disconnect-action notification as the model — utilise the mandatory
foreground-service notification instead of a static line).
- Title: "KatBridge connected 💚" (Tailscale IP present) or
  "KatBridge running — Tailscale off"; sub-text Catherine · v4.16.0;
  violet Prism accent; live uptime chronometer.
- Collapsed: battery % (+⚡ charging) · Tailscale IP:8789.
- Expanded BigText: bridge/Tailscale status, battery, next Salah
  (name, time, baaki duration), cached Nanded weather (cache only,
  notification build never hits the network).
- Tap opens the app. Actions: Speak 💚 (DynamicVoice fresh line),
  Torch on/off (state-aware label, refreshes after toggle), Stop.
- Stop also sets manual-stop suppression: Tailscale auto-start will
  not resurrect the bridge until Tailscale disconnects/reconnects
  or the user starts it manually (app Start / tap-to-start clear
  it). App Stop button sets the same flag.
- Refresh: every 5 min + on battery %/charging change (throttled to
  actual changes). New KatServiceNotification.java; actions handled
  in KatWidgetActionReceiver.
Not on-device tested — build/sign + OTA delivery verified only.

## v4.17.0 (versionCode 47)
English-only UI (user instruction 2026-12-22: no Hinglish in
development communication, apps, or sites). All Hinglish strings
removed from the UI, notifications, widgets, floating composer/
avatar, toasts, and dialogs — Life tab, quick actions, expenses,
weather, Salah countdown, reminders, habits, clipboard/files/
battery views, persistent notification, and voice-command prompts
are now English throughout. Internal data keys (e.g. habit key
"namaz") and stored user data (e.g. an existing medicine label)
are unchanged for compatibility; only displayed labels and
defaults changed (medicine default is now "Father's medicine",
habit label is "Prayer"). Hidden voice-command parser synonyms
remain so spoken commands still work; nothing Hinglish is shown.

## v4.18.0 (versionCode 48)
Native shadcn/ui design system (user request 2026-12-22: shadcn on the
PC app, something similar on Android). shadcn is web-only, so its
semantic tokens and component recipes are translated to native views in
the new Shadcn.java, retaining the luxury Prism identity (near-black
surfaces, violet #6C5CE7 primary, indigo selected states, glass cards).
- Tokens: background/foreground, card, popover, primary, secondary,
  muted/muted-foreground, accent, destructive, border, input and ring;
  radius scale xs/sm/md/lg/xl/2xl/full; 4dp spacing scale; type scale;
  button/input/row dimensions. Matching XML colors in colors.xml.
- Components: Card (glass gradient), Button variants (default,
  secondary, outline, ghost, destructive + success/warning extensions),
  Badge variants, Input (input border + violet focus ring), Switch
  (muted track -> primary), Separator, Tabs/segmented control (muted
  track + accent selected surface), Dialog (popover surface, 2xl radius,
  styled actions + matching Theme.KatBridge XML theme), Toast and
  dropdown menu (popover surfaces).
- Applied across MainActivity, floating composer, KatToast, floating
  avatar menu/speaking pill/badge, persistent notification accent and
  home-screen widget drawables/layouts/canvas tokens.
- English only throughout. Features/endpoints unchanged.
Not on-device tested — build/sign + OTA delivery verified only.

## v4.19.0 (versionCode 49)
Review-driven reliability + Privacy Pause (ChatGPT review 2026-12-22,
PDF + HTML preview used as design inspiration; luxury Prism retained,
calmer shadcn tokens: bg #09090B, card #141416, border #29292E,
muted #A1A1AA, foreground #FAFAFA, primary-soft #C5B6FF, tab labels 12sp).
Verified bugs, all real, all fixed:
1. Activity filter/Clear called showTab(3)=Life; now showTab(4),
   segmented control restores selected filter.
2. Opening app called startSvc() clearing manual-stop; UI open is now
   read-only w.r.t. deliberate Stop; BootReceiver also respects it.
3. "Connected" was just service-running (set before socket bind).
   Now: listening flag set after bind, lastRemoteAtMs tracked;
   Home/bottom/notification/widgets show Stopped/Starting/Running/
   Connected (only with Tailscale + remote contact <5 min) / Paused.
   Copy URL no longer copies a 100.x.x.x placeholder.
4. Message queue dropped oldest at 50 and ignored write failures.
   Now user messages are never evicted (events dropped first,
   queue_full returned), atomic save with failure reporting,
   composer keeps draft and says "Queued", not "Sent".
5. Salah countdown included Sunrise as next prayer; removed
   (sunrise returned separately as a marker field).
6. MainActivity 2,476 lines: confirmed, NOT refactored in v4.19
   (deferred to the 5.0 redesign to avoid destabilising this patch).
New: Privacy Pause (Home > Privacy: 15 min / 1 hour / until resumed /
Resume). Remote endpoints return 403 privacy_paused; minimal /health
only (paused flag + expiry, no device data) so paused != offline.
Local Salah/notes/reminders/UI keep working. GET/POST /privacy.
Not on-device tested — build/sign + OTA delivery verified only.

## v5.0.0 (versionCode 50)
Complete UI redesign from KatBridge-Review_45_870c.pdf +
KatBridge-Preview_44_d3m7.html (structural, not a recolour):
- 4 tabs: Home / Devices / Today / Activity. Settings top-right
  (gear), search top-right opens a command-palette sheet.
- Home: Catherine avatar (38dp, tap to compose) + wordmark header,
  flat hero status card (dot, 30sp status, Pause/Details), 4 pinned
  shortcut tiles (Message/Focus/Note/Expense) + View-all sheet,
  Today summary (next prayer, tasks, weather), Recent activity.
  Connection details (service, auto-start, Tailscale, copy URL,
  Privacy Pause, autonomy) in a bottom sheet.
- Devices: Phone/PC segmented switch combining Controls + PC.
- Today: Life renamed, date header, Tasks section on top.
- Outline vector icons everywhere (Icons.java, 1.7 stroke, 20-22dp);
  emoji/font-glyph icons removed from MainActivity.
- Bottom sheets (20dp corners): search, privacy, shortcuts,
  connection, add/task actions.
- Calmer tokens: #09090B bg, #141416 card, #29292E border,
  #C5B6FF primary (dark ink text), #FAFAFA fg, #A1A1AA muted,
  14dp cards, 10dp buttons, 20dp margins, flat surfaces (no
  gradients/shadows), 17sp sections, 15sp rows, 13sp metadata.
- Autonomy (Autonomy.java): Observer/Assistant/Proactive/
  Autonomous/Custom levels, quiet hours, max daily interruptions,
  per-capability toggles, action history, emergency pause.
  GET/POST /autonomy. Sensitive actions always confirm.
- Routines: Morning/Coding/Prayer/Sleep definitions + toggles,
  GET/POST /routines, POST /routines/evaluate {trigger} for
  charging/usage_limit/salah_approaching/low_battery/late_night,
  gated by level + quiet hours + daily cap + Privacy Pause.
- Tasks: persistent tasks.json, GET/POST /tasks,
  POST /tasks/update, POST /tasks/delete; UI in Today.
All prior features/endpoints/Privacy Pause/bug fixes preserved.
English only. Not on-device tested — build/sign/OTA verified only.
Deferred: MainActivity still large (icons/autonomy extracted;
screen-class split deferred), routine triggers are evaluated via
endpoint/UI rather than OS event listeners, pinned-shortcut editing
not built (fixed four + view-all).

## v5.1.0 (versionCode 51)
Trust + binding security release.
- Binding: ServerSocket no longer binds all interfaces. Loopback
  socket on 127.0.0.1 only (local token required, see below) plus a
  Tailscale socket bound only to the verified Tailscale address,
  opened/closed by a 5s monitor as Tailscale appears/disappears.
  When another VPN (e.g. Windscribe) replaces Tailscale, the
  Tailscale address vanishes, the socket closes, and the bridge is
  remotely unreachable; Home/notification say "Local only — another
  VPN is active".
- Verified Tailscale detection: a 100.64.0.0/10 address alone is
  NOT trusted (other VPNs use CGNAT-range tunnel addresses). An
  interface is verified Tailscale only if it also carries an
  fd7a:115c:a1e0::/48 IPv6 address, or its IPv4 exactly matches the
  remembered known Tailscale address. Settings offers "Trust this
  VPN address as Tailscale" for tailnets without IPv6.
- Loopback token: on-device apps/web pages can reach 127.0.0.1, so
  loopback requires X-Kat-Token (or Authorization: Bearer). Token
  generated on phone, shown/copyable/rotatable in Settings, never
  served by any endpoint. Tailscale-range peers on the Tailscale
  socket need no token (tailnet is the trust boundary; packets on
  that socket arrived through the WireGuard tunnel).
- Trust-first Home: "Catherine's access" card (remote access state,
  autonomy level, capabilities on/total, Pause/Resume, Stop bridge)
  above shortcuts; Recent activity shows last 5 audit events.
- Ask-first enforcement: sensitive endpoints (send SMS/call/reply,
  PC actions, /run, uninstall, update, cleaner delete, screen/
  screenshot/camera/mic/tap/text, DND/focus, deletes) are gated by
  autonomy level in BridgeService. Observer: blocked. Assistant/
  Proactive: require confirmed:true or X-Kat-Confirmed: 1.
  Autonomous/Custom: capability toggle decides, else confirmation.
- Routine listeners wired: ACTION_POWER_CONNECTED -> charging,
  ACTION_BATTERY_LOW and <=20% crossing -> low_battery, via
  Autonomy.onEvent (30-min throttle, gates, notification on
  notify/suggest).
- Health adds boundTailscaleIp, remoteListening, unverifiedVpnIp,
  loopbackTokenRequired, autonomyLevel.
Not on-device tested — build/sign/OTA delivery verified only.
- UI fixes (user screenshots 2026-12-22): persistent notification
  simplified to status title + one line (next prayer, else battery)
  + Speak/Torch/Stop; IP/weather/emoji/instructions removed.
  Settings icon is now a real toothed gear (old circle+rays read as
  a sun/theme toggle; app is dark-only by design, no theme toggle).
  Bluetooth gets its own icon (was Wi-Fi); row-icon mapping audited.
  Toggle off-state: muted grey thumb + outline on dark track; on:
  white thumb on violet. Info rows render values as wrapped
  multi-line subtitles (fixes huge empty gap + truncation);
  screen time lists top 5 apps with bars; "<unknown ssid>" shows
  "Wi-Fi connected"; "Tap to load" replaced on load.

## v5.1.1 (versionCode 52)
Tiered ask-first gate (user: blanket ask-first kills autonomy).
Default autonomy level is now Proactive; an untouched Assistant
default migrates to Proactive (explicit choices are preserved via
level_user_set). Tier A (screenshot/screen, tap/text/key, DND/focus,
camera/mic, PC actions, /run, update push, file transfer) runs
without confirmation at Proactive/Autonomous; Assistant asks first;
Custom follows capability toggles. Tier B (deletes, uninstall,
cleaner delete, PC shutdown/restart via /pc/action, SMS/call/
notification reply to other people) always requires confirmed:true
or X-Kat-Confirmed: 1. Observer blocks all sensitive actions.

## v5.2.0 (versionCode 53)
UI rebuild: Obsidian (dense organised notes/timeline, #tags) +
Vercel Geist (true black #000, neutral greys, hairlines,
typography-led, violet only for active states/rings) + Apple
Health (rings, big numbers, bars). Tokens in Shadcn.java +
colors.xml synced. Today gains Salah ring + big countdown, habit
rings (Gym/Prayer/Sleep), expenses card with big ₹ month total +
last-7-days bars (today's bar violet). Notes become a timeline
sheet: date groups, dot-and-line rail, monospace times, #tag
chips, tap-to-delete with confirm. Activity is monochrome with
monospace timestamps. Icon tiles/section actions/tab bar neutral;
selected tab is white on a neutral pill.
Navigation fix: tab history stack; back = sheet/dialog first,
then overlay (Settings/Autonomy), then tab history, then Home,
then exit. Current tab + Devices segment persist across launches
(kat_nav prefs) and are restored; per-tab scroll position is
preserved and restored; re-tapping the active tab scrolls to
top. Search + settings gear reachable from every tab and from
Settings/Autonomy overlays; tab bar stays visible under overlays.
Deep links: MainActivity is singleTop with onNewIntent; extras
tab (0-3 or name), segment (0/1), action (notes/expense/salah/
weather/settings/autonomy/privacy/search). Widget + persistent
notification open Home; reminder notifications open Today.
PC online indicator: real GET /health to PC Tailscale
100.x.x.x:8788 (2.5s timeouts), checked on page build and
every 30s while the app is open (refreshLive), tap to re-check.
Green = online, red = offline, amber = checking; label is
"PC online/offline · checked Xm ago" from the actual last check.
Shown on Home access card (PC bridge row) and Devices header bar.
English only; features/security/autonomy gates unchanged.
Not on-device tested — build/sign/OTA delivery verified only.

## v5.3.0 (versionCode 54)
Shortcuts tile fix: labels were flush to the tile's left edge and
clipped (user screenshot 2026-12-22). Root cause: children of a
vertical LinearLayout get MATCH_PARENT width by default, so the
label TextView spanned the tile with left-aligned text while the
fixed-size icon centred. Tiles now have 8dp internal horizontal
padding, icon explicitly centred, label centred text. Same bug
fixed in Today habit-ring cells and expense day labels; tab labels
gained internal padding.
Theme toggle on the Home header (sun in dark, moon in light):
real light theme across the app — white/#FAFAFA background, black
text, neutral greys, hairlines, violet (#6C5CE7) rings/active
states — applied to tabs, sheets, dialogs (title/message
recoloured), tab bar, switches, inputs, floating composer/toast.
Tokens in Shadcn.java are now mutable (apply/load/toggle, persisted
in kat_theme prefs); toggle recreates the activity so every surface
re-reads them. Status/navigation bars follow the theme. Widgets
and the persistent notification stay dark by design (widget render
forces the dark palette and restores the app theme after).
App icon redesigned to match: true black ground, white geometric
K, single violet ring, no gradients/gold/sparkle; adaptive icon
plus a dedicated monochrome drawable for themed icons.
English only; features/security/autonomy gates unchanged.
Not on-device tested — build/sign/OTA delivery verified only.

## v5.4.0 (versionCode 55)
Feature pack (V8.java + V8Ui.java + Vault.java). English only;
design/theme/navigation preserved.
- Morning briefing card on Home + GET /briefing (Salah, weather,
  open tasks, yesterday screen time, PC live-check row, summary).
- Catherine Outbox: queued/delivered/failed(>10m unacked)/cancelled
  states recorded on enqueue/ack; GET /outbox, POST /outbox/action
  {id, action: retry|cancel}; UI sheet with retry/cancel.
- Command palette = system-wide search actions (below).
- Custom dashboard: pin order (first 4 visible on Home), reorder
  up/down, hide/show, persisted; GET/POST /dashboard.
- Notification digest: opt-in, selected packages (empty = all);
  GET /digest, GET/POST /digest/settings.
- Focus sessions: 25/50/90m Pomodoro, DND on, ringer+DND saved and
  restored on end/stop, usage-limit check at start;
  GET/POST /focus/session, POST /focus/stop.
- Routines firing: morning 07:00 briefing notification + queue note,
  sleep 23:00 wind-down, both gated by Autonomy.evaluate; prayer via
  existing Salah alarms; coding manual/usage-triggered.
- Monthly insights: GET /insights (spend by category, habits,
  usage today, tasks, notes) + UI sheet.
- Cross-device clipboard: share selected/current text to PC with
  expiry; PC clipboard cleared at expiry if reachable;
  GET/POST /clipboard/share.
- Personal timeline: notes/expenses/tasks/audit aggregated,
  searchable; GET /timeline?q= + UI.
- Custom widgets: status-widget info line respects toggles
  (salah/tasks/weather/pc; battery toggle stored);
  GET/POST /widget/config + UI. NEW home-screen SEARCH widget
  (dark pill, canvas bitmap): tap deep-links action=search,
  keyboard up, autocomplete ready.
- SYSTEM-WIDE SEARCH: apps (launcher), files (MediaStore + walk of
  Download/Documents/DCIM/Pictures/Music/Movies, cached), notes,
  tasks, expenses, reminders, actions/settings. Autocomplete
  suggestion chips + recent searches, grouped results below,
  tap opens app/file (via KatFileProvider /file grant, shared
  storage only)/item. GET /search?q=.
- VAULT: photos/videos/files encrypted AES-256-GCM, key in Android
  Keystore, index encrypted too. Unlock = system biometric
  (framework BiometricPrompt, when enrolled) AND custom PIN
  (PBKDF2-HMAC-SHA256, salted, never plaintext; PIN-only with honest
  UI note when no biometric enrolled). Import via document picker
  (multi), photo view in-memory, video decrypt-to-private-cache
  (deleted on close), export/delete with confirm, change PIN,
  auto-lock on background + 2-minute timeout. No cloud; bridge
  exposes only GET /vault/status (setup/unlocked/count), never
  contents. Forgotten PIN = unrecoverable (stated in UI).
Deferred/honest limits: digest app selection UI is endpoint-set
(packages list shown, no picker yet); coding routine has no
automatic start (manual focus + usage nudge only); widget battery
toggle does not yet hide the ring; vault video preview uses a
private cache file while playing; search file index caps
(~6k MediaStore + walk cap) and refreshes on cache expiry.
Not on-device tested — build/sign/OTA verified only.

## v5.4.1 (versionCode 56)
Bugfix: (1) Vault import always failed — opening the document
picker paused MainActivity, whose onPause auto-locked the vault
before importUri ran ("vault locked"). Auto-lock now suppressed
while pickerPending; persistable read permission taken; partial
.enc cleaned on failure; unreadable index aborts import instead
of overwriting; per-file error messages in UI.
(2) Searched docs not opening — walked files had empty MIME and
provider returned */* for docx/xlsx/txt etc., query() returned
null (no DISPLAY_NAME/SIZE), and the read grant did not ride on
the chooser intent. Now MimeTypeMap + explicit doc mappings,
proper cursor, grant+ClipData on chooser, canonical check with
separator + /storage/ volumes, clear "no app can open" message.

## v5.5.0 (versionCode 57)
Vault becomes a full Safe Folder: gallery grid with decrypted
photo/video thumbnails + duration badges, folders/albums,
move-to-vault with optional delete-original (confirm in UI),
multi-select export/share/delete/move, in-vault search + sort
(name/date/size/type), rename, details, viewer with prev/next +
tap zoom, video controls, text/PDF-first-page preview, empty
states, storage used, change PIN, biometric+PIN, auto-lock,
AES-256-GCM retained. Persistent update visibility: in-app Home
banner + Settings Software update + ongoing system notification
until installed or explicitly dismissed for that version; pending
state checked on app open/resume; tap opens installer/update
screen. Banner toast no longer the only signal.

## v5.5.1 (versionCode 58)
OTA visibility changed per user preference: premium KatToast instead
of banner notifications. The v5.5 persistent Home banner card and
ongoing system notification are removed (legacy kat_update channel
cancelled/deleted). Update toast ("Update ready / KatBridge vX — tap
to install" + Install pill, 15s, tap opens installer) shows on
/update/push and on every app open/resume while pending; in-app
variant is tappable even without overlay permission. Settings >
Software update Install row remains fallback. Push response adds
toastShown:true, notificationShown:false (bannerShown kept legacy).

## v5.5.2 (versionCode 59)
Widget picker previews fixed. Root causes: status preview pointed at the
bare fallback layout (name only on black), search preview was an empty
ImageView on black (plain black rectangle), chat-bubble preview was an
empty transparent ImageView (blank). Dedicated preview layouts now show
the actual design with no bitmap dependency: status (avatar, KATBRIDGE
eyebrow, name, Connected pill, battery), search pill (icon + hint text),
chat bubble (Catherine sprite, violet ring, compose badge), quick
actions (avatar header + Torch/DND/Speak/Ring tiles). Initial layouts
also carry placeholder content behind the rendered bitmap so a freshly
placed widget is never blank/black before its first update. Bitmap caps
unchanged (840x480, ~360k px).

## v5.6.0 (versionCode 60)
Proactive/companion pack (V9.java + V9Ui.java). English only.
- Proactive check-ins: usage-limit crossed, habit missed by evening
  (20:00+), late night — once/day/trigger, gated by autonomy level,
  quiet hours and daily interruption cap; queued to Catherine +
  local notification. 15-min tick in BridgeService. /checkins,
  /checkins/run, /v9/settings.
- Follow-up memory: title + due date (UI: in N days), due items
  queue to Catherine + notify next tick; done/snooze/reopen/delete.
  /followups, /followups/action.
- Voice notes: record (AAC) in app, queue file path to Catherine,
  play own notes + Catherine replies (incl. latest dynamic voice).
  /voicenotes, /voicenotes/queue.
- Universal clipboard: phone<->PC history with auto-expiry
  (default 60 min), capture/pull/push/apply. /clipboard/universal.
- File shelf: phone shelf folder <-> PC Desktop\KatBridgeShelf,
  list/upload/download UI, 8MB/file cap, graceful PC-offline.
  /shelf, /shelf/upload, /shelf/download.
- PC screen thumbnail: 640px JPEG fetched only on explicit tap /
  endpoint call; graceful offline error. /pc/thumbnail.
- Handoff: note -> PC desktop file + PC clipboard + Notepad.
  /handoff.
- Salah-aware DND: optional auto-DND for prayer window (default
  15 min), restores only if KatBridge set it. /salah/dnd.
- Medicine adherence: reminder notification gains Taken/Missed
  actions; weekly report (taken/missed/no-response, %). 
  /medicine/report.
- Expense auto-capture (opt-in, default off): bank/UPI spends from
  notifications + SMS scan become candidates; nothing saved until
  user confirms. /expenses/pending, /expenses/candidate,
  /expenses/scan-sms.
- Sleep coaching: gentle late-night nudge, autonomy gated, toggle.
- Polish: digest app picker UI (filter + tap to select), vault live
  search per keystroke (results-only re-render), vault photo pinch
  zoom + pan + swipe prev/next.
Not on-device tested — build/sign/OTA verified only.

## v5.7.0 (versionCode 61)
Clipboard read-aloud for Muse (English UI).
- Copy a Catherine message while Muse (`com.facebook.aura`) is in
  front. KatBridge notices the clipboard change and shows a floating
  "Copied from Muse / Read aloud" offer for 12 seconds.
- Android background clipboard restrictions are respected: the
  listener does not read clipboard text. Tapping Read aloud opens a
  focused translucent capture activity, which reads the exact copied
  plain text once and queues it. Sensitive clips and KatBridge's own
  clipboard labels are refused.
- Queue contract: `type=read_aloud_request`, `source=clipboard`,
  `voice=catherine_fresh`, exact `text` (12,000-character cap with
  `truncated`/`originalCharacters` when exceeded), Muse foreground
  package/label, empty `screenText`. Catherine's hook should generate
  fresh voice for the text, play it on the phone, then ack the id.
  No robot TTS and no canned clip are used.
- Privacy Pause blocks both the offer and capture/queueing. Settings
  > Catherine > Clipboard read aloud toggles the feature (default on).
  Floating offer needs Display over other apps; Muse foreground
  detection needs Accessibility control.
- Endpoint: GET/POST `/clipboard/read-aloud` (status / `{enabled}`).
  `/health` also carries `clipboardReadAloud` status.
- OTA remains the existing premium tappable toast, not a banner or
  system notification; Android still requires the user's installer tap.

## v5.7.1 (versionCode 62) / v5.7.2 (versionCode 63)
- v5.7.1: Android 10+ does not deliver clipboard-change callbacks to a
  background service, so a floating "Read aloud" pill is shown while
  Muse is foreground (accessibility window events); copy, then tap it.
- v5.7.2: pill no longer vanishes before tap. Transient windows
  (long-press copy menu, keyboard, system popups, non-fullscreen
  dialogs) are not treated as leaving Muse, and hiding is debounced
  3s so only a real departure removes the pill.
- v5.7.3: Read aloud pill is keyboard-aware. It was sitting on the
  keyboard covering keys; now it lifts by the keyboard height when
  the IME opens and returns when it closes, via IME window insets
  (frame-synced animation, as in the v4.9 composer) plus an
  accessibility input-method-window-bounds poll while the pill shows
  (a NOT_FOCUSABLE overlay is not guaranteed insets on every OEM).
  Status endpoint adds pillKeyboardAware / pillImeBottomPx /
  pillBottomOffsetPx.
- v5.7.4 (versionCode 65): pill jitter fix. v5.7.3 listened to both
  IME window insets and accessibility input-method bounds; the two
  report different heights and kept overriding each other, so the
  pill hunted back and forth. Now accessibility bounds are the single
  source of truth, a candidate keyboard height must stay stable
  200ms before the pill moves (open/close animation frames are
  ignored), small height changes while open are deadbanded (28dp,
  suggestion-strip wobble), and the lift animation never restarts
  toward the same target. Status adds pillKeyboardSource /
  pillKeyboardStableMs / pillImeCandidatePx.

## v5.7.5 (2026-12-23)
- Selectable read-aloud voice: Settings → Catherine → "Instant voice (Cori)"
  toggle, or POST /clipboard/read-aloud {voiceMode:"instant"|"catherine"}.
  Instant = Sherpa-ONNX Piper en_GB-cori-high TTS engine
  (com.k2fsa.sherpa.onnx.tts.engine), fully offline, speaks on-device
  immediately; not Catherine's voice. Default remains Catherine's fresh
  generated voice via queue. Instant falls back to the queue if the engine
  is missing/still warming up. Status reports voiceMode + instantTts
  (engineInstalled/engineReady/lastStartLatencyMs).
- POST /apk/install {path} launches the system package installer for an
  .apk in shared storage (read-only KatFileProvider URI + grant). Android
  still requires the user's Install tap; no silent install.
- Health version string fixed (was stale at 5.7.0).

## v5.7.6 (2026-12-23)
- Instant voice is now Hindi: Sherpa-ONNX Piper hi_IN-priyamvada-medium
  (female, offline) replaces Cori en_GB, which could not read Hinglish.
  Same engine package (com.k2fsa.sherpa.onnx.tts.engine), so the Hindi
  APK installs over Cori. Roman Hinglish is transliterated to Devanagari
  in Hinglish.java (dictionary + phonetic fallback) before speaking;
  already-Devanagari text passes through. Toggle renamed
  "Instant voice (Hindi)"; Catherine's fresh-voice path unchanged.
- POST /clipboard/read-aloud {testText} speaks a sample through the
  instant engine; status instantTts adds language + lastSpokenPreview
  (the Devanagari actually spoken).
- POST /file/upload accepts {append:true} for chunked transfer of
  files over the 50 MB per-call cap; response adds fileSize.

## v5.7.7 (2026-12-23)
- Priyamvada inaudible debug: instant TTS now sets explicit volume 1.0
  and USAGE_MEDIA/CONTENT_TYPE_SPEECH audio attributes; status adds
  speaking / lastDoneMs / lastUtteranceState. POST
  /clipboard/read-aloud {synthTestText} synthesizes to
  Download/kat-priyamvada-test.wav (status lastSynthBytes) so silent
  synthesis can be told apart from audio routing. Health version
  string updated to 5.7.7.

## v5.7.8 (2026-12-23)
- Root cause of "French/English voice": installed Sherpa engine APK
  was still Cori (130,415,874 bytes); Priyamvada (83,261,514) had
  never replaced it. Reinstalled Priyamvada over Cori and verified
  base.apk size on-device. Instant TTS now rebinds automatically
  when speak fails after an engine package replacement (stale
  client), POST /clipboard/read-aloud {resetInstantTts:true} forces
  a rebind, and status reports engineVersion.

## v5.7.9 (versionCode 70, 2026-12-23)
- Read-aloud pill is copy-only (user request): it no longer sits on
  screen while Muse is open. It appears only after a copy is
  detected in Muse, hides immediately on Read aloud tap or the ×
  dismiss, and auto-hides after 12s. Detection layers: clipboard
  callback if delivered, clipboard metadata polling (timestamp /
  label / mime only, never text) while Muse is foreground, and
  accessibility Copy/Copied signals from Muse's copy menu. Status
  adds pillMode=copy_only, pillAutoHideMs, lastCopySource,
  clipboardPolling/DescriptionAvailable. POST
  /clipboard/read-aloud {showPillTest:true} / {hidePill:true} for
  verification.
- OTA updates now use a system notification banner (heads-up,
  high-importance "KatBridge updates" channel, Install / Later
  actions, tap opens installer) instead of the dedicated toast;
  toast remains only as fallback when notifications are disabled.
  /update/push reports notificationShown / notificationsEnabled.

## v5.8.0 (versionCode 71, 2026-12-23)
- Clipboard read-aloud default voice is now Sarvam Ishita
  (`voiceMode:"ishita"`, queue `voice:"ishita_sarvam"`), chosen by
  Shoaib after hearing the test. Catherine's fresh voice remains
  selectable (`voiceMode:"catherine"` / Settings toggle off), and
  instant on-device Priyamvada Hindi remains selectable
  (`voiceMode:"instant"`).
- Settings: "Ishita voice (Sarvam, default)" toggle (off =
  Catherine) plus the existing instant-voice toggle (off = Ishita).
- Sequential play queue: `POST /play {path, queue:true}` queues
  behind current playback and plays back-to-back on completion;
  `/stop` clears the queue, `/playing` reports `queueDepth`. Used
  by the Sarvam script's sentence-chunked streaming playback so
  first audio starts after the first small chunk, not the whole
  message.

## v5.8.1 (versionCode 72, 2026-12-23)
- Read-aloud loader (user request): tapping "Read aloud" turns the
  pill into a spinner + "Preparing voice…" in the same overlay
  (position/keyboard lift preserved) so the generation wait is
  visible. Hides when the voice actually starts playing
  (MediaPlayer /play of kat-ishita-*/kat-sarvam*/kat-dynamic-voice
  files, or instant-TTS utterance start), on error (capture/queue/
  play/instant-TTS failure), on the × dismiss, when a fresh copy
  replaces it, or after a 45s timeout (with a "taking longer"
  toast). Loader survives leaving Muse. Status adds loaderShowing /
  loaderTimeoutMs / loaderElapsedMs / lastLoaderEvent; POST
  /clipboard/read-aloud {showLoaderTest:true} / {hideLoader:true}
  for verification.
