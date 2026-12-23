package com.kat.bridge;
import android.app.Dialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.net.Uri;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.text.SimpleDateFormat;
import java.util.*;

// v5.4 UI sheets: system-wide search, vault, briefing, outbox,
// digest, focus, insights, clipboard share, timeline, dashboard,
// widget config. Uses MainActivity primitives; English only.
public class V8Ui {
    static final int REQ_VAULT_IMPORT = 61;
    static File vaultPreviewFile = null;

    static LinearLayout body(MainActivity a) {
        LinearLayout b = new LinearLayout(a);
        b.setOrientation(LinearLayout.VERTICAL);
        return b;
    }
    static TextView note(MainActivity a, LinearLayout parent, String text) {
        TextView t = a.tv(text, 13, MainActivity.LABEL2, "sans-serif");
        t.setPadding(0, a.dp(4), 0, a.dp(10));
        t.setLineSpacing(a.dp(3), 1f);
        parent.addView(t);
        return t;
    }
    static String fmtTs(long ts) {
        if (ts <= 0) return "";
        return new SimpleDateFormat("dd MMM, h:mm a", Locale.US)
            .format(new Date(ts));
    }

    // ---------- Action dispatch (search + dashboard + shortcuts) ----------
    static void runAction(MainActivity a, String id) {
        switch (id) {
            case "message": FloatingMessage.show(a); break;
            case "vault": showVault(a); break;
            case "briefing": showBriefing(a); break;
            case "outbox": showOutbox(a); break;
            case "focus": showFocus(a); break;
            case "notes": a.showNotesSync(); break;
            case "expense": a.showExpenseQuick(); break;
            case "salah": a.showSalahDetail(); break;
            case "weather": a.showWeatherDetail(); break;
            case "usage": a.showUsageChart(); break;
            case "habits": a.showHabitStreaks(); break;
            case "clipboard": a.showClipboardHistory(); break;
            case "clipshare": showClipShare(a); break;
            case "files": a.showFileBrowser(null); break;
            case "battery": a.showBatteryHistory(); break;
            case "digest": showDigest(a); break;
            case "insights": showInsights(a); break;
            case "timeline": showTimeline(a); break;
            case "dashboard": showDashboard(a); break;
            case "widgets": showWidgetConfig(a); break;
            case "phone": a.deviceSegment = 0; a.showTab(1); break;
            case "pc": a.deviceSegment = 1; a.showTab(1); break;
            case "today": a.showTab(2); break;
            case "activity": a.showTab(3); break;
            case "autonomy": a.showAutonomy(); break;
            case "settings": a.showSettings(); break;
            case "privacy": a.showPrivacySheet(); break;
            case "speak": a.bg(() -> DynamicVoice.request(a, "speak_request")); break;
            case "torch": a.bg(() -> Controls.flashlight(a, new JSONObject())); break;
            case "search": showSearch(a); break;
            case "checkins": V9Ui.showCheckins(a); break;
            case "followups": V9Ui.showFollowups(a); break;
            case "voicenotes": V9Ui.showVoiceNotes(a); break;
            case "clipuniversal": V9Ui.showUniversalClipboard(a); break;
            case "shelf": V9Ui.showShelf(a); break;
            case "pcthumb": V9Ui.showPcThumb(a); break;
            case "handoff": V9Ui.showHandoff(a); break;
            case "medicine": V9Ui.showMedicine(a); break;
            case "expensecapture": V9Ui.showExpenseCapture(a); break;
            case "digestapps": V9Ui.showDigestPicker(a); break;
            default: a.toast("Unknown action"); break;
        }
    }
    static String iconFor(String id) {
        switch (id) {
            case "vault": return "lock";
            case "briefing": return "sun";
            case "outbox": return "send";
            case "focus": return "focus";
            case "digest": return "bell";
            case "insights": return "chart";
            case "timeline": return "activity";
            case "dashboard": return "sliders";
            case "widgets": return "layers";
            case "clipshare": return "copy";
            case "search": return "search";
            case "expense": return "wallet";
            case "salah": return "salah";
            case "weather": return "sun";
            case "files": return "folder";
            case "battery": return "battery";
            case "pc": return "pc";
            case "phone": return "phone";
            case "torch": return "torch";
            case "speak": return "sound";
            case "message": return "message";
            case "note": case "notes": return "note";
            case "checkins": case "followups": return "bell";
            case "voicenotes": return "sound";
            case "clipuniversal": return "copy";
            case "shelf": return "folder";
            case "medicine": return "chart";
            default: return "chev";
        }
    }

    // ---------- 12) System-wide search ----------
    static void showSearch(MainActivity a) {
        LinearLayout body = body(a);
        EditText input = a.dialogInput(null,
            "Search apps, files, notes, tasks, actions…");
        LinearLayout.LayoutParams ilp =
            (LinearLayout.LayoutParams) input.getLayoutParams();
        ilp.leftMargin = 0; ilp.rightMargin = 0;
        body.addView(input);
        LinearLayout suggestions = new LinearLayout(a);
        suggestions.setOrientation(LinearLayout.HORIZONTAL);
        HorizontalScrollView hsv = new HorizontalScrollView(a);
        hsv.setHorizontalScrollBarEnabled(false);
        hsv.addView(suggestions);
        body.addView(hsv);
        LinearLayout results = body(a);
        body.addView(results);
        final Dialog[] dlg = new Dialog[1];
        final int[] seq = {0};
        Runnable render = () -> {
            String q = input.getText().toString();
            int my = ++seq[0];
            new Thread(() -> {
                try {
                    JSONObject r = V8.search(a, q);
                    a.ui.post(() -> {
                        if (my != seq[0]) return;
                        renderResults(a, results, suggestions, input, r,
                            dlg);
                    });
                } catch (Exception e) {
                    a.ui.post(() -> a.toast(e.getMessage()));
                }
            }).start();
        };
        input.addTextChangedListener(new android.text.TextWatcher() {
            public void afterTextChanged(android.text.Editable e) {
                render.run();
            }
            public void beforeTextChanged(CharSequence c, int s, int n,
                    int af) {}
            public void onTextChanged(CharSequence c, int s, int b,
                    int n) {}
        });
        render.run();
        dlg[0] = a.bottomSheet("Search", body);
        // Keyboard up, autocomplete ready (widget deep link lands here).
        input.requestFocus();
        a.ui.postDelayed(() -> {
            try {
                InputMethodManager imm = (InputMethodManager)
                    a.getSystemService(MainActivity.INPUT_METHOD_SERVICE);
                if (imm != null) imm.showSoftInput(input,
                    InputMethodManager.SHOW_IMPLICIT);
            } catch (Exception ignored) {}
        }, 300);
    }
    static void renderResults(MainActivity a, LinearLayout results,
            LinearLayout suggestions, EditText input, JSONObject r,
            Dialog[] dlg) {
        suggestions.removeAllViews();
        JSONArray sug = r.optJSONArray("suggestions");
        if (sug != null) for (int i = 0; i < sug.length(); i++) {
            String s = sug.optString(i);
            TextView chip = a.tv(s, 13, MainActivity.LABEL,
                "sans-serif-medium");
            chip.setBackground(Shadcn.surface(a, Shadcn.SECONDARY,
                999, MainActivity.BORDER));
            chip.setPadding(a.dp(12), a.dp(7), a.dp(12), a.dp(7));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = a.dp(8); lp.topMargin = a.dp(8);
            lp.bottomMargin = a.dp(4);
            chip.setLayoutParams(lp);
            chip.setOnClickListener(v -> {
                input.setText(s);
                input.setSelection(s.length());
            });
            suggestions.addView(chip);
        }
        results.removeAllViews();
        JSONObject groups = r.optJSONObject("groups");
        if (groups == null || groups.length() == 0) {
            note(a, results, r.optString("note",
                "No results. Try an app, file, note or action name."));
            return;
        }
        String[] order = {"Actions", "Apps", "Files", "Notes", "Tasks",
            "Expenses", "Reminders"};
        for (String g : order) {
            JSONArray arr = groups.optJSONArray(g);
            if (arr == null || arr.length() == 0) continue;
            TextView h = a.tv(g.toUpperCase(Locale.US), 12,
                MainActivity.LABEL2, "sans-serif-medium");
            h.setLetterSpacing(0.12f);
            h.setPadding(0, a.dp(16), 0, a.dp(6));
            results.addView(h);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject item = arr.optJSONObject(i);
                if (item == null) continue;
                String kind = item.optString("kind");
                String icon = kind.equals("app") ? "layers"
                    : kind.equals("file") ? "folder"
                    : iconFor(item.optString("action"));
                LinearLayout row = a.row(results, icon,
                    MainActivity.VIOLET, item.optString("title"),
                    item.optString("subtitle"), i == arr.length() - 1);
                row.setOnClickListener(v -> {
                    V8.rememberSearch(a, input.getText().toString());
                    if (dlg[0] != null) dlg[0].dismiss();
                    openResult(a, item);
                });
            }
        }
    }
    static void openResult(MainActivity a, JSONObject item) {
        String kind = item.optString("kind");
        try {
            if (kind.equals("app")) {
                Intent launch = a.getPackageManager()
                    .getLaunchIntentForPackage(item.optString("package"));
                if (launch != null) a.startActivity(launch);
                else a.toast("App has no launcher screen");
            } else if (kind.equals("file")) {
                File f = new File(item.optString("path"));
                if (!f.exists()) { a.toast("File no longer exists"); return; }
                Uri uri = KatFileProvider.uriForFile(a, f);
                String mime = item.optString("mime");
                if (mime == null || mime.isEmpty() || mime.equals("*/*"))
                    mime = KatFileProvider.mimeForName(f.getName());
                Intent view = new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, mime)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                view.setClipData(android.content.ClipData
                    .newRawUri(f.getName(), uri));
                Intent chooser = Intent.createChooser(view, "Open with");
                // Grant must ride on the chooser too, or the chosen
                // viewer gets a URI it cannot read (docs failed).
                chooser.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                chooser.setClipData(android.content.ClipData
                    .newRawUri(f.getName(), uri));
                a.startActivity(chooser);
            } else {
                runAction(a, item.optString("action"));
            }
        } catch (android.content.ActivityNotFoundException e) {
            a.toast("No app installed can open this file type");
        } catch (Exception e) {
            a.toast("Could not open: " + e.getMessage());
        }
    }

    // ---------- 1) Briefing ----------
    static void showBriefing(MainActivity a) {
        LinearLayout body = body(a);
        TextView loading = note(a, body, "Preparing your briefing…");
        Dialog dlg = a.bottomSheet("Morning briefing", body);
        new Thread(() -> {
            try {
                JSONObject b = V8.briefing(a);
                a.ui.post(() -> {
                    body.removeView(loading);
                    note(a, body, b.optString("summary"));
                    JSONObject cd = b.optJSONObject("salah");
                    if (cd != null)
                        a.row(body, "salah", MainActivity.EMERALD,
                            "Next prayer",
                            cd.optString("next") + " · " + cd.optString("at"),
                            false);
                    a.row(body, "today", MainActivity.VIOLET, "Open tasks",
                        b.optInt("openTaskCount") + " open", false);
                    long y = b.optLong("yesterdayScreenMinutes", -1);
                    a.row(body, "screen", MainActivity.BLUE,
                        "Yesterday screen time",
                        y < 0 ? "Usage access needed"
                            : (y / 60) + "h " + (y % 60) + "m"
                                + (b.optString("yesterdayTopApp").isEmpty()
                                    ? "" : " · top: "
                                        + b.optString("yesterdayTopApp")),
                        false);
                    LinearLayout pcRow = a.row(body, "pc",
                        MainActivity.GREEN, "PC", "Live health check", true);
                    pcRow.addView(a.pcIndicatorRow());
                    a.iosButton(body, "Speak briefing",
                        MainActivity.VIOLET, Color.WHITE, () -> {
                            dlg.dismiss();
                            a.bg(() -> DynamicVoice.request(a,
                                "speak_request"));
                        });
                });
            } catch (Exception e) {
                a.ui.post(() -> loading.setText(e.getMessage()));
            }
        }).start();
    }
    // Home briefing card content (summary line, async-filled).
    static void fillBriefingCard(MainActivity a, TextView target) {
        new Thread(() -> {
            try {
                JSONObject b = V8.briefing(a);
                a.ui.post(() -> target.setText(b.optString("summary")));
            } catch (Exception ignored) {}
        }).start();
    }

    // ---------- 2) Outbox ----------
    static void showOutbox(MainActivity a) {
        LinearLayout body = body(a);
        try {
            JSONObject o = V8.outbox(a);
            JSONArray items = o.optJSONArray("items");
            if (items == null || items.length() == 0)
                note(a, body, "Nothing sent yet. Messages to Catherine "
                    + "will appear here with delivery states.");
            else for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.optJSONObject(i);
                String state = item.optString("state");
                String preview0 = item.optString("preview");
                if (preview0.isEmpty()) preview0 = item.optString("type");
                final String preview = preview0;
                LinearLayout r = a.row(body, "send",
                    state.equals("delivered") ? MainActivity.GREEN
                        : state.equals("failed") ? MainActivity.RED
                        : MainActivity.ORANGE,
                    preview,
                    state + " · " + fmtTs(item.optLong("ts"))
                        + " · attempts " + item.optInt("attempts", 1),
                    i == items.length() - 1);
                if (state.equals("failed") || state.equals("queued")) {
                    r.setOnClickListener(v -> {
                        android.app.AlertDialog.Builder b =
                            new android.app.AlertDialog.Builder(a)
                            .setTitle("Outbox message")
                            .setMessage(preview)
                            .setPositiveButton("Retry", (d, w) -> a.bg(() -> {
                                JSONObject r2 = V8.outboxAction(a,
                                    new JSONObject()
                                        .put("id", item.optString("id"))
                                        .put("action", "retry"));
                                a.ui.post(() -> a.toast(
                                    "Queued again for Catherine"));
                                return r2;
                            }))
                            .setNegativeButton("Cancel message",
                                (d, w) -> a.bg(() -> V8.outboxAction(a,
                                    new JSONObject()
                                        .put("id", item.optString("id"))
                                        .put("action", "cancel"))))
                            .setNeutralButton("Close", null);
                        a.showDialog(b);
                    });
                }
            }
        } catch (Exception e) { note(a, body, e.getMessage()); }
        a.bottomSheet("Catherine Outbox", body);
    }

    // ---------- 5) Digest ----------
    static void showDigest(MainActivity a) {
        LinearLayout body = body(a);
        try {
            JSONObject cfg = V8.digestSettings(a, null);
            a.toggleRow(body, "bell", MainActivity.VIOLET,
                "Notification digest",
                "Summarise selected apps only (opt-in)",
                () -> V8.digestSettings(a, null).optBoolean("enabled"),
                on -> a.bg(() -> V8.digestSettings(a,
                    new JSONObject().put("enabled", on))), false);
            note(a, body, "Selected apps: "
                + cfg.optJSONArray("apps")
                + ". Empty selection means all apps with notifications.");
            a.iosButton(body, "Choose digest apps", MainActivity.VIOLET,
                android.graphics.Color.WHITE,
                () -> V9Ui.showDigestPicker(a));
            JSONObject d = V8.digest(a);
            JSONArray groups = d.optJSONArray("groups");
            if (groups != null) for (int i = 0; i < groups.length(); i++) {
                JSONObject g = groups.optJSONObject(i);
                a.row(body, "bell", MainActivity.BLUE,
                    g.optString("app"),
                    g.optInt("count") + " notification"
                        + (g.optInt("count") == 1 ? "" : "s"),
                    i == groups.length() - 1);
                JSONArray items = g.optJSONArray("items");
                if (items != null) for (int j = 0;
                        j < Math.min(5, items.length()); j++) {
                    JSONObject n = items.optJSONObject(j);
                    note(a, body, "• " + n.optString("title") + " — "
                        + n.optString("text"));
                }
            }
            if (!d.optBoolean("enabled"))
                note(a, body, "Digest is off. Turn it on above.");
        } catch (Exception e) { note(a, body, e.getMessage()); }
        a.bottomSheet("Notification digest", body);
    }

    // ---------- 6) Focus ----------
    static void showFocus(MainActivity a) {
        LinearLayout body = body(a);
        try {
            JSONObject st = V8.focusStatus(a);
            if (st.optBoolean("active")) {
                note(a, body, "Focus active: "
                    + st.optString("label") + " · "
                    + st.optLong("remainingMinutes") + " minutes left. "
                    + "DND is on; previous settings restore at the end.");
                a.iosButton(body, "End session and restore settings",
                    MainActivity.CARD, MainActivity.RED, () -> a.bg(() -> {
                        JSONObject r = V8.focusStop(a);
                        a.ui.post(() -> a.toast("Focus ended, settings restored"));
                        return r;
                    }));
            } else {
                note(a, body, "Pomodoro with DND. Your ringer and DND "
                    + "settings are saved and restored afterwards. "
                    + "Usage limits are checked at start.");
                for (int mins : new int[]{25, 50, 90}) {
                    final int m = mins;
                    a.iosButton(body, "Start " + m + " minutes",
                        MainActivity.VIOLET, Color.WHITE, () -> a.bg(() -> {
                            JSONObject r = V8.focusStart(a, new JSONObject()
                                .put("minutes", m).put("label", "Focus"));
                            a.ui.post(() -> a.toast(r.optBoolean("active")
                                ? "Focus started for " + m + " minutes"
                                : r.optString("error")));
                            return r;
                        }));
                }
            }
        } catch (Exception e) { note(a, body, e.getMessage()); }
        a.bottomSheet("Focus session", body);
    }

    // ---------- 8) Insights ----------
    static void showInsights(MainActivity a) {
        LinearLayout body = body(a);
        TextView loading = note(a, body, "Building your monthly report…");
        a.bottomSheet("Monthly insights", body);
        new Thread(() -> {
            try {
                JSONObject o = V8.insights(a);
                a.ui.post(() -> {
                    body.removeView(loading);
                    a.row(body, "wallet", MainActivity.VIOLET,
                        "Spent this month",
                        "₹" + Math.round(o.optDouble("expenseTotal"))
                            + " across " + o.optInt("expenseCount")
                            + " expenses", false);
                    JSONArray cats = o.optJSONArray("categories");
                    if (cats != null) for (int i = 0; i < cats.length(); i++) {
                        JSONObject cat = cats.optJSONObject(i);
                        a.row(body, "chart", MainActivity.BLUE,
                            cat.optString("category"),
                            "₹" + Math.round(cat.optDouble("total")), false);
                    }
                    a.row(body, "today", MainActivity.GREEN, "Tasks",
                        o.optInt("tasksDone") + " done · "
                            + o.optInt("tasksOpen") + " open", false);
                    a.row(body, "note", MainActivity.ORANGE, "Notes",
                        o.optInt("notesCount") + " saved", true);
                    JSONObject usage = o.optJSONObject("usageToday");
                    if (usage != null)
                        note(a, body, "Screen time today: "
                            + usage.optLong("totalMinutes") + " minutes.");
                });
            } catch (Exception e) {
                a.ui.post(() -> loading.setText(e.getMessage()));
            }
        }).start();
    }

    // ---------- 9) Clipboard share ----------
    static void showClipShare(MainActivity a) {
        LinearLayout body = body(a);
        note(a, body, "Share the current clipboard text to the PC. "
            + "It expires and the PC clipboard is cleared then "
            + "(if the PC is reachable).");
        try {
            JSONObject st = V8.clipboardShareStatus(a);
            if (st.optBoolean("active"))
                note(a, body, "A share is active until "
                    + fmtTs(st.optLong("expiresAt")) + " ("
                    + st.optInt("chars") + " chars).");
        } catch (Exception ignored) {}
        for (int mins : new int[]{5, 15, 60}) {
            final int m = mins;
            a.iosButton(body, "Share for " + m + " minutes",
                MainActivity.VIOLET, Color.WHITE, () -> a.bg(() -> {
                    JSONObject r = V8.clipboardShare(a, new JSONObject()
                        .put("expiryMinutes", m));
                    a.ui.post(() -> a.toast(r.optBoolean("ok")
                        ? "Shared to PC, expires in " + m + " minutes"
                        : r.optString("error")));
                    return r;
                }));
        }
        a.bottomSheet("Share clipboard to PC", body);
    }

    // ---------- 10) Timeline ----------
    static void showTimeline(MainActivity a) {
        LinearLayout body = body(a);
        EditText input = a.dialogInput(null, "Search your timeline");
        LinearLayout.LayoutParams ilp =
            (LinearLayout.LayoutParams) input.getLayoutParams();
        ilp.leftMargin = 0; ilp.rightMargin = 0;
        body.addView(input);
        LinearLayout results = body(a);
        body.addView(results);
        Runnable render = () -> new Thread(() -> {
            try {
                JSONObject t = V8.timeline(a,
                    input.getText().toString());
                a.ui.post(() -> {
                    results.removeAllViews();
                    JSONArray items = t.optJSONArray("items");
                    if (items == null || items.length() == 0) {
                        note(a, results, "Nothing here yet.");
                        return;
                    }
                    for (int i = 0; i < items.length(); i++) {
                        JSONObject item = items.optJSONObject(i);
                        String kind = item.optString("kind");
                        a.row(results,
                            kind.equals("note") ? "note"
                                : kind.equals("expense") ? "wallet"
                                : kind.equals("task") ? "today"
                                : "activity",
                            MainActivity.VIOLET,
                            item.optString("title"),
                            kind + " · " + (item.optLong("ts") > 0
                                ? fmtTs(item.optLong("ts"))
                                : item.optString("tsText")),
                            i == items.length() - 1);
                    }
                });
            } catch (Exception ignored) {}
        }).start();
        input.addTextChangedListener(new android.text.TextWatcher() {
            public void afterTextChanged(android.text.Editable e) {
                render.run();
            }
            public void beforeTextChanged(CharSequence c, int s, int n,
                    int af) {}
            public void onTextChanged(CharSequence c, int s, int b,
                    int n) {}
        });
        render.run();
        a.bottomSheet("Personal timeline", body);
    }

    // ---------- 4) Dashboard customise ----------
    static void showDashboard(MainActivity a) {
        LinearLayout body = body(a);
        note(a, body, "First four visible shortcuts are pinned on Home. "
            + "Use up/down to reorder, eye to hide or show.");
        final Dialog[] dlg = new Dialog[1];
        Runnable render = new Runnable() {
            public void run() {
                // Rebuild list in place.
                while (body.getChildCount() > 1)
                    body.removeViewAt(body.getChildCount() - 1);
                List<String> order = V8.dashboardOrder(a);
                Set<String> hidden = V8.dashboardHidden(a);
                Map<String, String> labels = new HashMap<>();
                for (String[] s : V8.SHORTCUTS) labels.put(s[0], s[1]);
                for (int i = 0; i < order.size(); i++) {
                    final int idx = i;
                    String id = order.get(i);
                    LinearLayout r = a.row(body, iconFor(id),
                        MainActivity.VIOLET, labels.getOrDefault(id, id),
                        hidden.contains(id) ? "Hidden" : "Visible",
                        i == order.size() - 1);
                    TextView up = a.tv("↑", 18, MainActivity.LABEL,
                        "sans-serif-medium");
                    up.setPadding(a.dp(10), a.dp(6), a.dp(4), a.dp(6));
                    up.setOnClickListener(v -> {
                        if (idx == 0) return;
                        List<String> o2 = V8.dashboardOrder(a);
                        Collections.swap(o2, idx, idx - 1);
                        saveDashboard(a, o2, V8.dashboardHidden(a));
                        run();
                    });
                    TextView down = a.tv("↓", 18, MainActivity.LABEL,
                        "sans-serif-medium");
                    down.setPadding(a.dp(4), a.dp(6), a.dp(4), a.dp(6));
                    down.setOnClickListener(v -> {
                        List<String> o2 = V8.dashboardOrder(a);
                        if (idx >= o2.size() - 1) return;
                        Collections.swap(o2, idx, idx + 1);
                        saveDashboard(a, o2, V8.dashboardHidden(a));
                        run();
                    });
                    TextView eye = a.tv(hidden.contains(id) ? "Show" : "Hide",
                        13, MainActivity.LABEL2, "sans-serif-medium");
                    eye.setPadding(a.dp(8), a.dp(8), a.dp(4), a.dp(8));
                    eye.setOnClickListener(v -> {
                        Set<String> h = V8.dashboardHidden(a);
                        if (h.contains(id)) h.remove(id); else h.add(id);
                        saveDashboard(a, V8.dashboardOrder(a), h);
                        run();
                    });
                    r.addView(up); r.addView(down); r.addView(eye);
                }
                a.iosButton(body, "Done", MainActivity.VIOLET, Color.WHITE,
                    () -> {
                        if (dlg[0] != null) dlg[0].dismiss();
                        a.showTab(0);
                    });
            }
        };
        render.run();
        dlg[0] = a.bottomSheet("Customise dashboard", body);
    }
    static void saveDashboard(MainActivity a, List<String> order,
            Set<String> hidden) {
        try {
            JSONArray o = new JSONArray(), h = new JSONArray();
            for (String s : order) o.put(s);
            for (String s : hidden) h.put(s);
            V8.dashboard(a, new JSONObject().put("order", o)
                .put("hidden", h));
        } catch (Exception ignored) {}
    }

    // ---------- 11) Widget config ----------
    static void showWidgetConfig(MainActivity a) {
        LinearLayout body = body(a);
        note(a, body, "Choose what the status widget shows. "
            + "Changes apply on the next widget refresh.");
        String[][] opts = {{"battery", "Battery ring"},
            {"salah", "Next prayer"}, {"weather", "Weather"},
            {"tasks", "Open tasks"}, {"pc", "PC status"}};
        for (int i = 0; i < opts.length; i++) {
            final String key = opts[i][0];
            a.toggleRow(body, "layers", MainActivity.VIOLET, opts[i][1],
                null, () -> V8.widgetShow(a, key),
                on -> a.bg(() -> V8.widgetConfig(a,
                    new JSONObject().put(key, on))),
                i == opts.length - 1);
        }
        a.bottomSheet("Widget settings", body);
    }

    // ---------- 13) Vault ----------
    static void showVault(MainActivity a) {
        if (!Vault.isSetUp(a)) { showVaultSetup(a); return; }
        if (Vault.isUnlocked()) { showVaultContents(a); return; }
        // Biometric first (when enrolled), then PIN. Both required.
        if (Vault.biometricAvailable(a)) {
            a.toast("Biometric check first");
            Vault.authenticate(a, () -> showVaultPin(a, true),
                err -> a.toast("Biometric: " + err));
        } else {
            showVaultPin(a, false);
        }
    }
    static EditText pinInput(MainActivity a, LinearLayout body,
            String hint) {
        EditText input = a.dialogInput(null, hint);
        input.setInputType(InputType.TYPE_CLASS_NUMBER
            | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        LinearLayout.LayoutParams ilp =
            (LinearLayout.LayoutParams) input.getLayoutParams();
        ilp.leftMargin = 0; ilp.rightMargin = 0;
        body.addView(input);
        return input;
    }
    static void showVaultSetup(MainActivity a) {
        LinearLayout body = body(a);
        note(a, body, "Private photos, videos and files, encrypted on "
            + "this phone (AES-256, Android Keystore). No cloud. "
            + "Unlock needs biometric"
            + (Vault.biometricAvailable(a) ? "" : " (none enrolled — PIN only)")
            + " and a custom PIN. If you forget the PIN, the vault "
            + "cannot be recovered.");
        EditText pin = pinInput(a, body, "Create PIN (at least 4 digits)");
        EditText pin2 = pinInput(a, body, "Repeat PIN");
        final Dialog[] dlg = new Dialog[1];
        a.iosButton(body, "Create vault", MainActivity.VIOLET, Color.WHITE,
            () -> {
                String p1 = pin.getText().toString();
                if (p1.length() < 4) {
                    a.toast("PIN needs at least 4 digits"); return;
                }
                if (!p1.equals(pin2.getText().toString())) {
                    a.toast("PINs do not match"); return;
                }
                a.bg(() -> {
                    boolean okSet = Vault.setPin(a, p1);
                    a.ui.post(() -> {
                        if (okSet) {
                            Vault.markUnlocked();
                            if (dlg[0] != null) dlg[0].dismiss();
                            a.toast("Vault created");
                            showVaultContents(a);
                        } else a.toast("Could not create vault");
                    });
                    return new JSONObject().put("ok", okSet);
                });
            });
        dlg[0] = a.bottomSheet("Create Vault", body);
    }
    static void showVaultPin(MainActivity a, boolean biometricDone) {
        LinearLayout body = body(a);
        note(a, body, biometricDone
            ? "Biometric passed. Now your PIN."
            : "No biometric enrolled on this phone, so PIN only. "
                + "Enrol a fingerprint/face in system Settings for "
                + "two-factor unlock.");
        EditText pin = pinInput(a, body, "Vault PIN");
        final Dialog[] dlg = new Dialog[1];
        a.iosButton(body, "Unlock", MainActivity.VIOLET, Color.WHITE,
            () -> a.bg(() -> {
                boolean okPin = Vault.verifyPin(a,
                    pin.getText().toString());
                a.ui.post(() -> {
                    if (okPin) {
                        Vault.markUnlocked();
                        if (dlg[0] != null) dlg[0].dismiss();
                        showVaultContents(a);
                    } else a.toast("Wrong PIN");
                });
                return new JSONObject().put("ok", okPin);
            }));
        dlg[0] = a.bottomSheet("Unlock Vault", body);
        pin.requestFocus();
    }
    static void showVaultContents(MainActivity a) {
        VaultUi.show(a); // v5.5 full Safe Folder UI
        if (true) return;
        if (!Vault.isUnlocked()) { showVault(a); return; }
        LinearLayout body = body(a);
        note(a, body, "Encrypted on this phone. Auto-locks after "
            + "2 minutes or when the app goes to background.");
        JSONArray items = Vault.list(a);
        if (items.length() == 0)
            note(a, body, "Vault is empty. Import photos, videos or files.");
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item == null) continue;
            String mime = item.optString("mime");
            LinearLayout r = a.row(body,
                mime.startsWith("image") ? "camera"
                    : mime.startsWith("video") ? "play" : "folder",
                MainActivity.VIOLET, item.optString("name"),
                mime + " · " + (item.optLong("size") / 1024) + " KB · "
                    + fmtTs(item.optLong("ts")),
                i == items.length() - 1);
            r.setOnClickListener(v -> showVaultItem(a, item));
        }
        final Dialog[] dlg = new Dialog[1];
        a.iosButton(body, "Import photos / videos / files",
            MainActivity.VIOLET, Color.WHITE, () -> {
                Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .setType("*/*")
                    .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                    .addCategory(Intent.CATEGORY_OPENABLE);
                try {
                    Vault.pickerPending = true;
                    Vault.touch();
                    a.startActivityForResult(pick, REQ_VAULT_IMPORT);
                    if (dlg[0] != null) dlg[0].dismiss();
                } catch (Exception e) { a.toast(e.getMessage()); }
            });
        a.iosButton(body, "Change PIN", MainActivity.CARD,
            MainActivity.LABEL, () -> showVaultChangePin(a));
        a.iosButton(body, "Lock vault now", MainActivity.CARD,
            MainActivity.RED, () -> {
                Vault.lock();
                if (dlg[0] != null) dlg[0].dismiss();
                a.toast("Vault locked");
            });
        dlg[0] = a.bottomSheet("Vault", body);
    }
    static void showVaultChangePin(MainActivity a) {
        LinearLayout body = body(a);
        EditText oldPin = pinInput(a, body, "Current PIN");
        EditText newPin = pinInput(a, body, "New PIN (at least 4 digits)");
        final Dialog[] dlg = new Dialog[1];
        a.iosButton(body, "Change PIN", MainActivity.VIOLET, Color.WHITE,
            () -> a.bg(() -> {
                boolean okOld = Vault.verifyPin(a,
                    oldPin.getText().toString());
                boolean okNew = okOld && Vault.setPin(a,
                    newPin.getText().toString());
                a.ui.post(() -> {
                    a.toast(okNew ? "PIN changed"
                        : okOld ? "New PIN too short" : "Wrong current PIN");
                    if (okNew && dlg[0] != null) dlg[0].dismiss();
                });
                return new JSONObject().put("ok", okNew);
            }));
        dlg[0] = a.bottomSheet("Change vault PIN", body);
    }
    static void showVaultItem(MainActivity a, JSONObject item) {
        String mime = item.optString("mime");
        String id = item.optString("id");
        LinearLayout body = body(a);
        note(a, body, item.optString("name") + " · " + mime);
        final Dialog[] dlg = new Dialog[1];
        if (mime.startsWith("image")) {
            ImageView iv = new ImageView(a);
            iv.setAdjustViewBounds(true);
            iv.setMaxHeight(a.dp(420));
            body.addView(iv);
            new Thread(() -> {
                try {
                    byte[] data = Vault.readItem(a, id);
                    Bitmap bmp = BitmapFactory.decodeByteArray(
                        data, 0, data.length);
                    a.ui.post(() -> iv.setImageBitmap(bmp));
                } catch (Exception e) {
                    a.ui.post(() -> a.toast(e.getMessage()));
                }
            }).start();
        } else if (mime.startsWith("video")) {
            VideoView vv = new VideoView(a);
            vv.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, a.dp(280)));
            body.addView(vv);
            new Thread(() -> {
                try {
                    String ext = ".mp4";
                    String name = item.optString("name");
                    int dot = name.lastIndexOf('.');
                    if (dot > 0) ext = name.substring(dot);
                    File tmp = Vault.decryptToCache(a, id, ext);
                    vaultPreviewFile = tmp;
                    a.ui.post(() -> {
                        vv.setVideoPath(tmp.getPath());
                        vv.setMediaController(new MediaController(a));
                        vv.start();
                    });
                } catch (Exception e) {
                    a.ui.post(() -> a.toast(e.getMessage()));
                }
            }).start();
        } else {
            note(a, body, "Preview is available for photos and videos. "
                + "Export to open this file in another app.");
        }
        a.iosButton(body, "Export to Download/KatBridgeVaultExport",
            MainActivity.CARD, MainActivity.LABEL, () -> {
                android.app.AlertDialog.Builder b =
                    new android.app.AlertDialog.Builder(a)
                    .setTitle("Export from vault?")
                    .setMessage("The exported copy will NOT be encrypted.")
                    .setPositiveButton("Export", (d, w) -> a.bg(() -> {
                        JSONObject r = Vault.export(a, id);
                        a.ui.post(() -> a.toast(r.optBoolean("ok")
                            ? "Exported to " + r.optString("path")
                            : r.optString("error")));
                        return r;
                    }))
                    .setNegativeButton("Cancel", null);
                a.showDialog(b);
            });
        a.iosButton(body, "Delete from vault", MainActivity.CARD,
            MainActivity.RED, () -> {
                android.app.AlertDialog.Builder b =
                    new android.app.AlertDialog.Builder(a)
                    .setTitle("Delete from vault?")
                    .setMessage("This permanently deletes the encrypted "
                        + "copy. There is no undo.")
                    .setPositiveButton("Delete", (d, w) -> a.bg(() -> {
                        JSONObject r = Vault.delete(a, id);
                        a.ui.post(() -> {
                            if (dlg[0] != null) dlg[0].dismiss();
                            a.toast("Deleted from vault");
                        });
                        return r;
                    }))
                    .setNegativeButton("Cancel", null);
                a.showDialog(b);
            });
        dlg[0] = a.bottomSheet("Vault item", body);
        dlg[0].setOnDismissListener(d -> {
            a.openDialogs.remove(dlg[0]);
            if (vaultPreviewFile != null) {
                vaultPreviewFile.delete();
                vaultPreviewFile = null;
            }
        });
    }
    static boolean handleVaultResult(MainActivity a, int req, int result,
            Intent data) {
        if (true) return VaultUi.handleResult(a, req, result, data);
        if (req != REQ_VAULT_IMPORT) return false;
        Vault.pickerPending = false;
        if (result != MainActivity.RESULT_OK || data == null) {
            a.toast("Vault import cancelled");
            if (Vault.isUnlocked()) showVaultContents(a);
            return true;
        }
        Vault.touch();
        // Keep read access alive for the background import thread.
        try {
            int flags = data.getFlags()
                & Intent.FLAG_GRANT_READ_URI_PERMISSION;
            if (data.getData() != null)
                a.getContentResolver().takePersistableUriPermission(
                    data.getData(), flags);
        } catch (Exception ignored) {}
        List<Uri> uris = new ArrayList<>();
        if (data.getClipData() != null)
            for (int i = 0; i < data.getClipData().getItemCount(); i++)
                uris.add(data.getClipData().getItemAt(i).getUri());
        else if (data.getData() != null) uris.add(data.getData());
        if (uris.isEmpty()) return true;
        a.toast("Encrypting into vault…");
        new Thread(() -> {
            int done = 0; StringBuilder errors = new StringBuilder();
            for (Uri uri : uris) {
                try {
                    JSONObject r = Vault.importUri(a, uri);
                    if (r.optBoolean("ok")) done++;
                    else errors.append(r.optString("error")).append("; ");
                } catch (Exception e) {
                    errors.append(String.valueOf(e.getMessage()))
                        .append("; ");
                }
            }
            final int d = done; final String err = errors.toString();
            a.ui.post(() -> {
                a.toast(d > 0 ? d + " item(s) secured in vault"
                        + (err.isEmpty() ? "" : " — failed: " + err)
                    : "Import failed: " + err);
                if (Vault.isUnlocked()) showVaultContents(a);
            });
        }).start();
        return true;
    }
}
