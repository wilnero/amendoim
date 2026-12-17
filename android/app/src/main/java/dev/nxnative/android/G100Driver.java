package dev.nxnative.android;

// The Moto G100 build's bundled GPU driver (assets/drivers/bundled.zip, put there by build.gradle only with -PnxBundleDriver=<zip>): installed into
// gpu_drivers/ at the launcher's start on a phone with the Adreno 650 (G100Profile.here: Snapdragon 865/865+/870) when this APK's zip was not installed yet or its folder is gone, and picked as the app
// default when none is picked. A driver of the same name installed by hand stays until an APK with a different zip, or until it is removed.

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;

final class G100Driver {
    private G100Driver() {}

    static final String ASSET = "drivers/bundled.zip";

    /** Off the UI thread */
    static void ensureAsync(Context c) {
        if (!G100Profile.here()) return;
        Context app = c.getApplicationContext();
        new Thread(() -> ensure(app), "peanuts-g100-driver").start();
    }

    static synchronized void ensure(Context c) {
        try {
            String sha = digest(c);
            if (sha == null) return;   // an APK built without the driver
            SharedPreferences p = Prefs.of(c);
            String dir = p.getString("g100_bundled_dir", "");
            if (sha.equals(p.getString("g100_bundled_sha", "")) && !dir.isEmpty()) {
                for (GpuDriver.Info i : GpuDriver.installed(c)) if (i.dir.getName().equals(dir)) { pickIfNone(c, i); return; }
            }
            GpuDriver.Info i;
            try (InputStream in = c.getAssets().open(ASSET)) { i = GpuDriver.install(c, in, "Turnip_G100_dev"); }
            p.edit().putString("g100_bundled_sha", sha).putString("g100_bundled_dir", i.dir.getName()).commit();
            pickIfNone(c, i);
            Log.i("peanuts", "G100 bundled driver installed: " + i.dir.getName());
        } catch (Throwable e) {
            Log.w("peanuts", "G100 bundled driver: not installed: " + e);
        }
    }

    private static void pickIfNone(Context c, GpuDriver.Info i) {
        if (Prefs.of(c).getString("gpu_driver", "").isEmpty()) GpuDriver.select(c, i);
    }

    private static String digest(Context c) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = c.getAssets().open(ASSET)) {
            byte[] b = new byte[1 << 16];
            for (int n; (n = in.read(b)) > 0; ) md.update(b, 0, n);
        } catch (IOException e) { return null; }
        StringBuilder s = new StringBuilder();
        for (byte x : md.digest()) s.append(String.format("%02x", x));
        return s.toString();
    }
}
