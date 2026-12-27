package com.example.androidstudio;

import android.app.AlertDialog;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class LibraryActivity extends AppCompatActivity {

    private static final String[][] PACKAGES = {
            {"python",  "Python",     "Python 3 interpreter"},
            {"curl",    "curl",       "HTTP client"},
            {"wget",    "wget",       "File downloader"},
            {"git",     "Git",        "Version control"},
            {"unzip",   "unzip",      "ZIP extractor"},
            {"gradle",  "Gradle",     "Build system (pkg)"},
            {"openjdk-17", "OpenJDK 17", "Java 17"},
    };

    private LinearLayout pkgList, sdkList, depsList;
    private TextView logView, tvSdkPath, tvCacheSize, tvPkgStatus;
    private File projectRoot, sdkRoot, gradleFile;
    private final Map<String, Boolean> installedMap = new HashMap<>();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private volatile boolean busy = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_library);

        projectRoot = new File(android.os.Environment.getExternalStorageDirectory(), "AndroidStudio");
        sdkRoot = new File("/data/data/com.termux/files/home/android-sdk");
        gradleFile = new File(projectRoot, "app/build.gradle");

        pkgList = findViewById(R.id.pkgList);
        sdkList = findViewById(R.id.sdkList);
        depsList = findViewById(R.id.depsList);
        logView = findViewById(R.id.libraryLog);
        tvSdkPath = findViewById(R.id.tvSdkPath);
        tvCacheSize = findViewById(R.id.tvCacheSize);
        tvPkgStatus = findViewById(R.id.tvPkgStatus);

        View btnBack = findViewById(R.id.btnBack);
        if (btnBack != null) btnBack.setOnClickListener(v -> finish());

        View btnCheck = findViewById(R.id.btnCheckStatus);
        if (btnCheck != null) btnCheck.setOnClickListener(v -> checkStatus());

        View btnQuick = findViewById(R.id.btnQuickSetup);
        if (btnQuick != null) btnQuick.setOnClickListener(v -> quickSetup());

        View btnInstallSdk = findViewById(R.id.btnInstallSdk);
        if (btnInstallSdk != null) btnInstallSdk.setOnClickListener(v -> showInstallSdkDialog());

        View btnAddDep = findViewById(R.id.btnAddDep);
        if (btnAddDep != null) btnAddDep.setOnClickListener(v -> showAddDepDialog());

        View btnCleanCache = findViewById(R.id.btnCleanCache);
        if (btnCleanCache != null) btnCleanCache.setOnClickListener(v -> cleanGradleCache());

        tvSdkPath.setText(sdkRoot.getAbsolutePath());

        buildPackageRows();
        loadSdkComponents();
        loadDependencies();
        computeCacheSize();

        log("=== Gömülü Termux Library ===");
        if (BootstrapManager.isInstalled(this)) {
            log("Bootstrap: HAZIR (" + BootstrapManager.getPrefix(this).getAbsolutePath() + ")");
            checkStatus();
        } else {
            log("Bootstrap: KURULU DEĞİL");
            log("Quick Setup'a basarak indirip kurabilirsin (35 MB).");
        }
    }

    // ========== PAKET DURUMU (GÖMÜLÜ BOOTSTRAP) ==========

    private void checkStatus() {
        if (!BootstrapManager.isInstalled(this)) {
            tvPkgStatus.setText("bootstrap yok");
            log("Önce bootstrap kurulmalı (Quick Setup).");
            return;
        }
        File prefix = BootstrapManager.getPrefix(this);
        installedMap.clear();
        int okCount = 0;
        for (String[] p : PACKAGES) {
            File bin = new File(prefix, "bin/" + p[0]);
            boolean exists = bin.exists();
            // gradle için ek kontrol
            if (p[0].equals("gradle")) {
                exists = new File(prefix, "bin/gradle").exists()
                        || new File(prefix, "opt/gradle/bin/gradle").exists();
            }
            installedMap.put(p[0], exists);
            if (exists) okCount++;
        }
        tvPkgStatus.setText(okCount + "/" + PACKAGES.length);
        buildPackageRows();
        log("Durum güncellendi: " + okCount + "/" + PACKAGES.length + " paket mevcut.");
    }

    private void buildPackageRows() {
        if (pkgList == null) return;
        pkgList.removeAllViews();
        for (String[] p : PACKAGES) {
            addPackageRow(p[0], p[1], p[2]);
        }
    }

    private void addPackageRow(final String id, String label, String desc) {
        Boolean installed = installedMap.get(id);
        String statusText = installed == null ? "?" : (installed ? "INSTALLED" : "MISSING");
        int statusColor = installed == null ? 0xFF6A6E73 : (installed ? 0xFF3DDC84 : 0xFFE57373);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(8, 8, 8, 8);

        ImageView icon = new ImageView(this);
        int sz = dp(16);
        icon.setLayoutParams(new LinearLayout.LayoutParams(sz, sz));
        icon.setImageResource(id.equals("gradle") ? R.drawable.ic_gradle : R.drawable.ic_sdk);
        row.addView(icon);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        texts.setPadding(dp(10), 0, 0, 0);

        TextView tvLabel = new TextView(this);
        tvLabel.setText(label);
        tvLabel.setTextSize(12);
        tvLabel.setTextColor(0xFFE8EAED);
        texts.addView(tvLabel);

        TextView tvDesc = new TextView(this);
        tvDesc.setText(desc + " · " + statusText);
        tvDesc.setTextSize(9);
        tvDesc.setTextColor(statusColor);
        texts.addView(tvDesc);

        row.addView(texts);

        TextView btn = new TextView(this);
        btn.setText(installed != null && installed ? "REINSTALL" : "INSTALL");
        btn.setTextSize(10);
        btn.setTextColor(0xFFFFFFFF);
        btn.setBackgroundColor(installed != null && installed ? 0xFF3C3F41 : 0xFF238636);
        btn.setPadding(dp(10), dp(6), dp(10), dp(6));
        btn.setOnClickListener(v -> installPackage(id));
        row.addView(btn);

        pkgList.addView(row);
    }

    private void quickSetup() {
        if (busy) {
            log("Zaten bir işlem çalışıyor, lütfen bekle...");
            return;
        }
        if (!BootstrapManager.isInstalled(this)) {
            busy = true;
            log("Bootstrap indiriliyor (~35 MB)...");
            BootstrapManager.install(this,
                (stage, pct) -> handler.post(() -> log("[" + pct + "%] " + stage)),
                (ok, msg) -> handler.post(() -> {
                    busy = false;
                    if (ok) {
                        log("Bootstrap kuruldu. Şimdi temel paketler kuruluyor...");
                        runBootstrapPkgInstall("python curl wget git unzip");
                    } else {
                        log("Bootstrap başarısız: " + msg);
                    }
                }));
        } else {
            runBootstrapPkgInstall("python curl wget git unzip");
        }
    }

    private void installPackage(String id) {
        if (busy) {
            log("Zaten bir işlem çalışıyor...");
            return;
        }
        if (!BootstrapManager.isInstalled(this)) {
            log("Bootstrap kurulu değil. Önce Quick Setup'a bas.");
            return;
        }
        runBootstrapPkgInstall(id);
    }

    private void runBootstrapPkgInstall(String pkg) {
        busy = true;
        log("Kuruluyor: " + pkg);
        File prefix = BootstrapManager.getPrefix(this);
        File home = BootstrapManager.getHome(this);
        String script = "apt update && apt install -y " + pkg;

        new Thread(() -> {
            try {
                ProcessBuilder pb = new ProcessBuilder(
                        "/system/bin/linker64",
                        new File(prefix, "bin/bash").getAbsolutePath(),
                        "-c", script
                );
                Map<String, String> env = pb.environment();
                env.clear();
                String p = prefix.getAbsolutePath();
                env.put("PREFIX", p);
                env.put("TERMUX_PREFIX", p);
                env.put("HOME", home.getAbsolutePath());
                env.put("PATH", p + "/bin:/system/bin:/system/xbin");
                env.put("LD_LIBRARY_PATH", p + "/lib");
                File execLd = new File(prefix, "lib/libtermux-exec-ld-preload.so");
                if (execLd.exists()) env.put("LD_PRELOAD", execLd.getAbsolutePath());
                env.put("APT_CONFIG", p + "/etc/apt/apt.conf");
                env.put("DPKG_ADMINDIR", p + "/var/lib/dpkg");
                env.put("TERM", "xterm-256color");
                pb.redirectErrorStream(true);

                Process proc = pb.start();
                BufferedReader r = new BufferedReader(new InputStreamReader(proc.getInputStream()));
                String line;
                while ((line = r.readLine()) != null) {
                    final String out = line;
                    handler.post(() -> log(out));
                }
                int code = proc.waitFor();
                handler.post(() -> {
                    busy = false;
                    log("İşlem bitti (exit=" + code + ")");
                    checkStatus();
                });
            } catch (Exception e) {
                handler.post(() -> {
                    busy = false;
                    log("Hata: " + e.getMessage());
                });
            }
        }).start();
    }

    // ========== SDK & DEPS & CACHE ==========

    private void loadSdkComponents() {
        if (sdkList == null) return;
        sdkList.removeAllViews();
        File platforms = new File(sdkRoot, "platforms");
        File buildTools = new File(sdkRoot, "build-tools");

        if (platforms.exists()) {
            File[] files = platforms.listFiles();
            if (files != null) for (File f : files) if (f.isDirectory()) addSdkRow("Platform", f.getName(), true);
        }
        if (buildTools.exists()) {
            File[] files = buildTools.listFiles();
            if (files != null) for (File f : files) if (f.isDirectory()) addSdkRow("Build-Tools", f.getName(), true);
        }
        if (sdkList.getChildCount() == 0) addSdkRow("(SDK yok)", sdkRoot.getAbsolutePath(), false);
    }

    private void addSdkRow(String type, String name, boolean installed) {
        TextView tv = new TextView(this);
        tv.setText(type + ": " + name);
        tv.setTextSize(11);
        tv.setTextColor(installed ? 0xFFA9B7C6 : 0xFFE57373);
        tv.setPadding(8, 6, 8, 6);
        sdkList.addView(tv);
    }

    private void showInstallSdkDialog() {
        log("SDK kurulumu CI veya harici Termux ile yapılır.");
    }

    private void loadDependencies() {
        if (depsList == null) return;
        depsList.removeAllViews();
        if (!gradleFile.exists()) {
            addDepRow("app/build.gradle yok", null);
            return;
        }
        try {
            String content = readFile(gradleFile);
            List<String> deps = new ArrayList<>();
            for (String line : content.split("\n")) {
                String t = line.trim();
                if (t.startsWith("implementation ") || t.startsWith("api ")) deps.add(t);
            }
            if (deps.isEmpty()) addDepRow("(bağımlılık yok)", null);
            for (String dep : deps) addDepRow(dep, dep);
        } catch (Exception e) {
            addDepRow("Hata: " + e.getMessage(), null);
        }
    }

    private void addDepRow(String text, String depLine) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(10);
        tv.setTextColor(0xFFA9B7C6);
        tv.setPadding(8, 6, 8, 6);
        if (depLine != null) {
            tv.setOnLongClickListener(v -> {
                removeDependency(depLine);
                return true;
            });
        }
        depsList.addView(tv);
    }

    private void showAddDepDialog() {
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setHint("implementation 'com.google.code.gson:gson:2.10.1'");
        new AlertDialog.Builder(this)
                .setTitle("Bağımlılık Ekle")
                .setView(input)
                .setPositiveButton("Ekle", (d, w) -> {
                    String line = input.getText().toString().trim();
                    if (!line.isEmpty()) addDependency(line);
                })
                .setNegativeButton("İptal", null)
                .show();
    }

    private void addDependency(String line) {
        try {
            String content = readFile(gradleFile);
            int lastBrace = content.lastIndexOf("}");
            String newContent = content.substring(0, lastBrace) + "    " + line + "\n" + content.substring(lastBrace);
            writeFile(gradleFile, newContent);
            log("Eklendi: " + line);
            loadDependencies();
        } catch (Exception e) {
            log("Eklenemedi: " + e.getMessage());
        }
    }

    private void removeDependency(String depLine) {
        try {
            String content = readFile(gradleFile);
            StringBuilder sb = new StringBuilder();
            boolean removed = false;
            for (String l : content.split("\n", -1)) {
                if (!removed && l.trim().equals(depLine.trim())) { removed = true; continue; }
                sb.append(l).append("\n");
            }
            if (removed) {
                writeFile(gradleFile, sb.toString());
                loadDependencies();
            }
        } catch (Exception ignored) {}
    }

    private void computeCacheSize() {
        if (tvCacheSize != null) tvCacheSize.setText("CI modu");
    }

    private void cleanGradleCache() {
        log("Gradle cache temizliği CI'da otomatik yapılır.");
    }

    private String readFile(File f) throws Exception {
        byte[] b = new byte[(int) f.length()];
        try (FileInputStream fis = new FileInputStream(f)) { fis.read(b); }
        return new String(b, StandardCharsets.UTF_8);
    }

    private void writeFile(File f, String s) throws Exception {
        try (FileOutputStream fos = new FileOutputStream(f)) {
            fos.write(s.getBytes(StandardCharsets.UTF_8));
        }
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private void log(String m) {
        if (logView != null) logView.append("\n" + m);
    }
}
