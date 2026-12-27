package com.example.androidstudio;

import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.os.Environment;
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

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class LibraryActivity extends AppCompatActivity {

    // ---- Termux paketleri ----
    private static final String[][] PACKAGES = {
            {"gradle",       "Gradle 8.7",    "Build system (JVM)"},
            {"openjdk-17",   "OpenJDK 17",    "Java 17 runtime"},
            {"openjdk-21",   "OpenJDK 21",    "Java 21 runtime"},
            {"python",       "Python",        "Python interpreter"},
            {"aapt2",        "aapt2",         "Android resource compiler"},
    };

    private LinearLayout pkgList, sdkList, depsList;
    private TextView logView, tvSdkPath, tvCacheSize, tvPkgStatus;
    private File projectRoot, sdkRoot, gradleFile;
    private File statusFile;
    private final Map<String, Boolean> installedMap = new HashMap<>();

    private Handler handler = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_library);

        projectRoot = new File(Environment.getExternalStorageDirectory(), "AndroidStudio");
        sdkRoot = new File("/data/data/com.termux/files/home/android-sdk");
        gradleFile = new File(projectRoot, "app/build.gradle");

        File termDir = new File(projectRoot, ".term");
        if (!termDir.exists()) termDir.mkdirs();
        statusFile = new File(termDir, "pkg_status.txt");

        pkgList = findViewById(R.id.pkgList);
        sdkList = findViewById(R.id.sdkList);
        depsList = findViewById(R.id.depsList);
        logView = findViewById(R.id.libraryLog);
        tvSdkPath = findViewById(R.id.tvSdkPath);
        tvCacheSize = findViewById(R.id.tvCacheSize);
        tvPkgStatus = findViewById(R.id.tvPkgStatus);

        findViewById(R.id.btnBack).setOnClickListener(v -> finish());
        findViewById(R.id.btnInstallSdk).setOnClickListener(v -> showInstallSdkDialog());
        findViewById(R.id.btnAddDep).setOnClickListener(v -> showAddDepDialog());
        findViewById(R.id.btnCleanCache).setOnClickListener(v -> cleanGradleCache());
        findViewById(R.id.btnCheckStatus).setOnClickListener(v -> checkPackageStatus());

        tvSdkPath.setText(sdkRoot.getAbsolutePath());

        buildPackageRows();
        loadSdkComponents();
        loadDependencies();
        computeCacheSize();

        // Quick Setup butonu bağla
        View qs = findViewById(R.id.btnQuickSetup);
        if (qs != null) {
            qs.setOnClickListener(v -> quickSetup());
        }

        // İlk durum kontrolü
        checkPackageStatus();
        handler.postDelayed(this::showTermuxDiagnostics, 1500);
    }

    // ========== TERMUX PAKETLERİ ==========

    private void buildPackageRows() {
        pkgList.removeAllViews();
        for (String[] p : PACKAGES) {
            String id = p[0], label = p[1], desc = p[2];
            addPackageRow(id, label, desc);
        }
    }

    private void addPackageRow(final String id, String label, String desc) {
        Boolean installed = installedMap.get(id);
        String statusText;
        int statusColor;
        if (installed == null) {
            statusText = "?"; statusColor = 0xFF6A6E73;
        } else if (installed) {
            statusText = "INSTALLED"; statusColor = 0xFF3DDC84;
        } else {
            statusText = "MISSING"; statusColor = 0xFFE57373;
        }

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
        tvDesc.setText(desc + "  ·  pkg: " + id);
        tvDesc.setTextSize(9);
        tvDesc.setTextColor(0xFF9AA0A6);
        texts.addView(tvDesc);

        TextView tvStatus = new TextView(this);
        tvStatus.setText("  " + statusText + "  ");
        tvStatus.setTextSize(9);
        tvStatus.setTextColor(statusColor);
        tvStatus.setTypeface(android.graphics.Typeface.MONOSPACE);
        texts.addView(tvStatus);

        row.addView(texts);

        // Install butonu
        TextView btn = new TextView(this);
        btn.setText(installed != null && installed ? "REINSTALL" : "INSTALL");
        btn.setTextSize(10);
        btn.setTextColor(0xFFFFFFFF);
        btn.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        btn.setBackgroundColor(installed != null && installed ? 0xFF3C3F41 : 0xFF238636);
        btn.setPadding(dp(10), dp(6), dp(10), dp(6));
        btn.setClickable(true);
        btn.setOnClickListener(v -> installPackage(id));
        row.addView(btn);

        pkgList.addView(row);
    }

    private void installPackage(String id) {
        if (id.equals("gradle")) {
            File dest = new File(projectRoot, "downloads/gradle-8.7-bin.zip");
            log("Downloading gradle 8.7 via HTTP...");
            HttpDownloader.download(
                "https://services.gradle.org/distributions/gradle-8.7-bin.zip",
                dest,
                (dl, total) -> handler.post(() -> {
                    if (total > 0) {
                        int pct = (int) (dl * 100 / total);
                        log("  " + (dl / 1024 / 1024) + " / " + (total / 1024 / 1024) + " MB (" + pct + "%)");
                    }
                }),
                (file, ok, err) -> handler.post(() -> {
                    if (ok) {
                        log("Downloaded: " + (file.length() / 1024 / 1024) + " MB");
                        log("Extracting via Termux...");
                        runTermuxCommand(
                            "mkdir -p ~/tools && cd ~/tools && " +
                            "unzip -o '" + file.getAbsolutePath() + "' && " +
                            "ls -d ~/tools/gradle-8.7"
                        );
                        handler.postDelayed(this::checkPackageStatus, 15000);
                    } else {
                        log("Download failed: " + err);
                    }
                })
            );
        } else {
            log("Installing " + id + " via Termux pkg...");
            log("(Bu 30-60 saniye sürebilir)");
            runTermuxCommand("pkg install -y " + id);
            handler.postDelayed(this::checkPackageStatus, 45000);
        }
    }

    private void checkPackageStatus() {
        log("Checking Termux packages...");
        tvPkgStatus.setText("checking...");

        // pkg list-installed + gradle test'i statusFile'a yaz
        String script =
                "{ pkg list-installed 2>/dev/null | grep -E '^(openjdk-17|openjdk-21|python|aapt2)/'; } > '" + statusFile.getAbsolutePath() + "'; " +
                "if test -x ~/tools/gradle-8.7/bin/gradle; then echo 'gradle/installed' >> '" + statusFile.getAbsolutePath() + "'; fi; " +
                "echo DONE >> '" + statusFile.getAbsolutePath() + "'";

        try {
            Intent intent = new Intent();
            intent.setClassName("com.termux", "com.termux.app.RunCommandService");
            intent.setAction("com.termux.RUN_COMMAND");
            intent.putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash");
            intent.putExtra("com.termux.RUN_COMMAND_ARGUMENTS", new String[]{"-c", script});
            intent.putExtra("com.termux.RUN_COMMAND_WORKDIR", projectRoot.getAbsolutePath());
            intent.putExtra("com.termux.RUN_COMMAND_BACKGROUND", true);
            intent.putExtra("com.termux.RUN_COMMAND_SESSION_ACTION", "0");
            startService(intent);
        } catch (Exception e) {
            log("Termux error: " + e.getMessage());
            return;
        }

        // 3 saniye sonra oku
        handler.postDelayed(this::parsePackageStatus, 3000);
    }

    private void parsePackageStatus() {
        if (!statusFile.exists()) {
            log("status file not yet written");
            tvPkgStatus.setText("unknown");
            return;
        }
        try {
            String content = readFile(statusFile);
            installedMap.clear();
            for (String[] p : PACKAGES) installedMap.put(p[0], false);

            for (String line : content.split("\n")) {
                line = line.trim();
                if (line.isEmpty() || line.equals("DONE")) continue;
                if (line.startsWith("gradle/installed")) {
                    installedMap.put("gradle", true);
                    continue;
                }
                int slash = line.indexOf('/');
                if (slash > 0) {
                    String name = line.substring(0, slash);
                    if (installedMap.containsKey(name)) installedMap.put(name, true);
                }
            }

            int installedCount = 0;
            for (Boolean b : installedMap.values()) if (b) installedCount++;
            tvPkgStatus.setText(installedCount + "/" + PACKAGES.length + " installed");
            buildPackageRows();
            log("Status updated: " + installedCount + "/" + PACKAGES.length);
        } catch (Exception e) {
            log("Parse error: " + e.getMessage());
        }
    }

    // ========== SDK ==========

    private void loadSdkComponents() {
        sdkList.removeAllViews();

        File platforms = new File(sdkRoot, "platforms");
        File buildTools = new File(sdkRoot, "build-tools");

        if (platforms.exists() && platforms.isDirectory()) {
            File[] files = platforms.listFiles();
            if (files != null) {
                for (File f : files) {
                    if (f.isDirectory()) addSdkRow("Platform", f.getName(), true);
                }
            }
        }
        if (buildTools.exists() && buildTools.isDirectory()) {
            File[] files = buildTools.listFiles();
            if (files != null) {
                for (File f : files) {
                    if (f.isDirectory()) addSdkRow("Build-Tools", f.getName(), true);
                }
            }
        }
        if (sdkList.getChildCount() == 0) {
            addSdkRow("(SDK path not readable)", sdkRoot.getAbsolutePath(), false);
        }
    }

    private void addSdkRow(String type, String name, boolean installed) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(8, 8, 8, 8);

        ImageView icon = new ImageView(this);
        int size = dp(14);
        icon.setLayoutParams(new LinearLayout.LayoutParams(size, size));
        icon.setImageResource(installed ? R.drawable.ic_sdk : R.drawable.ic_delete);
        row.addView(icon);

        TextView tvType = new TextView(this);
        tvType.setText(type);
        tvType.setTextSize(10);
        tvType.setTextColor(0xFF9AA0A6);
        tvType.setPadding(dp(8), 0, 0, 0);
        row.addView(tvType);

        TextView tvName = new TextView(this);
        tvName.setText(name);
        tvName.setTextSize(11);
        tvName.setTextColor(installed ? 0xFFA9B7C6 : 0xFFE57373);
        tvName.setPadding(dp(8), 0, 0, 0);
        tvName.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(tvName);

        sdkList.addView(row);
    }


    private void quickSetup() {
        log("Quick Setup: python, wget, curl, git, unzip");
        log("(pkg update + install, 60-120 saniye sürebilir)");
        runTermuxCommand("pkg update -y && pkg install -y python wget curl git unzip");
        handler.postDelayed(this::checkPackageStatus, 120000);
    }

    private void showTermuxDiagnostics() {
        log("");
        log("=== Termux Diagnostics ===");
        boolean termuxInstalled = false;
        try {
            getPackageManager().getPackageInfo("com.termux", 0);
            termuxInstalled = true;
        } catch (Exception e) {}
        log("Termux installed: " + termuxInstalled);

        if (!termuxInstalled) {
            log("Install Termux: https://f-droid.org/packages/com.termux/");
            log("Sonra Termux'ta:");
            log("  echo 'allow-external-apps=true' >> ~/.termux/termux.properties");
            log("  termux-reload-settings");
            return;
        }

        log("Termux'a şu komutları çalıştırdın mı?");
        log("  echo 'allow-external-apps=true' >> ~/.termux/termux.properties");
        log("  termux-reload-settings");
        log("  pkg install -y curl unzip");
        log("");
        log("Eğer 'pkg install' hâlâ çalışmıyorsa:");
        log("  - Termux aç, 'pkg update' çalıştır");
        log("  - Termux'un internet erişimi var mı kontrol et");
        log("  - 'termux-reload-settings' çalıştırdın mı?");
    }

    private void showInstallSdkDialog() {
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setHint("platforms;android-35  or  build-tools;35.0.0");
        input.setText("platforms;android-");
        input.setSelection(input.getText().length());
        input.setTextColor(0xFFE8EAED);
        input.setHintTextColor(0xFF6A6E73);
        int pad = dp(16);
        input.setPadding(pad, pad, pad, pad);

        new AlertDialog.Builder(this)
                .setTitle("Install SDK Component")
                .setMessage("Termux runs: sdkmanager \"<your-input>\"")
                .setView(input)
                .setPositiveButton("Install", (d, w) -> {
                    String pkg = input.getText().toString().trim();
                    if (!pkg.isEmpty()) runTermuxCommand("yes | sdkmanager \"" + pkg + "\"");
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    // ========== DEPENDENCIES ==========

    private void loadDependencies() {
        depsList.removeAllViews();
        if (!gradleFile.exists()) {
            addDepRow("app/build.gradle not found", null);
            return;
        }
        try {
            String content = readFile(gradleFile);
            List<String> deps = new ArrayList<>();
            for (String line : content.split("\n")) {
                String t = line.trim();
                if (t.startsWith("implementation ") || t.startsWith("api ")
                        || t.startsWith("compileOnly ") || t.startsWith("runtimeOnly ")) {
                    deps.add(t);
                }
            }
            if (deps.isEmpty()) addDepRow("(no dependencies)", null);
            for (String dep : deps) addDepRow(dep, dep);
        } catch (Exception e) {
            addDepRow("Parse error: " + e.getMessage(), null);
        }
    }

    private void addDepRow(String text, String depLine) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(8, 6, 8, 6);

        ImageView icon = new ImageView(this);
        int size = dp(12);
        icon.setLayoutParams(new LinearLayout.LayoutParams(size, size));
        icon.setImageResource(R.drawable.ic_file);
        row.addView(icon);

        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(10);
        tv.setTextColor(0xFFA9B7C6);
        tv.setTypeface(android.graphics.Typeface.MONOSPACE);
        tv.setPadding(dp(8), 0, 0, 0);
        tv.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(tv);

        if (depLine != null) {
            ImageView del = new ImageView(this);
            int s = dp(16);
            del.setLayoutParams(new LinearLayout.LayoutParams(s, s));
            del.setImageResource(R.drawable.ic_delete);
            del.setPadding(dp(2), dp(2), dp(2), dp(2));
            del.setClickable(true);
            del.setOnClickListener(v -> removeDependency(depLine));
            row.addView(del);
        }
        depsList.addView(row);
    }

    private void showAddDepDialog() {
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setHint("implementation 'com.google.code.gson:gson:2.10.1'");
        input.setTextColor(0xFFE8EAED);
        input.setHintTextColor(0xFF6A6E73);
        int pad = dp(16);
        input.setPadding(pad, pad, pad, pad);

        new AlertDialog.Builder(this)
                .setTitle("Add Dependency")
                .setMessage("Full line, e.g.  implementation 'group:artifact:version'")
                .setView(input)
                .setPositiveButton("Add", (d, w) -> {
                    String line = input.getText().toString().trim();
                    if (!line.isEmpty()) addDependency(line);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void addDependency(String line) {
        if (!line.startsWith("implementation ") && !line.startsWith("api ")
                && !line.startsWith("compileOnly ") && !line.startsWith("runtimeOnly ")) {
            log("Invalid line");
            return;
        }
        try {
            String content = readFile(gradleFile);
            int lastBrace = content.lastIndexOf("}");
            String newContent = content.substring(0, lastBrace)
                    + "    " + line + "\n"
                    + content.substring(lastBrace);
            writeFile(gradleFile, newContent);
            log("Added: " + line);
            loadDependencies();
        } catch (Exception e) {
            log("Add failed: " + e.getMessage());
        }
    }

    private void removeDependency(String depLine) {
        try {
            String content = readFile(gradleFile);
            String[] lines = content.split("\n", -1);
            StringBuilder sb = new StringBuilder();
            boolean removed = false;
            for (String l : lines) {
                if (!removed && l.trim().equals(depLine.trim())) { removed = true; continue; }
                sb.append(l).append("\n");
            }
            if (removed) {
                writeFile(gradleFile, sb.toString());
                log("Removed: " + depLine);
                loadDependencies();
            }
        } catch (Exception e) {
            log("Remove failed: " + e.getMessage());
        }
    }

    // ========== CACHE ==========

    private void computeCacheSize() {
        new Thread(() -> {
            File cache = new File("/data/data/com.termux/files/home/.gradle/caches");
            long size = dirSize(cache);
            String text = size <= 0 ? "n/a" : human(size);
            handler.post(() -> tvCacheSize.setText(text));
        }).start();
    }

    private long dirSize(File dir) {
        if (dir == null || !dir.exists()) return 0;
        if (dir.isFile()) return dir.length();
        long s = 0;
        File[] files = dir.listFiles();
        if (files != null) for (File f : files) s += dirSize(f);
        return s;
    }

    private String human(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return (bytes / 1024) + " KB";
        if (bytes < 1024 * 1024 * 1024) return String.format("%.1f MB", bytes / 1024.0 / 1024.0);
        return String.format("%.2f GB", bytes / 1024.0 / 1024.0 / 1024.0);
    }

    private void cleanGradleCache() {
        new AlertDialog.Builder(this)
                .setTitle("Clear Gradle caches?")
                .setMessage("Deletes ~/.gradle/caches")
                .setPositiveButton("Clear", (d, w) -> {
                    runTermuxCommand("rm -rf ~/.gradle/caches");
                    handler.postDelayed(this::computeCacheSize, 4000);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    // ========== TERMUX KOMUTU ==========

    private void runTermuxCommand(String cmd) {
        log("> " + cmd);
        try {
            String script =
                    "export PATH=$HOME/tools/gradle-8.7/bin:$PATH; " +
                    "export ANDROID_HOME=$HOME/android-sdk; " +
                    "export JAVA_HOME=/data/data/com.termux/files/usr/lib/jvm/java-21-openjdk; " +
                    cmd + " > /storage/emulated/0/AndroidStudio/.term/lib.log 2>&1";

            Intent intent = new Intent();
            intent.setClassName("com.termux", "com.termux.app.RunCommandService");
            intent.setAction("com.termux.RUN_COMMAND");
            intent.putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash");
            intent.putExtra("com.termux.RUN_COMMAND_ARGUMENTS", new String[]{"-c", script});
            intent.putExtra("com.termux.RUN_COMMAND_WORKDIR", projectRoot.getAbsolutePath());
            intent.putExtra("com.termux.RUN_COMMAND_BACKGROUND", true);
            intent.putExtra("com.termux.RUN_COMMAND_SESSION_ACTION", "0");
            startService(intent);
        } catch (Exception e) {
            log("Termux error: " + e.getMessage());
        }
    }

    // ========== IO / UTIL ==========

    private String readFile(File f) throws Exception {
        byte[] b = new byte[(int) f.length()];
        FileInputStream fis = new FileInputStream(f);
        fis.read(b);
        fis.close();
        return new String(b, StandardCharsets.UTF_8);
    }

    private void writeFile(File f, String s) throws Exception {
        FileOutputStream fos = new FileOutputStream(f);
        fos.write(s.getBytes(StandardCharsets.UTF_8));
        fos.close();
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private void log(String m) {
        logView.append("\n" + m);
    }
}
