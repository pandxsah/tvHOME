package com.pandxsah.tvhome;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Bing Picture of the Day as a scene (idea from Couch TV, MIT): downloaded at most every 6 hours into
 * the app's cache, so it adds nothing to the APK. Until the first one arrives the Night scene shows.
 */
final class BingDaily {
    private BingDaily() { }

    private static volatile boolean busy;

    static File file(Context c) { return new File(c.getCacheDir(), "bing-daily.jpg"); }

    static Bitmap load(File f, int w, int h) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getPath(), o);
            int s = 1;
            while (o.outWidth / (s * 2) >= w && o.outHeight / (s * 2) >= h) s *= 2;
            o = new BitmapFactory.Options();
            o.inSampleSize = s;
            return BitmapFactory.decodeFile(f.getPath(), o);
        } catch (Exception e) {
            return null;
        }
    }

    /** Fetches a new picture if the saved one is older than 6 hours; runs {@code done} on the UI thread if it changed. */
    static void refreshAsync(Context c, Runnable done) {
        final Context app = c.getApplicationContext();
        final File f = file(app);
        if (busy || (f.exists() && System.currentTimeMillis() - f.lastModified() < 6 * 3600_000L)) return;
        busy = true;
        new Thread(() -> {
            try {
                String js = new String(get("https://www.bing.com/HPImageArchive.aspx?format=js&idx=0&n=1&mkt=en-IN", 256 * 1024), "UTF-8");
                String path = new JSONObject(js).getJSONArray("images").getJSONObject(0).getString("urlbase");
                byte[] jpg = get("https://www.bing.com" + path + "_1920x1080.jpg", 6 * 1024 * 1024);
                if (BitmapFactory.decodeByteArray(jpg, 0, jpg.length, new BitmapFactory.Options()) == null) return;
                File tmp = new File(f.getPath() + ".tmp");
                FileOutputStream out = new FileOutputStream(tmp);
                try { out.write(jpg); } finally { out.close(); }
                if (tmp.renameTo(f) && done != null) new Handler(Looper.getMainLooper()).post(done);
            } catch (Exception ignored) {
                // no network: keep the old picture (or Night) and try again next time
            } finally {
                busy = false;
            }
        }, "tvhome-bing").start();
    }

    private static byte[] get(String url, int cap) throws Exception {
        HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
        try {
            con.setConnectTimeout(8000);
            con.setReadTimeout(15000);
            if (con.getResponseCode() != 200) throw new Exception("HTTP " + con.getResponseCode());
            InputStream in = con.getInputStream();
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            try {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) != -1) {
                    if (b.size() + n > cap) throw new Exception("Too large");
                    b.write(buf, 0, n);
                }
            } finally {
                in.close();
            }
            return b.toByteArray();
        } finally {
            con.disconnect();
        }
    }
}
