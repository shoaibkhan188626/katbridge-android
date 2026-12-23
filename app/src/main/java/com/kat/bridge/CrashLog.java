package com.kat.bridge;
import android.content.Context;
import android.os.Environment;
import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;

// Writes uncaught-exception stack traces to app-private storage and, if
// writable, /sdcard/Download/katbridge-crash.txt — so a crash on the
// phone is diagnosable without adb.
public class CrashLog {
    private static boolean installed = false;
    public static synchronized void install(final Context ctx) {
        if (installed) return;
        installed = true;
        final Context app = ctx.getApplicationContext();
        final Thread.UncaughtExceptionHandler prev =
            Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, e) -> {
            try {
                StringWriter sw = new StringWriter();
                e.printStackTrace(new PrintWriter(sw));
                String ts = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US)
                    .format(new Date());
                String text = ts + " thread=" + thread.getName() + "\n" + sw + "\n";
                try {
                    File f = new File(app.getFilesDir(), "crash.log");
                    try (FileWriter w = new FileWriter(f, true)) { w.write(text); }
                } catch (Exception ignored) {}
                try {
                    File dir = Environment.getExternalStoragePublicDirectory(
                        Environment.DIRECTORY_DOWNLOADS);
                    File f = new File(dir, "katbridge-crash.txt");
                    try (FileWriter w = new FileWriter(f, true)) { w.write(text); }
                } catch (Exception ignored) {}
            } catch (Exception ignored) {}
            if (prev != null) prev.uncaughtException(thread, e);
        });
    }
}
