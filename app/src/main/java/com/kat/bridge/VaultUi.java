package com.kat.bridge;
import android.app.Dialog;
import android.content.Intent;
import android.graphics.*;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.view.*;
import android.widget.*;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.text.SimpleDateFormat;
import java.util.*;

// v5.5 Vault as a full Safe Folder: gallery grid with decrypted
// thumbnails, folders, multi-select, search/sort, rename/details,
// swipe viewer with zoom, video controls, document preview,
// move-to-vault with optional delete-original. English only.
public class VaultUi {
    static String folder = "";        // "" = All
    static String query = "";
    static String sort = "date";      // date|name|size|type
    static final LinkedHashSet<String> selected = new LinkedHashSet<>();
    static final Map<String, Bitmap> thumbs = new HashMap<>();
    static List<Uri> pendingImport = null;
    static File previewFile = null;

    static String fmtSize(long b) {
        if (b < 1024) return b + " B";
        if (b < 1024 * 1024) return (b / 1024) + " KB";
        if (b < 1024L * 1024 * 1024)
            return String.format(Locale.US, "%.1f MB", b / 1048576.0);
        return String.format(Locale.US, "%.2f GB", b / 1073741824.0);
    }
    static String fmtDur(long ms) {
        long s = ms / 1000;
        return String.format(Locale.US, "%d:%02d", s / 60, s % 60);
    }
    static String fmtTs(long ts) {
        return ts <= 0 ? "" : new SimpleDateFormat("dd MMM yyyy, h:mm a",
            Locale.US).format(new Date(ts));
    }
    static List<JSONObject> items(MainActivity a) {
        List<JSONObject> out = new ArrayList<>();
        JSONArray arr = Vault.list(a);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            if (!folder.isEmpty() && !folder.equals(o.optString("folder")))
                continue;
            if (!query.isEmpty() && !o.optString("name").toLowerCase()
                    .contains(query.toLowerCase())) continue;
            out.add(o);
        }
        Comparator<JSONObject> cmp;
        switch (sort) {
            case "name": cmp = Comparator.comparing(
                o -> o.optString("name").toLowerCase()); break;
            case "size": cmp = (x, y) -> Long.compare(
                y.optLong("size"), x.optLong("size")); break;
            case "type": cmp = Comparator.comparing(
                o -> o.optString("mime")); break;
            default: cmp = (x, y) -> Long.compare(
                y.optLong("ts"), x.optLong("ts"));
        }
        out.sort(cmp);
        return out;
    }
    static TextView chip(MainActivity a, LinearLayout parent, String text,
            boolean active, Runnable act) {
        TextView t = a.tv(text, 13, active ? Color.WHITE : MainActivity.LABEL,
            "sans-serif-medium");
        t.setBackground(Shadcn.surface(a,
            active ? MainActivity.VIOLET : Shadcn.SECONDARY, 999,
            MainActivity.BORDER));
        t.setPadding(a.dp(12), a.dp(7), a.dp(12), a.dp(7));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = a.dp(8); lp.topMargin = a.dp(6);
        lp.bottomMargin = a.dp(6);
        t.setLayoutParams(lp);
        t.setOnClickListener(v -> act.run());
        parent.addView(t);
        return t;
    }
    static LinearLayout chipRow(MainActivity a, LinearLayout body) {
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        HorizontalScrollView hsv = new HorizontalScrollView(a);
        hsv.setHorizontalScrollBarEnabled(false);
        hsv.addView(row);
        body.addView(hsv);
        return row;
    }

    static void show(MainActivity a) {
        if (!Vault.isUnlocked()) { V8Ui.showVault(a); return; }
        Vault.touch();
        LinearLayout body = V8Ui.body(a);
        final Dialog[] dlg = new Dialog[1];
        Runnable rebuild = () -> {
            if (dlg[0] != null) dlg[0].dismiss();
            show(a);
        };
        JSONArray all = Vault.list(a);
        V8Ui.note(a, body, all.length() + " item(s) · "
            + fmtSize(Vault.storageUsed(a)) + " encrypted on this phone · "
            + "auto-locks after 2 minutes or in background.");
        // Search
        EditText search = a.dialogInput(query.isEmpty() ? null : query,
            "Search in vault");
        LinearLayout.LayoutParams slp =
            (LinearLayout.LayoutParams) search.getLayoutParams();
        slp.leftMargin = 0; slp.rightMargin = 0;
        body.addView(search);
        final LinearLayout[] resultsBox = new LinearLayout[1];
        final Runnable[] renderResults = new Runnable[1];
        search.addTextChangedListener(new android.text.TextWatcher() {
            public void afterTextChanged(android.text.Editable e) {
                // v5.6 live search: re-render only the results
                // container per keystroke; input keeps focus.
                query = e.toString().trim();
                if (renderResults[0] != null) renderResults[0].run();
            }
            public void beforeTextChanged(CharSequence c, int s, int n,
                    int af) {}
            public void onTextChanged(CharSequence c, int s, int b,
                    int n) {}
        });
        search.setOnEditorActionListener((v, act, ev) -> {
            query = search.getText().toString().trim();
            rebuild.run();
            return true;
        });
        // Folders
        LinearLayout folders = chipRow(a, body);
        chip(a, folders, "All", folder.isEmpty(),
            () -> { folder = ""; rebuild.run(); });
        for (String f : Vault.folders(a)) {
            final String ff = f;
            chip(a, folders, ff, folder.equals(ff),
                () -> { folder = ff; rebuild.run(); });
        }
        chip(a, folders, "+ New folder", false, () -> newFolder(a, rebuild));
        // Sort
        LinearLayout sorts = chipRow(a, body);
        for (String[] s : new String[][]{{"date", "Newest"},
                {"name", "Name"}, {"size", "Size"}, {"type", "Type"}}) {
            final String key = s[0];
            chip(a, sorts, s[1], sort.equals(key),
                () -> { sort = key; rebuild.run(); });
        }
        resultsBox[0] = V8Ui.body(a);
        body.addView(resultsBox[0]);
        renderResults[0] = () -> {
            LinearLayout box = resultsBox[0];
            box.removeAllViews();
            List<JSONObject> list = items(a);
            if (!selected.isEmpty()) selectionBar(a, box, rebuild);
            if (list.isEmpty()) {
                V8Ui.note(a, box, all.length() == 0
                    ? "Vault is empty. Move photos, videos or documents "
                        + "here and they stay encrypted, hidden from "
                        + "other apps."
                    : "Nothing matches here. Try another folder or search.");
            } else {
                grid(a, box, list, rebuild);
            }
        };
        renderResults[0].run();
        a.iosButton(body, "Move to vault (photos / videos / files)",
            MainActivity.VIOLET, Color.WHITE, () -> {
                Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .setType("*/*")
                    .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                    .addCategory(Intent.CATEGORY_OPENABLE);
                try {
                    Vault.pickerPending = true;
                    Vault.touch();
                    a.startActivityForResult(pick, V8Ui.REQ_VAULT_IMPORT);
                    if (dlg[0] != null) dlg[0].dismiss();
                } catch (Exception e) { a.toast(e.getMessage()); }
            });
        a.iosButton(body, "Change PIN", MainActivity.CARD,
            MainActivity.LABEL, () -> V8Ui.showVaultChangePin(a));
        a.iosButton(body, "Lock vault now", MainActivity.CARD,
            MainActivity.RED, () -> {
                Vault.lock();
                selected.clear();
                if (dlg[0] != null) dlg[0].dismiss();
                a.toast("Vault locked");
            });
        dlg[0] = a.bottomSheet("Vault", body);
    }
    static void newFolder(MainActivity a, Runnable rebuild) {
        LinearLayout body = V8Ui.body(a);
        EditText name = a.dialogInput(null, "Folder name");
        LinearLayout.LayoutParams lp =
            (LinearLayout.LayoutParams) name.getLayoutParams();
        lp.leftMargin = 0; lp.rightMargin = 0;
        body.addView(name);
        final Dialog[] dlg = new Dialog[1];
        a.iosButton(body, "Create folder", MainActivity.VIOLET, Color.WHITE,
            () -> {
                if (Vault.addFolder(a, name.getText().toString())) {
                    folder = name.getText().toString().trim();
                    if (dlg[0] != null) dlg[0].dismiss();
                    rebuild.run();
                } else a.toast("Folder name empty");
            });
        dlg[0] = a.bottomSheet("New vault folder", body);
    }
    static void selectionBar(MainActivity a, LinearLayout body,
            Runnable rebuild) {
        V8Ui.note(a, body, selected.size() + " selected");
        LinearLayout row = chipRow(a, body);
        chip(a, row, "Export", false, () -> confirm(a,
            "Export " + selected.size() + " item(s)?",
            "Exported copies in Download/KatBridgeVaultExport will NOT "
                + "be encrypted.", "Export", () -> a.bg(() -> {
                JSONObject r = Vault.exportMany(a,
                    new LinkedHashSet<>(selected));
                a.ui.post(() -> {
                    a.toast(r.optInt("exported") + " exported");
                    selected.clear(); rebuild.run();
                });
                return r;
            })));
        chip(a, row, "Share", false, () -> share(a,
            new LinkedHashSet<>(selected)));
        chip(a, row, "Move", false, () -> moveDialog(a,
            new LinkedHashSet<>(selected), rebuild));
        chip(a, row, "Delete", false, () -> confirm(a,
            "Delete " + selected.size() + " item(s)?",
            "Encrypted copies are permanently deleted. No undo.",
            "Delete", () -> a.bg(() -> {
                JSONObject r = Vault.deleteMany(a,
                    new LinkedHashSet<>(selected));
                a.ui.post(() -> {
                    a.toast(r.optInt("removed") + " deleted");
                    selected.clear(); rebuild.run();
                });
                return r;
            })));
        chip(a, row, "Clear", false, () -> {
            selected.clear(); rebuild.run();
        });
    }
    static void confirm(MainActivity a, String title, String msg,
            String ok, Runnable act) {
        a.showDialog(new android.app.AlertDialog.Builder(a)
            .setTitle(title).setMessage(msg)
            .setPositiveButton(ok, (d, w) -> act.run())
            .setNegativeButton("Cancel", null));
    }
    static void moveDialog(MainActivity a, Set<String> ids,
            Runnable rebuild) {
        LinearLayout body = V8Ui.body(a);
        final Dialog[] dlg = new Dialog[1];
        List<String> targets = new ArrayList<>();
        targets.add("");
        targets.addAll(Vault.folders(a));
        for (String t : targets) {
            final String target = t;
            a.iosButton(body, t.isEmpty() ? "All (no folder)" : t,
                MainActivity.CARD, MainActivity.LABEL, () -> a.bg(() -> {
                    JSONObject r = Vault.move(a, ids, target);
                    a.ui.post(() -> {
                        if (dlg[0] != null) dlg[0].dismiss();
                        a.toast("Moved " + r.optInt("changed") + " item(s)");
                        selected.clear(); rebuild.run();
                    });
                    return r;
                }));
        }
        a.iosButton(body, "+ New folder and move", MainActivity.VIOLET,
            Color.WHITE, () -> {
                if (dlg[0] != null) dlg[0].dismiss();
                newFolder(a, () -> a.bg(() -> {
                    JSONObject r = Vault.move(a, ids, folder);
                    a.ui.post(() -> { selected.clear(); show(a); });
                    return r;
                }));
            });
        dlg[0] = a.bottomSheet("Move to folder", body);
    }
    static void share(MainActivity a, Set<String> ids) {
        a.toast("Preparing share (decrypted copy)…");
        new Thread(() -> {
            try {
                ArrayList<Uri> uris = new ArrayList<>();
                String mime = "*/*";
                JSONArray arr = Vault.list(a);
                Map<String, JSONObject> byId = new HashMap<>();
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o != null) byId.put(o.optString("id"), o);
                }
                for (String id : ids) {
                    JSONObject o = byId.get(id);
                    if (o == null) continue;
                    File f = Vault.decryptForShare(a, id,
                        o.optString("name"));
                    uris.add(KatFileProvider.uriForShare(a, f));
                    mime = o.optString("mime", "*/*");
                }
                if (uris.isEmpty()) throw new Exception("nothing to share");
                Intent send = new Intent(uris.size() == 1
                    ? Intent.ACTION_SEND : Intent.ACTION_SEND_MULTIPLE);
                send.setType(uris.size() == 1 ? mime : "*/*");
                if (uris.size() == 1) send.putExtra(Intent.EXTRA_STREAM,
                    uris.get(0));
                else send.putParcelableArrayListExtra(Intent.EXTRA_STREAM,
                    uris);
                send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                Intent chooser = Intent.createChooser(send,
                    "Share from vault (not encrypted)");
                chooser.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                a.ui.post(() -> {
                    try { a.startActivity(chooser); }
                    catch (Exception e) { a.toast(e.getMessage()); }
                });
            } catch (Exception e) {
                a.ui.post(() -> a.toast("Share failed: " + e.getMessage()));
            }
        }).start();
    }
    static void grid(MainActivity a, LinearLayout body,
            List<JSONObject> list, Runnable rebuild) {
        int cols = 3;
        for (int i = 0; i < list.size(); i += cols) {
            LinearLayout row = new LinearLayout(a);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int j = i; j < Math.min(i + cols, list.size()); j++) {
                row.addView(tile(a, list.get(j), list, rebuild));
            }
            for (int j = Math.min(i + cols, list.size()); j < i + cols; j++) {
                View spacer = new View(a);
                spacer.setLayoutParams(new LinearLayout.LayoutParams(
                    0, 1, 1f));
                row.addView(spacer);
            }
            body.addView(row);
        }
        V8Ui.note(a, body, "Tap to open · long-press to select");
    }
    static View tile(MainActivity a, JSONObject item,
            List<JSONObject> list, Runnable rebuild) {
        String id = item.optString("id");
        String mime = item.optString("mime");
        boolean isSel = selected.contains(id);
        FrameLayout tile = new FrameLayout(a);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            0, a.dp(132), 1f);
        lp.setMargins(a.dp(4), a.dp(4), a.dp(4), a.dp(4));
        tile.setLayoutParams(lp);
        tile.setBackground(Shadcn.surface(a, Shadcn.CARD, 12,
            isSel ? MainActivity.VIOLET : MainActivity.BORDER));
        tile.setClipToOutline(true);
        ImageView iv = new ImageView(a);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        tile.addView(iv, new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, a.dp(96)));
        TextView label = a.tv(item.optString("name"), 11,
            MainActivity.LABEL, "sans-serif-medium");
        label.setMaxLines(1);
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        FrameLayout.LayoutParams llp = new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        llp.setMargins(a.dp(8), 0, a.dp(8), a.dp(20));
        tile.addView(label, llp);
        TextView sub = a.tv(fmtSize(item.optLong("size")), 10,
            MainActivity.LABEL2, "sans-serif");
        FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        slp.setMargins(a.dp(8), 0, a.dp(8), a.dp(6));
        tile.addView(sub, slp);
        if (mime.startsWith("video")) {
            long d = item.optLong("durationMs");
            TextView badge = a.tv("▶ " + (d > 0 ? fmtDur(d) : "video"),
                11, Color.WHITE, "sans-serif-medium");
            badge.setBackground(Shadcn.surface(a, 0xAA000000, 999, 0));
            badge.setPadding(a.dp(8), a.dp(3), a.dp(8), a.dp(3));
            FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.END);
            blp.setMargins(0, 0, a.dp(6), a.dp(40));
            tile.addView(badge, blp);
        }
        if (isSel) {
            TextView check = a.tv("✓", 16, Color.WHITE, "sans-serif-medium");
            check.setGravity(Gravity.CENTER);
            check.setBackground(Shadcn.surface(a, MainActivity.VIOLET,
                999, 0));
            FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                a.dp(26), a.dp(26), Gravity.TOP | Gravity.END);
            clp.setMargins(0, a.dp(6), a.dp(6), 0);
            tile.addView(check, clp);
        }
        if (mime.startsWith("image") || mime.startsWith("video")) {
            Bitmap cached = thumbs.get(id);
            if (cached != null) iv.setImageBitmap(cached);
            else loadThumb(a, item, iv);
        } else {
            TextView ext = a.tv(extOf(item.optString("name")), 18,
                MainActivity.LABEL2, "sans-serif-medium");
            ext.setGravity(Gravity.CENTER);
            tile.addView(ext, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, a.dp(96)));
        }
        tile.setOnClickListener(v -> {
            Vault.touch();
            if (!selected.isEmpty()) {
                if (isSel) selected.remove(id); else selected.add(id);
                rebuild.run();
            } else viewer(a, list, list.indexOf(item), rebuild);
        });
        tile.setOnLongClickListener(v -> {
            if (isSel) selected.remove(id); else selected.add(id);
            rebuild.run();
            return true;
        });
        return tile;
    }
    static String extOf(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(dot + 1).toUpperCase(Locale.US)
            : "FILE";
    }
    static void loadThumb(MainActivity a, JSONObject item, ImageView iv) {
        String id = item.optString("id");
        String mime = item.optString("mime");
        new Thread(() -> {
            try {
                Bitmap bmp = null;
                if (mime.startsWith("image")) {
                    byte[] data = Vault.readItem(a, id);
                    BitmapFactory.Options o = new BitmapFactory.Options();
                    o.inJustDecodeBounds = true;
                    BitmapFactory.decodeByteArray(data, 0, data.length, o);
                    o.inSampleSize = Math.max(1,
                        Math.max(o.outWidth, o.outHeight) / 320);
                    o.inJustDecodeBounds = false;
                    bmp = BitmapFactory.decodeByteArray(data, 0,
                        data.length, o);
                } else {
                    File tmp = Vault.decryptToCache(a, id, ".mp4");
                    MediaMetadataRetriever r = new MediaMetadataRetriever();
                    try {
                        r.setDataSource(tmp.getPath());
                        bmp = r.getFrameAtTime(1000000,
                            MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                    } finally {
                        try { r.release(); } catch (Exception ignored) {}
                        tmp.delete();
                    }
                }
                if (bmp != null) {
                    thumbs.put(id, bmp);
                    final Bitmap b = bmp;
                    a.ui.post(() -> iv.setImageBitmap(b));
                }
            } catch (Exception ignored) {}
        }).start();
    }
    static void viewer(MainActivity a, List<JSONObject> list, int index,
            Runnable rebuild) {
        if (index < 0 || index >= list.size()) return;
        JSONObject item = list.get(index);
        String id = item.optString("id");
        String mime = item.optString("mime");
        LinearLayout body = V8Ui.body(a);
        V8Ui.note(a, body, item.optString("name") + " · "
            + fmtSize(item.optLong("size")) + " · "
            + fmtTs(item.optLong("ts"))
            + (item.optString("folder").isEmpty() ? ""
                : " · " + item.optString("folder")));
        final Dialog[] dlg = new Dialog[1];
        if (mime.startsWith("image")) {
            ImageView iv = new ImageView(a);
            iv.setAdjustViewBounds(true);
            iv.setMaxHeight(a.dp(460));
            body.addView(iv);
            // v5.6: pinch to zoom, drag to pan when zoomed,
            // horizontal swipe (unzoomed) for previous/next.
            final float[] scale = {1f};
            final float[] down = new float[2];
            final float[] trans = new float[2];
            android.view.ScaleGestureDetector pinch =
                new android.view.ScaleGestureDetector(a,
                    new android.view.ScaleGestureDetector
                        .SimpleOnScaleGestureListener() {
                        public boolean onScale(
                                android.view.ScaleGestureDetector d) {
                            scale[0] = Math.max(1f, Math.min(5f,
                                scale[0] * d.getScaleFactor()));
                            iv.setScaleX(scale[0]);
                            iv.setScaleY(scale[0]);
                            if (scale[0] <= 1f) {
                                trans[0] = 0; trans[1] = 0;
                                iv.setTranslationX(0);
                                iv.setTranslationY(0);
                            }
                            return true;
                        }
                    });
            iv.setOnTouchListener((v, ev) -> {
                pinch.onTouchEvent(ev);
                switch (ev.getActionMasked()) {
                    case android.view.MotionEvent.ACTION_DOWN:
                        down[0] = ev.getX(); down[1] = ev.getY();
                        return true;
                    case android.view.MotionEvent.ACTION_MOVE:
                        if (scale[0] > 1f && ev.getPointerCount() == 1) {
                            iv.setTranslationX(trans[0]
                                + ev.getX() - down[0]);
                            iv.setTranslationY(trans[1]
                                + ev.getY() - down[1]);
                        }
                        return true;
                    case android.view.MotionEvent.ACTION_UP:
                        float dx = ev.getX() - down[0];
                        float dy = ev.getY() - down[1];
                        if (scale[0] > 1f) {
                            trans[0] = iv.getTranslationX();
                            trans[1] = iv.getTranslationY();
                        } else if (Math.abs(dx) > a.dp(70)
                                && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                            if (dlg[0] != null) dlg[0].dismiss();
                            viewer(a, list, index + (dx < 0 ? 1 : -1),
                                rebuild);
                        } else if (Math.abs(dx) < a.dp(10)
                                && Math.abs(dy) < a.dp(10)) {
                            scale[0] = scale[0] > 1f ? 1f : 2.2f;
                            trans[0] = 0; trans[1] = 0;
                            iv.animate().scaleX(scale[0])
                                .scaleY(scale[0]).translationX(0)
                                .translationY(0).setDuration(200).start();
                        }
                        return true;
                    default:
                        return true;
                }
            });
            V8Ui.note(a, body,
                "Pinch to zoom · drag to pan · swipe for next/previous");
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
                LinearLayout.LayoutParams.MATCH_PARENT, a.dp(300)));
            body.addView(vv);
            new Thread(() -> {
                try {
                    String ext = ".mp4";
                    String name = item.optString("name");
                    int dot = name.lastIndexOf('.');
                    if (dot > 0) ext = name.substring(dot);
                    File tmp = Vault.decryptToCache(a, id, ext);
                    previewFile = tmp;
                    a.ui.post(() -> {
                        vv.setVideoPath(tmp.getPath());
                        vv.setMediaController(new MediaController(a));
                        vv.start();
                    });
                } catch (Exception e) {
                    a.ui.post(() -> a.toast(e.getMessage()));
                }
            }).start();
        } else if (mime.startsWith("text") || mime.contains("json")
                || item.optString("name").toLowerCase().endsWith(".md")) {
            TextView tv = a.tv("Loading…", 13, MainActivity.LABEL,
                "monospace");
            tv.setPadding(0, a.dp(6), 0, a.dp(10));
            body.addView(tv);
            new Thread(() -> {
                try {
                    byte[] data = Vault.readItem(a, id);
                    String text = new String(data, 0,
                        Math.min(data.length, 20000),
                        java.nio.charset.StandardCharsets.UTF_8);
                    a.ui.post(() -> tv.setText(text));
                } catch (Exception e) {
                    a.ui.post(() -> tv.setText(e.getMessage()));
                }
            }).start();
        } else if (mime.equals("application/pdf")) {
            ImageView iv = new ImageView(a);
            iv.setAdjustViewBounds(true);
            iv.setMaxHeight(a.dp(460));
            body.addView(iv);
            V8Ui.note(a, body, "First page preview. Export to open "
                + "the full PDF.");
            new Thread(() -> {
                try {
                    File tmp = Vault.decryptToCache(a, id, ".pdf");
                    previewFile = tmp;
                    android.graphics.pdf.PdfRenderer renderer =
                        new android.graphics.pdf.PdfRenderer(
                            android.os.ParcelFileDescriptor.open(tmp,
                                android.os.ParcelFileDescriptor
                                    .MODE_READ_ONLY));
                    android.graphics.pdf.PdfRenderer.Page page =
                        renderer.openPage(0);
                    Bitmap bmp = Bitmap.createBitmap(page.getWidth() * 2,
                        page.getHeight() * 2, Bitmap.Config.ARGB_8888);
                    bmp.eraseColor(Color.WHITE);
                    page.render(bmp, null, null,
                        android.graphics.pdf.PdfRenderer.Page
                            .RENDER_MODE_FOR_DISPLAY);
                    page.close(); renderer.close();
                    a.ui.post(() -> iv.setImageBitmap(bmp));
                } catch (Exception e) {
                    a.ui.post(() -> a.toast("PDF preview failed: "
                        + e.getMessage()));
                }
            }).start();
        } else {
            V8Ui.note(a, body, "No in-vault preview for this type. "
                + "Export or share to open it in another app.");
        }
        LinearLayout nav = chipRow(a, body);
        chip(a, nav, "← Previous", false, () -> {
            if (dlg[0] != null) dlg[0].dismiss();
            viewer(a, list, index - 1, rebuild);
        });
        chip(a, nav, (index + 1) + " / " + list.size(), false, () -> {});
        chip(a, nav, "Next →", false, () -> {
            if (dlg[0] != null) dlg[0].dismiss();
            viewer(a, list, index + 1, rebuild);
        });
        LinearLayout acts = chipRow(a, body);
        chip(a, acts, "Rename", false, () -> rename(a, item, rebuild));
        chip(a, acts, "Details", false, () -> details(a, item));
        chip(a, acts, "Move", false, () -> moveDialog(a,
            new LinkedHashSet<>(Collections.singletonList(id)), rebuild));
        chip(a, acts, "Export", false, () -> confirm(a, "Export?",
            "Exported copy will NOT be encrypted.", "Export",
            () -> a.bg(() -> {
                JSONObject r = Vault.export(a, id);
                a.ui.post(() -> a.toast(r.optBoolean("ok")
                    ? "Exported to " + r.optString("path")
                    : r.optString("error")));
                return r;
            })));
        chip(a, acts, "Share", false, () -> share(a,
            new LinkedHashSet<>(Collections.singletonList(id))));
        chip(a, acts, "Delete", false, () -> confirm(a,
            "Delete from vault?", "Permanently deletes the encrypted "
                + "copy. No undo.", "Delete", () -> a.bg(() -> {
                JSONObject r = Vault.delete(a, id);
                thumbs.remove(id);
                a.ui.post(() -> {
                    if (dlg[0] != null) dlg[0].dismiss();
                    a.toast("Deleted from vault");
                    rebuild.run();
                });
                return r;
            })));
        dlg[0] = a.bottomSheet("Vault item", body);
        dlg[0].setOnDismissListener(d -> {
            a.openDialogs.remove(dlg[0]);
            if (previewFile != null) {
                previewFile.delete();
                previewFile = null;
            }
        });
    }
    static void rename(MainActivity a, JSONObject item, Runnable rebuild) {
        LinearLayout body = V8Ui.body(a);
        EditText name = a.dialogInput(item.optString("name"), "New name");
        LinearLayout.LayoutParams lp =
            (LinearLayout.LayoutParams) name.getLayoutParams();
        lp.leftMargin = 0; lp.rightMargin = 0;
        body.addView(name);
        final Dialog[] dlg = new Dialog[1];
        a.iosButton(body, "Rename", MainActivity.VIOLET, Color.WHITE,
            () -> a.bg(() -> {
                JSONObject r = Vault.rename(a, item.optString("id"),
                    name.getText().toString());
                a.ui.post(() -> {
                    a.toast(r.optBoolean("ok") ? "Renamed"
                        : r.optString("error"));
                    if (dlg[0] != null) dlg[0].dismiss();
                    rebuild.run();
                });
                return r;
            }));
        dlg[0] = a.bottomSheet("Rename", body);
    }
    static void details(MainActivity a, JSONObject item) {
        LinearLayout body = V8Ui.body(a);
        String[][] rows = {
            {"Name", item.optString("name")},
            {"Type", item.optString("mime")},
            {"Size", fmtSize(item.optLong("size"))},
            {"Added", fmtTs(item.optLong("ts"))},
            {"Folder", item.optString("folder").isEmpty()
                ? "All (no folder)" : item.optString("folder")},
            {"Duration", item.optLong("durationMs") > 0
                ? fmtDur(item.optLong("durationMs")) : "—"},
            {"Encryption", "AES-256-GCM, Android Keystore"}};
        for (String[] r : rows)
            V8Ui.note(a, body, r[0] + ": " + r[1]);
        a.bottomSheet("Details", body);
    }
    // Picker result: ask folder + delete-original, then import.
    static boolean handleResult(MainActivity a, int req, int result,
            Intent data) {
        if (req != V8Ui.REQ_VAULT_IMPORT) return false;
        Vault.pickerPending = false;
        if (result != MainActivity.RESULT_OK || data == null) {
            a.toast("Vault import cancelled");
            if (Vault.isUnlocked()) show(a);
            return true;
        }
        Vault.touch();
        List<Uri> uris = new ArrayList<>();
        if (data.getClipData() != null)
            for (int i = 0; i < data.getClipData().getItemCount(); i++)
                uris.add(data.getClipData().getItemAt(i).getUri());
        else if (data.getData() != null) uris.add(data.getData());
        for (Uri uri : uris) {
            try {
                a.getContentResolver().takePersistableUriPermission(uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                        | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            } catch (Exception ignored) {}
        }
        if (uris.isEmpty()) return true;
        pendingImport = uris;
        LinearLayout body = V8Ui.body(a);
        V8Ui.note(a, body, "Move " + uris.size()
            + " item(s) into the vault. Choose a folder:");
        final String[] target = {folder};
        LinearLayout folders = chipRow(a, body);
        chip(a, folders, "All (no folder)", target[0].isEmpty(),
            () -> target[0] = "");
        for (String f : Vault.folders(a)) {
            final String ff = f;
            chip(a, folders, ff, target[0].equals(ff),
                () -> target[0] = ff);
        }
        CheckBox deleteOriginal = new CheckBox(a);
        deleteOriginal.setText("Delete originals after securing "
            + "(like Safe Folder move)");
        deleteOriginal.setTextColor(MainActivity.LABEL);
        body.addView(deleteOriginal);
        final Dialog[] dlg = new Dialog[1];
        a.iosButton(body, "Secure in vault", MainActivity.VIOLET,
            Color.WHITE, () -> {
                boolean del = deleteOriginal.isChecked();
                if (dlg[0] != null) dlg[0].dismiss();
                doImport(a, pendingImport, target[0], del);
                pendingImport = null;
            });
        a.iosButton(body, "Cancel", MainActivity.CARD,
            MainActivity.LABEL, () -> {
                pendingImport = null;
                if (dlg[0] != null) dlg[0].dismiss();
                if (Vault.isUnlocked()) show(a);
            });
        dlg[0] = a.bottomSheet("Move to vault", body);
        return true;
    }
    static void doImport(MainActivity a, List<Uri> uris, String target,
            boolean deleteOriginal) {
        a.toast("Encrypting into vault…");
        new Thread(() -> {
            int done = 0, deleted = 0;
            StringBuilder errors = new StringBuilder();
            for (Uri uri : uris) {
                try {
                    JSONObject r = Vault.importUri(a, uri, target);
                    if (r.optBoolean("ok")) {
                        done++;
                        if (deleteOriginal) {
                            try {
                                if (DocumentsContract.deleteDocument(
                                        a.getContentResolver(), uri))
                                    deleted++;
                                else errors.append("original kept for ")
                                    .append(Vault.displayName(a, uri))
                                    .append("; ");
                            } catch (Exception e) {
                                errors.append("original kept (")
                                    .append(e.getMessage()).append("); ");
                            }
                        }
                    } else errors.append(r.optString("error")).append("; ");
                } catch (Exception e) {
                    errors.append(String.valueOf(e.getMessage()))
                        .append("; ");
                }
            }
            final int d = done, del = deleted;
            final String err = errors.toString();
            a.ui.post(() -> {
                a.toast(d > 0 ? d + " secured in vault"
                        + (deleteOriginal ? ", " + del
                            + " original(s) deleted" : "")
                        + (err.isEmpty() ? "" : " — " + err)
                    : "Import failed: " + err);
                if (Vault.isUnlocked()) show(a);
            });
        }).start();
    }
}
