package com.kat.bridge;
import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

// Full-control accessibility service: tap / swipe / text / keys / screen dump.
// Only reachable through BridgeService, which only accepts Tailscale clients.
public class KatAccessibilityService extends AccessibilityService {
    public static volatile KatAccessibilityService instance;
    // Last foreground app seen (v4.8 screen-aware composer context).
    public static volatile String lastForegroundPackage = "";

    protected void onServiceConnected() {
        instance = this;
        // v5.7.1: register read-aloud from accessibility too — it is
        // rebound by the system after an update even when BridgeService
        // was killed by the install and not yet restarted.
        try { ClipboardReadAloud.register(getApplicationContext()); }
        catch (Throwable ignored) {}
    }
    public void onAccessibilityEvent(AccessibilityEvent e) {
        try {
            // v5.7.9 copy-only read-aloud pill: Muse's copy menu is a
            // native popup, so a click on its Copy item (or a Copied
            // notification/toast) is a reliable copy signal even
            // though message bubbles themselves are custom-rendered.
            if (e != null && e.getPackageName() != null) {
                String epkg = e.getPackageName().toString();
                int et = e.getEventType();
                boolean inMuse = ClipboardReadAloud.MUSE_PACKAGE.equals(epkg)
                    || ClipboardReadAloud.MUSE_PACKAGE.equals(lastForegroundPackage);
                if (inMuse && (et == AccessibilityEvent.TYPE_VIEW_CLICKED
                        || et == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED)) {
                    java.util.List<CharSequence> texts = new java.util.ArrayList<>();
                    if (e.getText() != null) texts.addAll(e.getText());
                    if (e.getContentDescription() != null)
                        texts.add(e.getContentDescription());
                    try {
                        AccessibilityNodeInfo src = e.getSource();
                        if (src != null) {
                            if (src.getText() != null) texts.add(src.getText());
                            if (src.getContentDescription() != null)
                                texts.add(src.getContentDescription());
                        }
                    } catch (Throwable ignored) {}
                    for (CharSequence cs : texts) {
                        if (cs == null) continue;
                        String t = cs.toString().trim().toLowerCase(java.util.Locale.ROOT);
                        if (t.equals("copy") || t.equals("copy text")
                                || t.equals("copy message") || t.equals("copied")
                                || t.equals("copied to clipboard")
                                || t.startsWith("copied ")) {
                            ClipboardReadAloud.onAccessibilityCopySignal(
                                getApplicationContext(),
                                et == AccessibilityEvent.TYPE_VIEW_CLICKED
                                    ? "accessibility_copy_click"
                                    : "accessibility_copied_notice");
                            break;
                        }
                    }
                }
            }
            if (e != null
                    && e.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                    && e.getPackageName() != null) {
                String pkg = e.getPackageName().toString();
                String cls = e.getClassName() == null ? ""
                    : e.getClassName().toString();
                // Ignore our own overlay/app, system UI shells, the
                // keyboard, and non-fullscreen popup/menu/dialog
                // windows (e.g. Muse's long-press copy menu): none of
                // those means he left the app underneath. Treating
                // them as foreground changes made the Read aloud pill
                // vanish before it could be tapped (v5.7.1 bug).
                // Muse itself always counts, whatever its window flags.
                boolean transientWindow = !pkg.equals(ClipboardReadAloud.MUSE_PACKAGE)
                    && (!e.isFullScreen()
                    || cls.contains("PopupWindow")
                    || cls.contains("PopupMenu")
                    || cls.contains("Dialog"));
                boolean transientPackage = pkg.equals("com.kat.bridge")
                    || pkg.equals("com.android.systemui")
                    || pkg.equals("android")
                    || pkg.contains("inputmethod")
                    || pkg.contains("keyboard");
                // v5.7.3: keyboard show/hide is a window event too —
                // let the Read aloud pill lift/return immediately.
                try { ClipboardReadAloud.onWindowEvent(
                    getApplicationContext()); }
                catch (Throwable ignored) {}
                if (!transientWindow && !transientPackage) {
                    lastForegroundPackage = pkg;
                    try { ClipboardReadAloud.onForegroundChanged(
                        getApplicationContext(), pkg); }
                    catch (Throwable ignored) {}
                }
            }
        } catch (Exception ignored) {}
    }

    // Screen context for a floating-composer message: foreground
    // package + human label + visible text summary. Password fields
    // are always excluded; text is deduped and capped. Captured
    // BEFORE the composer overlay opens so it describes his screen,
    // not the composer.
    public JSONObject screenContext() throws Exception {
        JSONObject o = new JSONObject();
        AccessibilityNodeInfo root = getRootInActiveWindow();
        String pkg = "";
        if (root != null && root.getPackageName() != null)
            pkg = root.getPackageName().toString();
        if (pkg.isEmpty() || pkg.equals("com.kat.bridge"))
            pkg = lastForegroundPackage;
        o.put("foregroundPackage", pkg);
        String label = pkg;
        try {
            android.content.pm.PackageManager pm = getPackageManager();
            label = pm.getApplicationLabel(
                pm.getApplicationInfo(pkg, 0)).toString();
        } catch (Exception ignored) {}
        if (pkg.toLowerCase().contains("launcher")) label = "Home screen";
        o.put("foregroundLabel", label);
        java.util.LinkedHashSet<String> seen = new java.util.LinkedHashSet<>();
        StringBuilder sb = new StringBuilder();
        if (root != null) collectText(root, seen, sb, 0);
        String text = sb.toString().trim();
        if (text.length() > MessageQueue.MAX_SCREEN)
            text = text.substring(0, MessageQueue.MAX_SCREEN);
        o.put("screenText", text);
        return o;
    }

    void collectText(AccessibilityNodeInfo node,
            java.util.LinkedHashSet<String> seen, StringBuilder sb, int depth) {
        if (node == null || depth > 16 || sb.length() > MessageQueue.MAX_SCREEN)
            return;
        if (node.isPassword()) return; // never capture password fields
        Rect r = new Rect(); node.getBoundsInScreen(r);
        if (r.width() > 0 && r.height() > 0) {
            CharSequence t = node.getText();
            if (t == null || t.length() == 0) t = node.getContentDescription();
            if (t != null) {
                String s = t.toString().trim().replaceAll("\\s+", " ");
                if (s.length() >= 2 && s.length() <= 200 && seen.add(s)) {
                    if (sb.length() > 0) sb.append(" · ");
                    sb.append(s);
                }
            }
        }
        for (int i = 0; i < node.getChildCount(); i++)
            collectText(node.getChild(i), seen, sb, depth + 1);
    }
    public void onInterrupt() {}
    public boolean onUnbind(android.content.Intent i) { instance = null; return super.onUnbind(i); }
    public void onDestroy() { instance = null; super.onDestroy(); }

    static JSONObject err(String m) throws Exception {
        return new JSONObject().put("ok", false).put("error", m);
    }
    static KatAccessibilityService need() { return instance; }

    boolean gesture(Path path, long durationMs) {
        GestureDescription g = new GestureDescription.Builder()
            .addStroke(new GestureDescription.StrokeDescription(path, 0, Math.max(50, durationMs)))
            .build();
        final CountDownLatch latch = new CountDownLatch(1);
        final boolean[] result = {false};
        boolean dispatched = dispatchGesture(g, new GestureResultCallback() {
            public void onCompleted(GestureDescription gd) { result[0] = true; latch.countDown(); }
            public void onCancelled(GestureDescription gd) { latch.countDown(); }
        }, null);
        if (!dispatched) return false;
        try { latch.await(3, TimeUnit.SECONDS); } catch (Exception ignored) {}
        return result[0];
    }
    public JSONObject tap(double x, double y) throws Exception {
        Path p = new Path(); p.moveTo((float) x, (float) y);
        boolean ok = gesture(p, 80);
        return new JSONObject().put("ok", ok).put("x", x).put("y", y)
            .put("error", ok ? JSONObject.NULL : "gesture cancelled");
    }
    public JSONObject swipe(double x1, double y1, double x2, double y2, long ms) throws Exception {
        Path p = new Path(); p.moveTo((float) x1, (float) y1); p.lineTo((float) x2, (float) y2);
        boolean ok = gesture(p, Math.min(Math.max(ms, 50), 3000));
        return new JSONObject().put("ok", ok)
            .put("error", ok ? JSONObject.NULL : "gesture cancelled");
    }
    public JSONObject key(String action) throws Exception {
        int code;
        switch (action == null ? "" : action.toLowerCase()) {
            case "back": code = GLOBAL_ACTION_BACK; break;
            case "home": code = GLOBAL_ACTION_HOME; break;
            case "recents": code = GLOBAL_ACTION_RECENTS; break;
            case "notifications": code = GLOBAL_ACTION_NOTIFICATIONS; break;
            case "quicksettings": case "quick_settings": code = GLOBAL_ACTION_QUICK_SETTINGS; break;
            case "lock":
                if (Build.VERSION.SDK_INT < 28) return err("lock needs Android 9+");
                code = GLOBAL_ACTION_LOCK_SCREEN; break;
            case "screenshot":
                if (Build.VERSION.SDK_INT < 28) return err("screenshot action needs Android 9+");
                code = GLOBAL_ACTION_TAKE_SCREENSHOT; break;
            default: return err("unknown key action: " + action
                + " (back|home|recents|notifications|quicksettings|lock|screenshot)");
        }
        boolean ok = performGlobalAction(code);
        return new JSONObject().put("ok", ok).put("action", action);
    }
    public boolean volumeKey(boolean up) {
        int code = up ? android.view.KeyEvent.KEYCODE_VOLUME_UP
                      : android.view.KeyEvent.KEYCODE_VOLUME_DOWN;
        long now = android.os.SystemClock.uptimeMillis();
        boolean a = dispatchKeyEvent(new android.view.KeyEvent(now, now,
            android.view.KeyEvent.ACTION_DOWN, code, 0));
        boolean b = dispatchKeyEvent(new android.view.KeyEvent(now, now,
            android.view.KeyEvent.ACTION_UP, code, 0));
        return a && b;
    }
    AccessibilityNodeInfo findEditable(AccessibilityNodeInfo node, int depth) {
        if (node == null || depth > 14) return null;
        if (node.isEditable() && node.isFocused()) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo r = findEditable(node.getChild(i), depth + 1);
            if (r != null) return r;
        }
        return null;
    }
    public JSONObject setText(String text) throws Exception {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return err("no active window");
        AccessibilityNodeInfo target = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        if (target == null || !target.isEditable()) target = findEditable(root, 0);
        if (target == null) return err("no focused text field — tap a text field first");
        Bundle args = new Bundle();
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
        if (target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args))
            return new JSONObject().put("ok", true).put("via", "set_text");
        // Fallback: clipboard + paste
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("katbridge", text));
            if (target.performAction(AccessibilityNodeInfo.ACTION_PASTE))
                return new JSONObject().put("ok", true).put("via", "paste");
        } catch (Exception ignored) {}
        return err("set text failed");
    }
    public JSONObject screen() throws Exception {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return err("no active window");
        JSONArray nodes = new JSONArray();
        int[] count = {0};
        dump(root, nodes, count, 0);
        JSONObject o = new JSONObject().put("ok", true)
            .put("package", root.getPackageName() != null ? root.getPackageName().toString() : JSONObject.NULL)
            .put("count", nodes.length()).put("nodes", nodes);
        if (count[0] >= 300) o.put("truncated", true);
        return o;
    }
    void dump(AccessibilityNodeInfo node, JSONArray out, int[] count, int depth) throws Exception {
        if (node == null || count[0] >= 300 || depth > 16) return;
        Rect r = new Rect(); node.getBoundsInScreen(r);
        CharSequence text = node.getText(), desc = node.getContentDescription();
        boolean interesting = (text != null && text.length() > 0)
            || (desc != null && desc.length() > 0)
            || node.isClickable() || node.isEditable() || node.isScrollable();
        if (interesting && r.width() > 0 && r.height() > 0) {
            JSONObject n = new JSONObject();
            if (text != null && text.length() > 0) n.put("text", text.toString());
            if (desc != null && desc.length() > 0) n.put("desc", desc.toString());
            if (node.getClassName() != null) n.put("class", node.getClassName().toString());
            if (node.getViewIdResourceName() != null) n.put("id", node.getViewIdResourceName());
            n.put("bounds", new JSONArray().put(r.left).put(r.top).put(r.right).put(r.bottom));
            n.put("center", new JSONArray().put(r.centerX()).put(r.centerY()));
            if (node.isClickable()) n.put("clickable", true);
            if (node.isEditable()) n.put("editable", true);
            if (node.isFocused()) n.put("focused", true);
            if (node.isScrollable()) n.put("scrollable", true);
            if (node.isChecked()) n.put("checked", true);
            out.put(n); count[0]++;
        }
        for (int i = 0; i < node.getChildCount(); i++)
            dump(node.getChild(i), out, count, depth + 1);
    }
}
