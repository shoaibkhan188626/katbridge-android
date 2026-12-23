package com.kat.bridge;
import android.app.Dialog;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.media.MediaPlayer;
import android.media.MediaRecorder;
import android.net.Uri;
import android.util.Base64;
import android.view.View;
import android.widget.*;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.util.*;

// v5.6 UI sheets. Uses MainActivity primitives; English only.
public class V9Ui {
    static final int REQ_SHELF_PICK = 71;
    static MediaRecorder recorder;
    static File recordingFile;
    static MediaPlayer player;

    static LinearLayout body(MainActivity a) { return V8Ui.body(a); }
    static void note(MainActivity a, LinearLayout p, String t) {
        V8Ui.note(a, p, t);
    }
    static EditText input(MainActivity a, LinearLayout p, String hint) {
        EditText e = a.dialogInput(null, hint);
        LinearLayout.LayoutParams lp =
            (LinearLayout.LayoutParams) e.getLayoutParams();
        lp.leftMargin = 0; lp.rightMargin = 0;
        p.addView(e);
        return e;
    }

    // ---------- check-ins + settings ----------
    static void showCheckins(MainActivity a) {
        LinearLayout body = body(a);
        final Dialog[] dlg = new Dialog[1];
        try {
            JSONObject s = V9.settings(a, null);
            note(a, body, "Catherine checks in on her own — usage limits, "
                + "missed habits, late nights — inside your autonomy level ("
                + s.optString("autonomyLevel") + "), quiet hours and daily "
                + "interruption cap. Every check-in is queued to Catherine "
                + "and shown as a notification.");
            a.toggleRow(body, "bell", MainActivity.VIOLET, "Proactive check-ins",
                "Usage, habits and late-night nudges",
                () -> V9.settings(a, null).optBoolean("checkins_on"),
                on -> a.bg(() -> V9.settings(a,
                    new JSONObject().put("checkins_on", on))), false);
            a.toggleRow(body, "moon", MainActivity.VIOLET, "Sleep coaching",
                "Gentle late-night wind-down nudge",
                () -> V9.settings(a, null).optBoolean("sleep_coach_on"),
                on -> a.bg(() -> V9.settings(a,
                    new JSONObject().put("sleep_coach_on", on))), false);
            a.toggleRow(body, "salah", MainActivity.VIOLET, "Salah-aware DND",
                "Silence during prayer window, restore after",
                () -> V9.settings(a, null).optBoolean("salah_dnd_on"),
                on -> a.bg(() -> V9.settings(a,
                    new JSONObject().put("salah_dnd_on", on))), false);
            a.toggleRow(body, "wallet", MainActivity.VIOLET,
                "Expense auto-capture",
                "Detect bank spends, confirm before saving (opt-in)",
                () -> V9.settings(a, null).optBoolean("expense_capture_on"),
                on -> a.bg(() -> V9.settings(a,
                    new JSONObject().put("expense_capture_on", on))), true);
            a.iosButton(body, "Run check-in evaluation now",
                MainActivity.VIOLET, Color.WHITE, () -> a.bg(() -> {
                    JSONObject r = V9.periodicCheck(a);
                    a.ui.post(() -> a.toast("Fired: "
                        + r.optJSONArray("fired")));
                    return r;
                }));
            JSONObject st = V9.checkinsStatus(a);
            JSONArray recent = st.optJSONArray("recentCheckins");
            if (recent != null && recent.length() > 0) {
                note(a, body, "Recent check-ins");
                for (int i = 0; i < recent.length(); i++) {
                    JSONObject e = recent.optJSONObject(i);
                    a.row(body, "activity", MainActivity.BLUE,
                        e.optString("action"),
                        e.optString("outcome") + " · "
                            + V8Ui.fmtTs(e.optLong("at")),
                        i == recent.length() - 1);
                }
            }
        } catch (Exception e) { note(a, body, e.getMessage()); }
        dlg[0] = a.bottomSheet("Proactive check-ins", body);
    }

    // ---------- follow-ups ----------
    static void showFollowups(MainActivity a) {
        LinearLayout body = body(a);
        final Dialog[] dlg = new Dialog[1];
        Runnable rebuild = () -> {
            if (dlg[0] != null) dlg[0].dismiss();
            showFollowups(a);
        };
        try {
            note(a, body, "Tell Catherine what to follow up on. She will "
                + "ask you about it on the due date — queued to chat and "
                + "as a notification.");
            EditText title = input(a, body, "Follow up on… (e.g. interview)");
            EditText days = input(a, body, "In how many days? (1 = tomorrow)");
            days.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
            a.iosButton(body, "Add follow-up", MainActivity.VIOLET,
                Color.WHITE, () -> a.bg(() -> {
                    int d = 1;
                    try {
                        d = Integer.parseInt(days.getText().toString().trim());
                    } catch (Exception ignored) {}
                    JSONObject r = V9.addFollowup(a, new JSONObject()
                        .put("title", title.getText().toString())
                        .put("inDays", d));
                    a.ui.post(() -> {
                        a.toast(r.optBoolean("ok")
                            ? "Follow-up saved" : r.optString("error"));
                        rebuild.run();
                    });
                    return r;
                }));
            JSONArray list = V9.followups(a).optJSONArray("followups");
            if (list != null) for (int i = 0; i < list.length(); i++) {
                JSONObject f = list.optJSONObject(i);
                String state = f.optBoolean("done") ? "done"
                    : f.optBoolean("reminded") ? "asked"
                    : "due " + V8Ui.fmtTs(f.optLong("dueMs"));
                LinearLayout r = a.row(body, "bell", MainActivity.BLUE,
                    f.optString("title"), state, i == list.length() - 1);
                String id = f.optString("id");
                r.setOnClickListener(v -> {
                    LinearLayout b2 = body(a);
                    final Dialog[] d2 = new Dialog[1];
                    for (String[] act : new String[][]{
                            {"done", "Mark done"}, {"snooze", "Snooze 1 day"},
                            {"reopen", "Reopen"}, {"delete", "Delete"}}) {
                        final String action = act[0];
                        a.iosButton(b2, act[1],
                            action.equals("delete") ? MainActivity.CARD
                                : MainActivity.VIOLET,
                            action.equals("delete") ? MainActivity.RED
                                : Color.WHITE,
                            () -> a.bg(() -> {
                                JSONObject rr = V9.followupAction(a,
                                    new JSONObject().put("id", id)
                                        .put("action", action));
                                a.ui.post(() -> {
                                    if (d2[0] != null) d2[0].dismiss();
                                    rebuild.run();
                                });
                                return rr;
                            }));
                    }
                    d2[0] = a.bottomSheet(f.optString("title"), b2);
                });
            }
        } catch (Exception e) { note(a, body, e.getMessage()); }
        dlg[0] = a.bottomSheet("Follow-ups", body);
    }

    // ---------- voice notes ----------
    static void showVoiceNotes(MainActivity a) {
        LinearLayout body = body(a);
        final Dialog[] dlg = new Dialog[1];
        Runnable rebuild = () -> {
            if (dlg[0] != null) dlg[0].dismiss();
            showVoiceNotes(a);
        };
        note(a, body, "Record a voice note for Catherine, or play her "
            + "voice replies. Recordings stay on this phone; sending "
            + "queues the file path to Catherine in chat.");
        boolean recording = recorder != null;
        a.iosButton(body, recording ? "Stop recording and send"
                : "Record voice note",
            MainActivity.VIOLET, Color.WHITE, () -> {
            try {
                if (recorder == null) {
                    if (!a.granted(android.Manifest.permission.RECORD_AUDIO)) {
                        a.requestPermissions(new String[]{
                            android.Manifest.permission.RECORD_AUDIO}, 72);
                        a.toast("Allow microphone, then tap record again");
                        return;
                    }
                    recordingFile = new File(V9.voiceDir(a),
                        "you-" + System.currentTimeMillis() + ".m4a");
                    recorder = new MediaRecorder();
                    recorder.setAudioSource(MediaRecorder.AudioSource.MIC);
                    recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
                    recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
                    recorder.setOutputFile(recordingFile.getAbsolutePath());
                    recorder.prepare();
                    recorder.start();
                    a.toast("Recording… tap again to stop and send");
                    rebuild.run();
                } else {
                    recorder.stop();
                    recorder.release();
                    recorder = null;
                    String name = recordingFile.getName();
                    a.bg(() -> {
                        JSONObject r = V9.voiceNoteQueue(a,
                            new JSONObject().put("name", name));
                        a.ui.post(() -> {
                            a.toast("Voice note sent to Catherine");
                            rebuild.run();
                        });
                        return r;
                    });
                }
            } catch (Exception e) {
                recorder = null;
                a.toast("Recording failed: " + e.getMessage());
            }
        });
        try {
            JSONArray list = V9.voiceNotes(a).optJSONArray("voiceNotes");
            if (list != null) for (int i = 0; i < list.length(); i++) {
                JSONObject n = list.optJSONObject(i);
                String name = n.optString("name");
                String path = n.optString("path");
                LinearLayout r = a.row(body, "sound", MainActivity.BLUE,
                    ("catherine".equals(n.optString("from"))
                        ? "Catherine · " : "You · ") + name,
                    V8Ui.fmtTs(n.optLong("ts")) + " · "
                        + Math.max(1, n.optLong("bytes") / 1024) + " KB"
                        + " · tap to play",
                    i == list.length() - 1);
                r.setOnClickListener(v -> {
                    try {
                        if (player != null) { player.release(); player = null; }
                        player = new MediaPlayer();
                        player.setDataSource(path);
                        player.prepare();
                        player.start();
                        a.toast("Playing…");
                    } catch (Exception e) {
                        a.toast("Play failed: " + e.getMessage());
                    }
                });
                r.setOnLongClickListener(v -> {
                    a.bg(() -> {
                        JSONObject rr = V9.voiceNoteDelete(a,
                            new JSONObject().put("name", name));
                        a.ui.post(rebuild);
                        return rr;
                    });
                    return true;
                });
            }
            note(a, body, "Long-press a note to delete it.");
        } catch (Exception e) { note(a, body, e.getMessage()); }
        dlg[0] = a.bottomSheet("Voice notes", body);
    }

    // ---------- universal clipboard ----------
    static void showUniversalClipboard(MainActivity a) {
        LinearLayout body = body(a);
        final Dialog[] dlg = new Dialog[1];
        Runnable rebuild = () -> {
            if (dlg[0] != null) dlg[0].dismiss();
            showUniversalClipboard(a);
        };
        note(a, body, "One clipboard history for phone and PC. Entries "
            + "expire automatically. PC actions need the PC online.");
        a.iosButton(body, "Capture phone clipboard", MainActivity.VIOLET,
            Color.WHITE, () -> a.bg(() -> {
                JSONObject r = V9.universalClipboard(a,
                    new JSONObject().put("action", "capture_phone"));
                a.ui.post(rebuild);
                return r;
            }));
        a.iosButton(body, "Pull PC clipboard", MainActivity.CARD,
            MainActivity.LABEL, () -> a.bg(() -> {
                JSONObject r = V9.universalClipboard(a,
                    new JSONObject().put("action", "pull_pc"));
                a.ui.post(rebuild);
                return r;
            }));
        try {
            JSONArray clips = V9.universalClipboard(a,
                new JSONObject().put("action", "list"))
                .optJSONArray("clips");
            if (clips != null) for (int i = 0; i < clips.length(); i++) {
                JSONObject e = clips.optJSONObject(i);
                String text = e.optString("text");
                String preview = text.length() > 80
                    ? text.substring(0, 80) + "…" : text;
                LinearLayout r = a.row(body, "copy", MainActivity.BLUE,
                    preview,
                    e.optString("source") + " · expires "
                        + V8Ui.fmtTs(e.optLong("expiresMs"))
                        + " · tap: copy here, long-press: push to PC",
                    i == clips.length() - 1);
                r.setOnClickListener(v -> a.bg(() -> {
                    JSONObject rr = V9.universalClipboard(a,
                        new JSONObject().put("action", "apply_phone")
                            .put("text", text));
                    a.ui.post(() -> a.toast("Copied on phone"));
                    return rr;
                }));
                r.setOnLongClickListener(v -> {
                    a.bg(() -> {
                        JSONObject rr = V9.universalClipboard(a,
                            new JSONObject().put("action", "push_pc")
                                .put("text", text));
                        a.ui.post(() -> a.toast(rr.optBoolean("ok")
                            ? "Pushed to PC clipboard"
                            : rr.optString("error")));
                        return rr;
                    });
                    return true;
                });
            }
            if (clips == null || clips.length() == 0)
                note(a, body, "No clipboard entries yet.");
        } catch (Exception e) { note(a, body, e.getMessage()); }
        dlg[0] = a.bottomSheet("Universal clipboard", body);
    }

    // ---------- file shelf ----------
    static void showShelf(MainActivity a) {
        LinearLayout body = body(a);
        final Dialog[] dlg = new Dialog[1];
        Runnable rebuild = () -> {
            if (dlg[0] != null) dlg[0].dismiss();
            showShelf(a);
        };
        note(a, body, "Shared shelf between phone and PC "
            + "(Desktop\\KatBridgeShelf). Up to 8MB per file. "
            + "PC side needs the PC online.");
        a.iosButton(body, "Add file to shelf", MainActivity.VIOLET,
            Color.WHITE, () -> {
                Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .setType("*/*").addCategory(Intent.CATEGORY_OPENABLE);
                try {
                    a.startActivityForResult(pick, REQ_SHELF_PICK);
                    if (dlg[0] != null) dlg[0].dismiss();
                } catch (Exception e) { a.toast(e.getMessage()); }
            });
        LinearLayout listBox = body(a);
        body.addView(listBox);
        note(a, listBox, "Loading shelf…");
        new Thread(() -> {
            try {
                JSONObject r = V9.shelfList(a);
                a.ui.post(() -> {
                    listBox.removeAllViews();
                    note(a, listBox, "On phone");
                    JSONArray phone = r.optJSONArray("phone");
                    if (phone != null) for (int i = 0; i < phone.length(); i++) {
                        JSONObject f = phone.optJSONObject(i);
                        String name = f.optString("name");
                        LinearLayout row = a.row(listBox, "folder",
                            MainActivity.BLUE, name,
                            Math.max(1, f.optLong("bytes") / 1024)
                                + " KB · tap to upload to PC",
                            i == phone.length() - 1);
                        row.setOnClickListener(v -> a.bg(() -> {
                            JSONObject rr = V9.shelfUpload(a,
                                new JSONObject().put("name", name));
                            a.ui.post(() -> {
                                a.toast(rr.optBoolean("ok")
                                    ? "Uploaded to PC shelf"
                                    : rr.optString("error"));
                                rebuild.run();
                            });
                            return rr;
                        }));
                    }
                    if (phone == null || phone.length() == 0)
                        note(a, listBox, "Phone shelf is empty.");
                    note(a, listBox, r.optBoolean("pcOnline")
                        ? "On PC" : "PC offline — shelf PC side unavailable");
                    JSONArray pc = r.optJSONArray("pc");
                    if (pc != null) for (int i = 0; i < pc.length(); i++) {
                        JSONObject f = pc.optJSONObject(i);
                        String name = f.optString("name");
                        LinearLayout row = a.row(listBox, "pc",
                            MainActivity.BLUE, name,
                            Math.max(1, f.optLong("bytes") / 1024)
                                + " KB · tap to download to phone",
                            i == pc.length() - 1);
                        row.setOnClickListener(v -> a.bg(() -> {
                            JSONObject rr = V9.shelfDownload(a,
                                new JSONObject().put("name", name));
                            a.ui.post(() -> {
                                a.toast(rr.optBoolean("ok")
                                    ? "Downloaded to phone shelf"
                                    : rr.optString("error"));
                                rebuild.run();
                            });
                            return rr;
                        }));
                    }
                });
            } catch (Exception e) {
                a.ui.post(() -> note(a, listBox, e.getMessage()));
            }
        }).start();
        dlg[0] = a.bottomSheet("File shelf", body);
    }
    static boolean handleResult(MainActivity a, int req, int result,
            Intent data) {
        if (req != REQ_SHELF_PICK) return false;
        if (result != android.app.Activity.RESULT_OK || data == null
                || data.getData() == null) {
            a.toast("Shelf add cancelled");
            return true;
        }
        Uri uri = data.getData();
        a.bg(() -> {
            String name = "shelf-file";
            try (android.database.Cursor cur = a.getContentResolver()
                    .query(uri, null, null, null, null)) {
                if (cur != null && cur.moveToFirst()) {
                    int idx = cur.getColumnIndex(
                        android.provider.OpenableColumns.DISPLAY_NAME);
                    if (idx >= 0 && cur.getString(idx) != null)
                        name = cur.getString(idx);
                }
            } catch (Exception ignored) {}
            File out = new File(V9.shelfDir(a), V9.safeName(name));
            try (InputStream in = a.getContentResolver()
                    .openInputStream(uri);
                 FileOutputStream fos = new FileOutputStream(out)) {
                byte[] buf = new byte[65536]; int n;
                while (in != null && (n = in.read(buf)) > 0)
                    fos.write(buf, 0, n);
            }
            a.ui.post(() -> {
                a.toast("Added to shelf: " + out.getName());
                showShelf(a);
            });
            return new JSONObject().put("ok", true);
        });
        return true;
    }

    // ---------- PC thumbnail + handoff ----------
    static void showPcThumb(MainActivity a) {
        LinearLayout body = body(a);
        note(a, body, "A small live look at your PC screen. Fetched only "
            + "when you tap — nothing is captured in the background.");
        ImageView iv = new ImageView(a);
        iv.setAdjustViewBounds(true);
        iv.setMaxHeight(a.dp(320));
        body.addView(iv);
        TextView status = V8Ui.note(a, body, "Tap below to fetch.");
        a.iosButton(body, "Fetch PC screen thumbnail", MainActivity.VIOLET,
            Color.WHITE, () -> {
                status.setText("Fetching…");
                new Thread(() -> {
                    try {
                        JSONObject r = V9.pcThumbnail(a);
                        a.ui.post(() -> {
                            if (r.optBoolean("ok")) {
                                byte[] bytes = Base64.decode(
                                    r.optString("base64Jpeg"),
                                    Base64.DEFAULT);
                                iv.setImageBitmap(BitmapFactory
                                    .decodeByteArray(bytes, 0, bytes.length));
                                status.setText("PC screen · "
                                    + V8Ui.fmtTs(r.optLong("ts")));
                            } else {
                                status.setText(r.optString("error"));
                            }
                        });
                    } catch (Exception e) {
                        a.ui.post(() -> status.setText(e.getMessage()));
                    }
                }).start();
            });
        a.bottomSheet("PC screen", body);
    }
    static void showHandoff(MainActivity a) {
        LinearLayout body = body(a);
        note(a, body, "Send a note to your PC to continue there — saved "
            + "on the desktop, copied to the PC clipboard and opened "
            + "in Notepad. Empty box sends your latest quick note.");
        EditText text = input(a, body, "Note to continue on PC…");
        a.iosButton(body, "Hand off to PC", MainActivity.VIOLET,
            Color.WHITE, () -> a.bg(() -> {
                JSONObject r = V9.handoff(a, new JSONObject()
                    .put("text", text.getText().toString()));
                a.ui.post(() -> a.toast(r.optBoolean("ok")
                    ? "On your PC desktop and clipboard"
                    : r.optString("error")));
                return r;
            }));
        a.bottomSheet("Handoff to PC", body);
    }

    // ---------- medicine report ----------
    static void showMedicine(MainActivity a) {
        LinearLayout body = body(a);
        try {
            JSONObject r = V9.medicineReport(a);
            note(a, body, r.optString("label") + " · times "
                + r.optString("times") + " · reminders "
                + (r.optBoolean("enabled") ? "on" : "off")
                + ". Tap Taken or Missed on each reminder notification "
                + "so this report stays true.");
            Object pct = r.opt("adherencePercent");
            a.row(body, "chart", MainActivity.BLUE,
                "Last 7 days: " + r.optInt("taken") + " taken · "
                    + r.optInt("missed") + " missed · "
                    + r.optInt("noResponse") + " no response",
                pct == null || pct == JSONObject.NULL
                    ? "No doses recorded yet"
                    : "Adherence " + pct + "% of "
                        + r.optInt("totalDoses") + " doses",
                true);
            JSONArray entries = r.optJSONArray("entries");
            if (entries != null) for (int i = entries.length() - 1;
                    i >= 0; i--) {
                JSONObject e = entries.optJSONObject(i);
                a.row(body, "activity", MainActivity.BLUE,
                    e.optString("date") + " · " + e.optString("slot"),
                    e.optString("outcome"), i == 0);
            }
        } catch (Exception e) { note(a, body, e.getMessage()); }
        a.bottomSheet("Medicine adherence", body);
    }

    // ---------- expense auto-capture ----------
    static void showExpenseCapture(MainActivity a) {
        LinearLayout body = body(a);
        final Dialog[] dlg = new Dialog[1];
        Runnable rebuild = () -> {
            if (dlg[0] != null) dlg[0].dismiss();
            showExpenseCapture(a);
        };
        try {
            note(a, body, "Bank/UPI spends detected from notifications "
                + "and SMS wait here. Nothing is saved until you confirm.");
            a.toggleRow(body, "wallet", MainActivity.VIOLET,
                "Expense auto-capture", "Opt-in detection, confirm first",
                () -> V9.settings(a, null).optBoolean("expense_capture_on"),
                on -> a.bg(() -> V9.settings(a,
                    new JSONObject().put("expense_capture_on", on))), false);
            a.iosButton(body, "Scan recent bank SMS", MainActivity.CARD,
                MainActivity.LABEL, () -> a.bg(() -> {
                    JSONObject r = V9.expenseScanSms(a);
                    a.ui.post(() -> {
                        a.toast(r.optBoolean("ok")
                            ? r.optInt("newCandidates") + " new candidate(s)"
                            : r.optString("error"));
                        rebuild.run();
                    });
                    return r;
                }));
            JSONArray pending = V9.expensePending(a).optJSONArray("pending");
            if (pending != null) for (int i = 0; i < pending.length(); i++) {
                JSONObject e = pending.optJSONObject(i);
                String id = e.optString("id");
                LinearLayout r = a.row(body, "wallet", MainActivity.BLUE,
                    "₹" + e.optDouble("amount"),
                    e.optString("raw") + "\nTap to confirm · "
                        + "long-press to dismiss",
                    i == pending.length() - 1);
                r.setOnClickListener(v -> a.bg(() -> {
                    JSONObject rr = V9.expenseCandidateAction(a,
                        new JSONObject().put("id", id)
                            .put("action", "confirm"));
                    a.ui.post(() -> {
                        a.toast("Expense saved");
                        rebuild.run();
                    });
                    return rr;
                }));
                r.setOnLongClickListener(v -> {
                    a.bg(() -> {
                        JSONObject rr = V9.expenseCandidateAction(a,
                            new JSONObject().put("id", id)
                                .put("action", "dismiss"));
                        a.ui.post(rebuild);
                        return rr;
                    });
                    return true;
                });
            }
            if (pending == null || pending.length() == 0)
                note(a, body, "No pending candidates.");
        } catch (Exception e) { note(a, body, e.getMessage()); }
        dlg[0] = a.bottomSheet("Expense auto-capture", body);
    }

    // ---------- digest app picker ----------
    static void showDigestPicker(MainActivity a) {
        LinearLayout body = body(a);
        final Dialog[] dlg = new Dialog[1];
        try {
            JSONObject cfg = V8.digestSettings(a, null);
            Set<String> selected = new HashSet<>();
            JSONArray apps = cfg.optJSONArray("apps");
            if (apps != null) for (int i = 0; i < apps.length(); i++)
                selected.add(apps.optString(i));
            note(a, body, "Choose which apps feed the notification "
                + "digest. None selected means all apps.");
            EditText filter = input(a, body, "Filter apps…");
            LinearLayout listBox = body(a);
            body.addView(listBox);
            PackageManager pm = a.getPackageManager();
            List<ApplicationInfo> installed =
                pm.getInstalledApplications(0);
            List<ApplicationInfo> launchable = new ArrayList<>();
            for (ApplicationInfo ai : installed)
                if (pm.getLaunchIntentForPackage(ai.packageName) != null)
                    launchable.add(ai);
            launchable.sort((x, y) -> pm.getApplicationLabel(x).toString()
                .compareToIgnoreCase(pm.getApplicationLabel(y).toString()));
            Runnable render = () -> {
                listBox.removeAllViews();
                String q = filter.getText().toString().trim()
                    .toLowerCase(Locale.US);
                int shown = 0;
                for (ApplicationInfo ai : launchable) {
                    String label = pm.getApplicationLabel(ai).toString();
                    if (!q.isEmpty()
                            && !label.toLowerCase(Locale.US).contains(q)
                            && !ai.packageName.contains(q)) continue;
                    if (++shown > 80) break;
                    String pkg = ai.packageName;
                    boolean on = selected.contains(pkg);
                    LinearLayout r = a.row(listBox, "bell",
                        MainActivity.BLUE,
                        (on ? "✓ " : "") + label, pkg, false);
                    r.setOnClickListener(v -> {
                        if (selected.contains(pkg)) selected.remove(pkg);
                        else selected.add(pkg);
                        a.bg(() -> V8.digestSettings(a, new JSONObject()
                            .put("apps", new JSONArray(selected))));
                        // Re-render after a tick so the check updates.
                        a.ui.postDelayed(() -> {
                            listBox.removeAllViews();
                            // simple full rebuild of sheet
                            if (dlg[0] != null) dlg[0].dismiss();
                            showDigestPicker(a);
                        }, 150);
                    });
                }
                if (shown == 0) note(a, listBox, "No apps match.");
            };
            filter.addTextChangedListener(new android.text.TextWatcher() {
                public void afterTextChanged(android.text.Editable e) {
                    render.run();
                }
                public void beforeTextChanged(CharSequence c, int s,
                        int n, int af) {}
                public void onTextChanged(CharSequence c, int s, int b,
                        int n) {}
            });
            render.run();
        } catch (Exception e) { note(a, body, e.getMessage()); }
        dlg[0] = a.bottomSheet("Digest apps", body);
    }
}
