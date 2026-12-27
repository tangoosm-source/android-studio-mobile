package com.example.androidstudio;

import android.content.Context;
import android.system.Os;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public class BootstrapManager {

    public static final String BOOTSTRAP_URL =
        "https://github.com/termux/termux-packages/releases/latest/download/bootstrap-aarch64.zip";

    public static final String TERMUX_PREFIX = "/data/data/com.termux/files/usr";
    public static final String TERMUX_CACHE  = "/data/data/com.termux/cache/apt";

    public interface Progress { void onProgress(String stage, int percent); }
    public interface Done { void onDone(boolean ok, String message); }

    public static File getPrefix(Context ctx) { return new File(ctx.getFilesDir(), "usr"); }
    public static File getHome(Context ctx)   { return new File(ctx.getFilesDir(), "home"); }
    public static File getBash(Context ctx)   { return new File(getPrefix(ctx), "bin/bash"); }

    public static boolean isInstalled(Context ctx) {
        File bash = getBash(ctx);
        File aptConf = new File(getPrefix(ctx), "etc/apt/apt.conf");
        File tree = new File(getPrefix(ctx), "bin/tree");  // test paketi
        return bash.exists() && bash.canExecute() && aptConf.exists();
    }

    public static void install(Context ctx, Progress progress, Done done) {
        new Thread(() -> {
            File prefix = getPrefix(ctx);
            File home = getHome(ctx);
            home.mkdirs();
            File zipFile = new File(ctx.getFilesDir(), "bootstrap.zip");

            try {
                progress.onProgress("İndiriliyor: bootstrap-aarch64.zip", 0);
                downloadBootstrap(zipFile, progress);

                progress.onProgress("Çıkarılıyor...", 40);
                if (prefix.exists()) deleteRecursive(prefix);
                prefix.mkdirs();
                extractZip(zipFile, prefix);

                progress.onProgress("İzinler ayarlanıyor...", 65);
                chmodAll(prefix);

                progress.onProgress("Symlink'ler uygulanıyor...", 72);
                applySymlinks(prefix);

                progress.onProgress("Shebang'ler düzeltiliyor...", 78);
                rewriteShebangs(prefix, prefix.getAbsolutePath());

                progress.onProgress("Prefix symlink hazırlanıyor...", 83);
                prepareAptDirs(prefix);

                progress.onProgress("pkg script düzeltiliyor...", 87);
                fixPkgScript(prefix);

                progress.onProgress("apt.conf yazılıyor...", 90);
                writeAptConf(prefix);

                progress.onProgress("apt update çalıştırılıyor...", 92);
                boolean updateOk = runAptUpdate(prefix, home, progress);

                progress.onProgress("Temizlik...", 99);
                zipFile.delete();

                progress.onProgress("Hazır", 100);
                done.onDone(true, updateOk ? "Bootstrap kuruldu" : "Bootstrap kuruldu (apt update başarısız, sonra tekrar denenebilir)");
            } catch (Exception e) {
                done.onDone(false, e.getMessage() == null ? e.toString() : e.getMessage());
            }
        }).start();
    }

    private static void downloadBootstrap(File dest, Progress progress) throws Exception {
        final Object lock = new Object();
        final boolean[] finished = {false};
        final boolean[] ok = {false};
        final String[] err = {null};

        HttpDownloader.download(BOOTSTRAP_URL, dest,
            (dl, total) -> {
                if (total > 0) {
                    int pct = (int) (dl * 38 / total);
                    progress.onProgress("İndiriliyor: " + (dl/1024/1024) + "/" + (total/1024/1024) + " MB", pct);
                }
            },
            (file, success, error) -> {
                synchronized (lock) {
                    finished[0] = true;
                    ok[0] = success;
                    err[0] = error;
                    lock.notifyAll();
                }
            });

        synchronized (lock) {
            while (!finished[0]) lock.wait(1000);
        }
        if (!ok[0]) throw new Exception("İndirme başarısız: " + err[0]);
    }

    private static void extractZip(File zipFile, File destDir) throws Exception {
        try (ZipInputStream zis = new ZipInputStream(new BufferedInputStream(new FileInputStream(zipFile)))) {
            ZipEntry entry;
            byte[] buf = new byte[8192];
            while ((entry = zis.getNextEntry()) != null) {
                File target = new File(destDir, entry.getName());
                String canonicalDest = destDir.getCanonicalPath();
                if (!target.getCanonicalPath().startsWith(canonicalDest)) {
                    throw new SecurityException("Zip slip: " + entry.getName());
                }
                if (entry.isDirectory()) target.mkdirs();
                else {
                    target.getParentFile().mkdirs();
                    try (FileOutputStream fos = new FileOutputStream(target)) {
                        int n;
                        while ((n = zis.read(buf)) > 0) fos.write(buf, 0, n);
                    }
                }
            }
        }
    }

    private static void chmodAll(File prefix) {
        walkDirs(prefix);
        chmodExec(new File(prefix, "bin"));
        chmodExec(new File(prefix, "libexec"));
    }

    private static void walkDirs(File dir) {
        if (!dir.isDirectory()) return;
        dir.setReadable(true, false);
        dir.setExecutable(true, false);
        File[] kids = dir.listFiles();
        if (kids != null) for (File k : kids) if (k.isDirectory()) walkDirs(k);
    }

    private static void chmodExec(File dir) {
        if (!dir.isDirectory()) return;
        File[] kids = dir.listFiles();
        if (kids == null) return;
        for (File f : kids) {
            if (f.isDirectory()) chmodExec(f);
            else if (isLikelyExecutable(f)) f.setExecutable(true, false);
        }
    }

    private static boolean isLikelyExecutable(File f) {
        try {
            if (f.length() < 4) return false;
            byte[] head = new byte[4];
            try (FileInputStream fis = new FileInputStream(f)) { fis.read(head); }
            if (head[0] == 0x7f && head[1] == 'E' && head[2] == 'L' && head[3] == 'F') return true;
            if (head[0] == '#' && head[1] == '!') return true;
        } catch (Exception ignored) {}
        return false;
    }

    private static void rewriteShebangs(File prefix, String newPrefix) {
        rewriteInDir(new File(prefix, "bin"), newPrefix);
        rewriteInDir(new File(prefix, "libexec"), newPrefix);
    }

    private static void rewriteInDir(File dir, String newPrefix) {
        if (!dir.isDirectory()) return;
        File[] kids = dir.listFiles();
        if (kids == null) return;
        for (File f : kids) {
            if (f.isDirectory()) { rewriteInDir(f, newPrefix); continue; }
            if (!f.canRead() || f.length() > 256 * 1024) continue;
            try {
                byte[] data = new byte[(int) f.length()];
                try (FileInputStream fis = new FileInputStream(f)) { fis.read(data); }
                String content = new String(data, StandardCharsets.UTF_8);

                int nl = content.indexOf('\n');
                String firstLine = nl > 0 ? content.substring(0, nl) : content;
                if (!firstLine.startsWith("#!")) continue;
                if (!firstLine.contains(TERMUX_PREFIX)) continue;

                String newFirst = firstLine.replace(TERMUX_PREFIX, newPrefix);
                String newContent = newFirst + (nl > 0 ? content.substring(nl) : "");

                try (FileOutputStream fos = new FileOutputStream(f)) {
                    fos.write(newContent.getBytes(StandardCharsets.UTF_8));
                }
                f.setExecutable(true, false);
            } catch (Exception ignored) {}
        }
    }

    private static void applySymlinks(File prefix) {
        File sfile = new File(prefix, "SYMLINKS.txt");
        if (!sfile.exists()) return;
        try {
            byte[] data = new byte[(int) sfile.length()];
            try (FileInputStream fis = new FileInputStream(sfile)) { fis.read(data); }
            String content = new String(data, StandardCharsets.UTF_8);
            for (String line : content.split("\n")) {
                line = line.trim();
                if (line.isEmpty()) continue;
                int idx = line.indexOf('←');
                if (idx <= 0) continue;
                String target = line.substring(0, idx);
                String linkName = line.substring(idx + 1);
                target = target.replace(TERMUX_PREFIX, prefix.getAbsolutePath());
                File link = new File(prefix, linkName);
                try {
                    if (link.exists() || isSymlink(link)) link.delete();
                    link.getParentFile().mkdirs();
                    Os.symlink(target, link.getAbsolutePath());
                } catch (Exception ignored) {}
            }
        } catch (Exception ignored) {}
    }

    private static boolean isSymlink(File f) {
        try { return !f.getCanonicalPath().equals(f.getAbsolutePath()); }
        catch (Exception e) { return false; }
    }

    private static void prepareAptDirs(File prefix) {
        new File(prefix, "var/lib/apt/lists/partial").mkdirs();
        new File(prefix, "var/cache/apt/archives/partial").mkdirs();

        // Termux prefix symlink: $PREFIX/data/data/com.termux/files/usr -> $PREFIX
        File sym = new File(prefix, "data/data/com.termux/files/usr");
        try {
            sym.getParentFile().mkdirs();
            if (sym.exists() || isSymlink(sym)) sym.delete();
            Os.symlink(prefix.getAbsolutePath(), sym.getAbsolutePath());
        } catch (Exception ignored) {}
    }

    private static void fixPkgScript(File prefix) {
        File pkg = new File(prefix, "bin/pkg");
        if (!pkg.exists()) return;
        try {
            byte[] data = new byte[(int) pkg.length()];
            try (FileInputStream fis = new FileInputStream(pkg)) { fis.read(data); }
            String content = new String(data, StandardCharsets.UTF_8);

            String newPrefix = prefix.getAbsolutePath();
            content = content.replace(TERMUX_PREFIX, newPrefix);
            content = content.replace(TERMUX_CACHE, newPrefix + "/var/cache/apt");

            try (FileOutputStream fos = new FileOutputStream(pkg)) {
                fos.write(content.getBytes(StandardCharsets.UTF_8));
            }
            pkg.setExecutable(true, false);
        } catch (Exception ignored) {}
    }

    private static void writeAptConf(File prefix) {
        String p = prefix.getAbsolutePath();
        String conf =
            "Dir \"" + p + "/\";\n" +
            "Dir::Etc \"" + p + "/etc/apt\";\n" +
            "Dir::State \"" + p + "/var/lib/apt\";\n" +
            "Dir::State::status \"" + p + "/var/lib/dpkg/status\";\n" +
            "Dir::Cache \"" + p + "/var/cache/apt\";\n" +
            "DPkg::Options { \"--instdir=" + p + "\"; };\n";
        try {
            File f = new File(prefix, "etc/apt/apt.conf");
            f.getParentFile().mkdirs();
            try (FileOutputStream fos = new FileOutputStream(f)) {
                fos.write(conf.getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) {}
    }

    private static boolean runAptUpdate(File prefix, File home, Progress progress) {
        try {
            String p = prefix.getAbsolutePath();
            ProcessBuilder pb = new ProcessBuilder(p + "/bin/apt", "update");
            Map<String, String> env = pb.environment();
            env.clear();
            env.put("PREFIX", p);
            env.put("TERMUX_PREFIX", p);
            env.put("HOME", home.getAbsolutePath());
            env.put("PATH", p + "/bin:/system/bin:/system/xbin");
            env.put("LD_LIBRARY_PATH", p + "/lib");
            env.put("APT_CONFIG", p + "/etc/apt/apt.conf");
            env.put("DPKG_ADMINDIR", p + "/var/lib/dpkg");
            env.put("TERM", "xterm-256color");

            pb.redirectErrorStream(true);
            Process proc = pb.start();
            BufferedReader r = new BufferedReader(new InputStreamReader(proc.getInputStream()));
            String line;
            int lines = 0;
            while ((line = r.readLine()) != null && lines < 30) {
                progress.onProgress("apt: " + line, 95);
                lines++;
            }
            return proc.waitFor() == 0;
        } catch (Exception e) {
            return false;
        }
    }

    private static void deleteRecursive(File f) {
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) deleteRecursive(k);
        }
        f.delete();
    }
}
