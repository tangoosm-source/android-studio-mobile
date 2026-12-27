package com.example.androidstudio;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

public class HttpDownloader {

    public interface Progress {
        void onProgress(long downloaded, long total);
    }

    public interface Done {
        void onDone(File file, boolean ok, String error);
    }

    /** Basit HTTP(S) indirici. UI thread'inden çağır, kendi thread'inde çalışır. */
    public static void download(String urlStr, File dest, Progress p, Done done) {
        new Thread(() -> {
            try {
                dest.getParentFile().mkdirs();
                URL url = new URL(urlStr);
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(60000);
                conn.setInstanceFollowRedirects(true);
                conn.setRequestProperty("User-Agent", "AndroidStudio-Mobile/1.0");
                conn.connect();

                int code = conn.getResponseCode();
                if (code != 200) {
                    done.onDone(null, false, "HTTP " + code + " " + conn.getResponseMessage());
                    return;
                }

                long total = conn.getContentLengthLong();
                try (InputStream in = conn.getInputStream();
                     FileOutputStream out = new FileOutputStream(dest)) {
                    byte[] buf = new byte[8192];
                    long sum = 0;
                    int n;
                    long lastReport = 0;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                        sum += n;
                        if (p != null && (sum - lastReport) > 256 * 1024) {
                            p.onProgress(sum, total);
                            lastReport = sum;
                        }
                    }
                    if (p != null) p.onProgress(sum, total);
                }
                done.onDone(dest, true, null);
            } catch (Exception e) {
                done.onDone(null, false, e.getMessage());
            }
        }).start();
    }
}
