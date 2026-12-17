package dev.nxnative.android;
// The per-game settings measured on the Moto G100 (assets/g100-perfis.tsv): the driver, console mode, frame rate cap, Use fast cores, CPU boost and host switches
// measured on that phone (Snapdragon 870, Adreno 650, Android 12). Defaults only: a game's own choice in its Game settings still wins. The table counts on any phone
// whose SoC carries the Adreno 650 (here: the Snapdragon 865, 865+ and 870, Qualcomm's SM8250 family, platform "kona"), so other phones keep the launcher's own
// defaults and upstream's behaviour (GameActivity.settingsEnv, PerfHint, G100Driver). Hooks: GpuDriver.selected, ScreenMode.mode, Prefs.recCap, Prefs.pinThreads,
// Prefs.cpuBoost, GameActivity (the environment), GameSettings (the row that says the profile is in use).

import android.content.Context;
import android.os.Build;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class G100Profile {
    private G100Profile() {}

    /** Qualcomm's SoC models with the Adreno 650: Snapdragon 865 (SM8250), 865+ (SM8250-AB) and 870 (SM8250-AC, the Moto G100's) */
    static final String[] SOCS = {"SM8250", "SM8250-AB", "SM8250-AC"};
    static final String PLATFORM = "kona";   // ro.board.platform of the same family
    private static Map<String, Map<String, String>> table;
    private static Boolean here;
    private static String why = "";

    /** Whether this phone's GPU is the Adreno 650 the profiles were measured on (by its SoC; known at once, without a GL or Vulkan context) */
    static synchronized boolean here() {
        if (here == null) {
            String soc = Build.VERSION.SDK_INT >= 31 ? Build.SOC_MODEL : "";
            String plat = sysprop("ro.board.platform");
            boolean socHit = false;
            if (soc != null) for (String m : SOCS) if (m.equalsIgnoreCase(soc.trim())) socHit = true;
            boolean platHit = PLATFORM.equalsIgnoreCase(plat) || PLATFORM.equalsIgnoreCase(Build.BOARD) || PLATFORM.equalsIgnoreCase(Build.HARDWARE);
            here = socHit || platHit;
            why = "SoC " + soc + ", platform " + plat + (here ? ": Adreno 650" : ": not an Adreno 650");
            android.util.Log.i("peanuts", "Adreno 650 profiles: " + why);
        }
        return here;
    }
    /** What here() went by, for the log */
    static String why() { here(); return why; }

    private static String sysprop(String key) {
        try {
            Object v = Class.forName("android.os.SystemProperties").getMethod("get", String.class).invoke(null, key);
            if (v instanceof String && !((String) v).isEmpty()) return (String) v;
        } catch (Throwable ignored) {}
        try {
            Process pr = new ProcessBuilder("getprop", key).redirectErrorStream(true).start();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(pr.getInputStream(), StandardCharsets.UTF_8))) {
                String l = r.readLine();
                return l == null ? "" : l.trim();
            } finally { pr.destroy(); }
        } catch (Throwable ignored) {}
        return "";
    }

    private static synchronized Map<String, Map<String, String>> table(Context c) {
        if (table != null) return table;
        Map<String, Map<String, String>> t = new HashMap<>();
        if (here()) {
            try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getAssets().open("g100-perfis.tsv"), StandardCharsets.UTF_8))) {
                for (String l; (l = r.readLine()) != null; ) {
                    l = l.trim();
                    if (l.isEmpty() || l.startsWith("#")) continue;
                    String[] f = l.split("\\s+");
                    Map<String, String> row = new LinkedHashMap<>();
                    for (int i = 1; i < f.length; i++) {
                        int eq = f[i].indexOf('=');
                        if (eq > 0) row.put(f[i].substring(0, eq), f[i].substring(eq + 1));
                    }
                    t.put(f[0].toUpperCase(java.util.Locale.ROOT), row);
                }
            } catch (Exception e) {
                android.util.Log.w("peanuts", "Adreno 650 profiles: not read: " + e);
            }
        }
        table = t;
        return t;
    }

    /** The game's row, empty when there is none or this phone has no Adreno 650 */
    static Map<String, String> row(Context c, String titleId) {
        if (titleId == null) return Collections.emptyMap();
        Map<String, String> r = table(c).get(titleId.toUpperCase(java.util.Locale.ROOT));
        return r == null ? Collections.emptyMap() : r;
    }
    static String get(Context c, String titleId, String key) { return row(c, titleId).get(key); }
    static boolean has(Context c, String titleId) { return !row(c, titleId).isEmpty(); }

    /** on / off as a Boolean, null when the row does not say */
    static Boolean bool(Context c, String titleId, String key) {
        String v = get(c, titleId, key);
        return "on".equals(v) ? Boolean.TRUE : "off".equals(v) ? Boolean.FALSE : null;
    }

    /** 0 docked, 1 handheld, -1 when the row does not say */
    static int mode(Context c, String titleId) {
        String v = get(c, titleId, "mode");
        return "handheld".equals(v) ? 1 : "docked".equals(v) ? 0 : -1;
    }

    /** The row's host switches, KEY=VALUE, in the table's order */
    static List<String> env(Context c, String titleId) {
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, String> e : row(c, titleId).entrySet())
            if (e.getKey().startsWith("env.") && e.getKey().length() > 4) out.add(e.getKey().substring(4) + "=" + e.getValue());
        return out;
    }

    /** The row as one line, for the log and the game's page */
    static String summary(Context c, String titleId) {
        StringBuilder s = new StringBuilder();
        for (Map.Entry<String, String> e : row(c, titleId).entrySet()) {
            if (s.length() > 0) s.append(", ");
            s.append(e.getKey().startsWith("env.") ? e.getKey().substring(4) : e.getKey()).append(' ').append(e.getValue());
        }
        return s.toString();
    }
}
