package com.kat.bridge;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;
// v5.0 outline vector icons (review/preview: 20-22dp, 1.7 stroke, round
// caps, no emoji/font glyphs). Drawn on a 24-unit grid, Lucide-style.
public class Icons extends View {
    String name; int color; int sizeDp;
    final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    public Icons(Context c, String name, int color, int sizeDp) {
        super(c); this.name = name; this.color = color; this.sizeDp = sizeDp;
        setContentDescription(name);
    }
    public void setColor(int c) { color = c; invalidate(); }
    protected void onMeasure(int w, int h) {
        int s = Math.round(sizeDp * getResources().getDisplayMetrics().density);
        setMeasuredDimension(s, s);
    }
    float u(float v) { return v / 24f * getWidth(); }
    void line(Canvas c, float x1,float y1,float x2,float y2){ c.drawLine(u(x1),u(y1),u(x2),u(y2),p); }
    void rect(Canvas c,float x,float y,float w,float h,float r){
        c.drawRoundRect(new RectF(u(x),u(y),u(x+w),u(y+h)),u(r),u(r),p); }
    void circ(Canvas c,float x,float y,float r){ c.drawCircle(u(x),u(y),u(r),p); }
    void path(Canvas c,float... pts){ Path pa=new Path(); pa.moveTo(u(pts[0]),u(pts[1]));
        for(int i=2;i<pts.length;i+=2) pa.lineTo(u(pts[i]),u(pts[i+1])); c.drawPath(pa,p); }
    void arc(Canvas c,float x,float y,float w,float h,float st,float sw){
        c.drawArc(new RectF(u(x),u(y),u(x+w),u(y+h)),st,sw,false,p); }
    protected void onDraw(Canvas c) {
        float d = getResources().getDisplayMetrics().density;
        p.setStyle(Paint.Style.STROKE); p.setColor(color);
        p.setStrokeWidth(1.7f * d * sizeDp / 22f);
        p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeJoin(Paint.Join.ROUND);
        switch (name == null ? "" : name) {
            case "home": path(c,3,11,12,3,21,11); path(c,5,9.5f,5,21,19,21,19,9.5f); path(c,9.5f,21,9.5f,15,14.5f,15,14.5f,21); break;
            case "devices": rect(c,7,2.5f,10,19,2); line(c,10.5f,18.5f,13.5f,18.5f); break;
            case "today": rect(c,3,5,18,16,2); line(c,3,10,21,10); line(c,8,3,8,7); line(c,16,3,16,7); circ(c,12,15.5f,1.6f); break;
            case "activity": path(c,3,12,7,12,10,5,14,19,17,12,21,12); break;
            case "settings": {
                // Real gear: toothed outline + hub. (The old circle +
                // rays read as a sun / theme toggle.)
                Path gear = new Path();
                for (int i = 0; i < 8; i++) {
                    double a = i * Math.PI / 4;
                    double[] angs = {a - 0.32, a - 0.16, a + 0.16, a + 0.32};
                    double[] rads = {6.4, 9.2, 9.2, 6.4};
                    for (int k = 0; k < 4; k++) {
                        float x = 12 + (float) Math.cos(angs[k]) * (float) rads[k];
                        float y = 12 + (float) Math.sin(angs[k]) * (float) rads[k];
                        if (i == 0 && k == 0) gear.moveTo(u(x), u(y));
                        else gear.lineTo(u(x), u(y));
                    }
                }
                gear.close();
                c.drawPath(gear, p);
                circ(c,12,12,3.1f);
                break; }
            case "bluetooth":
                path(c,7,7,17,17,12,22,12,2,17,7,7,17); break;
            case "search": circ(c,11,11,7); line(c,16.5f,16.5f,21,21); break;
            case "message": path(c,21,15,21,5,3,5,3,15,8,15,8,20,13,15,21,15); break;
            case "focus": circ(c,12,12,9); circ(c,12,12,5); circ(c,12,12,1.2f); break;
            case "note": path(c,6,3,15,3,19,7,19,21,6,21,6,3); path(c,15,3,15,7,19,7); line(c,9,12,16,12); line(c,9,16,14,16); break;
            case "wallet": rect(c,3,6,18,13,2); path(c,3,10,16,10,16,6); circ(c,17,14.5f,1.2f); break;
            case "moon": arc(c,5,3,15,18,55,250); path(c,17.5f,4.5f,12,12,17.5f,19.5f); break;
            case "salah": path(c,4,21,4,12,12,5,20,12,20,21); path(c,9.5f,21,9.5f,15,12,12.5f,14.5f,15,14.5f,21); line(c,12,5,12,2.5f); break;
            case "clock": circ(c,12,12,9); path(c,12,7,12,12,15.5f,14); break;
            case "screen": rect(c,3,4,18,13,2); line(c,9,21,15,21); line(c,12,17,12,21); break;
            case "pc": rect(c,3,4,18,12,2); line(c,8,20,16,20); line(c,12,16,12,20); break;
            case "wifi": arc(c,3,6,18,14,-140,100); arc(c,6,9.5f,12,10,-140,100); circ(c,12,17.5f,1.2f); break;
            case "sliders": line(c,5,7,19,7); circ(c,9,7,2.2f); line(c,5,12,19,12); circ(c,15,12,2.2f); line(c,5,17,19,17); circ(c,8,17,2.2f); break;
            case "pen": path(c,4,20,5,15,16.5f,3.5f,20.5f,7.5f,9,19,4,20); break;
            case "x": line(c,6,6,18,18); line(c,18,6,6,18); break;
            case "check": path(c,4,12.5f,9.5f,18,20,6); break;
            case "shield": path(c,12,3,19,5.5f,19,12,12,21,5,12,5,5.5f,12,3); path(c,9,12,11.2f,14.2f,15.5f,9.5f); break;
            case "pause": line(c,9,5,9,19); line(c,15,5,15,19); break;
            case "play": path(c,7,4.5f,19,12,7,19.5f,7,4.5f); break;
            case "chev": path(c,9,5,16,12,9,19); break;
            case "back": path(c,15,5,8,12,15,19); break;
            case "bell": path(c,6,16,6,10,12,4,18,10,18,16,20,18,4,18,6,16); arc(c,9.5f,18,5,4,0,180); break;
            case "torch": path(c,9,3,15,3,14,8,10,8,9,3); rect(c,10,8,4,13,1.5f); break;
            case "sound": path(c,4,10,8,10,13,5,13,19,8,14,4,14,4,10); arc(c,14,8,6,8,-60,120); break;
            case "copy": rect(c,9,9,11,11,2); path(c,5,15,5,5,15,5); break;
            case "chart": line(c,4,20,20,20); line(c,7,20,7,13); line(c,12,20,12,8); line(c,17,20,17,11); break;
            case "bolt": path(c,13,2.5f,5,13.5f,11,13.5f,10,21.5f,19,10,12.5f,10,13,2.5f); break;
            case "drop": path(c,12,3,6.5f,12,12,21,17.5f,12,12,3); break;
            case "layers": path(c,12,3,21,8,12,13,3,8,12,3); path(c,3,13,12,18,21,13); break;
            case "send": path(c,21,3,10,14); path(c,21,3,14,21,10,14,3,10,21,3); break;
            case "phone": path(c,5,4,9,4,11,9,8.5f,11,15.5f,18,18,15,20,17,20,21,4,21,4,4,5,4); break;
            case "lock": rect(c,5,11,14,10,2); arc(c,8,4,8,10,180,180); circ(c,12,16,1.4f); break;
            case "sun": circ(c,12,12,4);
                for(int i=0;i<8;i++){ double a=i*Math.PI/4;
                    line(c,12+(float)Math.cos(a)*6.5f,12+(float)Math.sin(a)*6.5f,
                           12+(float)Math.cos(a)*9.5f,12+(float)Math.sin(a)*9.5f);} break;
            case "battery": rect(c,3,8,16,9,2); line(c,21.5f,11,21.5f,14); line(c,6.5f,12.5f,13,12.5f); break;
            case "folder": path(c,3,7,9,7,11,9.5f,21,9.5f,21,19,3,19,3,7); break;
            case "clipboard": rect(c,6,4.5f,12,17,2); rect(c,9,2.5f,6,4,1); line(c,9.5f,11,14.5f,11); line(c,9.5f,15,13,15); break;
            case "heart": path(c,12,20,4.5f,13,4.5f,8,8,4.8f,12,8,16,4.8f,19.5f,8,19.5f,13,12,20); break;
            case "vibrate": rect(c,8,4,8,16,2); line(c,3.5f,9,3.5f,15); line(c,20.5f,9,20.5f,15); break;
            case "camera": rect(c,3,7,18,13,2); circ(c,12,13.5f,3.5f); path(c,8,7,9.5f,4.5f,14.5f,4.5f,16,7); break;
            case "mail": rect(c,3,5.5f,18,13,2); path(c,3.5f,7,12,13,20.5f,7); break;
            case "location": path(c,12,21,5.5f,13.5f,5.5f,9,12,3.5f,18.5f,9,18.5f,13.5f,12,21); circ(c,12,9.5f,2.6f); break;
            case "steps": circ(c,9,7,3); circ(c,16,15,3); break;
            case "power": arc(c,6,6,12,13,-60,300); line(c,12,3,12,11); break;
            case "refresh": arc(c,5,5,14,14,-40,290); path(c,19,4,19,9,14,9); break;
            case "trash": line(c,4,7,20,7); path(c,6,7,7,20,17,20,18,7); path(c,9.5f,7,9.5f,4,14.5f,4,14.5f,7); break;
            case "plus": line(c,12,5,12,19); line(c,5,12,19,12); break;
            case "list": line(c,9,6,20,6); line(c,9,12,20,12); line(c,9,18,20,18); circ(c,4.5f,6,1); circ(c,4.5f,12,1); circ(c,4.5f,18,1); break;
            case "routine": arc(c,4.5f,4.5f,15,15,30,300); path(c,19.5f,3.5f,19.5f,8.5f,14.5f,8.5f); path(c,12,8,12,12,15,14); break;
            case "eye": path(c,2.5f,12,7,5.5f,12,5.5f,17,5.5f,21.5f,12,17,18.5f,12,18.5f,7,18.5f,2.5f,12); circ(c,12,12,3); break;
            default: circ(c,12,12,9); line(c,12,11,12,16); circ(c,12,8,0.8f); break;
        }
    }
    // Map legacy glyph/emoji row markers to outline icons by title first.
    public static String forRow(String glyph, String title) {
        String t = title == null ? "" : title.toLowerCase();
        if (t.contains("salah") || t.contains("prayer")) return "salah";
        if (t.contains("weather")) return "sun";
        if (t.contains("note")) return "note";
        if (t.contains("expense") || t.contains("wallet")) return "wallet";
        if (t.contains("habit") || t.contains("gym")) return "heart";
        if (t.contains("clipboard")) return "clipboard";
        if (t.contains("file") || t.contains("storage")) return "folder";
        if (t.contains("battery")) return "battery";
        if (t.contains("speak") || t.contains("voice")) return "sound";
        if (t.contains("torch") || t.contains("flashlight") || t.contains("strobe") || t.contains("sos")) return "torch";
        if (t.contains("pc") || t.contains("computer")) return "pc";
        if (t.contains("privacy") || t.contains("autonomy") || t.contains("permission")) return "shield";
        if (t.contains("bluetooth")) return "bluetooth";
        if (t.contains("wi-fi") || t.contains("wifi")) return "wifi";
        if (t.contains("tailscale")) return "layers";
        if (t.contains("settings") || t.contains("token")) return "settings";
        if (t.contains("brightness")) return "sun";
        if (t.contains("volume") || t.contains("mute")) return "sound";
        if (t.contains("calendar")) return "today";
        if (t.contains("contact")) return "message";
        if (t.contains("shutdown") || t.contains("restart pc")) return "power";
        if (t.contains("find my pc") || t.contains("wake-on-lan") || t.contains("mac address")) return "pc";
        if (t.contains("charging")) return "bolt";
        if (t.contains("quiet") || t.contains("emergency")) return "moon";
        if (t.contains("capabilit")) return "sliders";
        if (t.contains("remote access") || t.contains("pause catherine") || t.contains("resume remote")) return "shield";
        if (t.contains("bridge service") || t.contains("start") || t.contains("stop")) return "power";
        if (t.contains("copy")) return "copy";
        if (t.contains("do not disturb") || t.contains("focus") || t.contains("sleep") || t.contains("dnd")) return "moon";
        if (t.contains("ring") || t.contains("call")) return "phone";
        if (t.contains("lock")) return "lock";
        if (t.contains("wake") || t.contains("screen")) return "screen";
        if (t.contains("volume") || t.contains("media") || t.contains("track") || t.contains("play") || t.contains("pause")) return "play";
        if (t.contains("water")) return "drop";
        if (t.contains("medicine")) return "heart";
        if (t.contains("reminder") || t.contains("alarm") || t.contains("timer") || t.contains("interval") || t.contains("times")) return "clock";
        if (t.contains("usage") || t.contains("chart")) return "chart";
        if (t.contains("location")) return "location";
        if (t.contains("steps")) return "steps";
        if (t.contains("screenshot") || t.contains("camera")) return "camera";
        if (t.contains("notification") || t.contains("mirror")) return "bell";
        if (t.contains("sms") || t.contains("message")) return "message";
        if (t.contains("accessibility")) return "eye";
        if (t.contains("vibrate")) return "vibrate";
        if (t.contains("task")) return "check";
        if (t.contains("routine")) return "routine";
        if (t.contains("update")) return "refresh";
        if (t.contains("about") || t.contains("version")) return "info";
        return "info";
    }
}
