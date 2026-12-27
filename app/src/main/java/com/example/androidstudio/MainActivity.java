package com.example.androidstudio;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

public class MainActivity extends AppCompatActivity {

    private static final int REQ_STORAGE = 100;

    private LinearLayout fileList;
    private EditText editor;
    private TextView output;
    private TextView tvFileName;
    private ScrollView outputScroll;
    private File currentFile;
    private File currentDir;
    private File projectRoot;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private Runnable logWatcher;
    private long lastLogSize = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        projectRoot = new File(Environment.getExternalStorageDirectory(), "AndroidStudio");

        fileList = findViewById(R.id.fileList);
        editor = findViewById(R.id.editor);
        output = findViewById(R.id.output);
        tvFileName = findViewById(R.id.tvFileName);
        if (output != null && output.getParent() instanceof ScrollView) {
            outputScroll = (ScrollView) output.getParent();
        }

        requestStoragePermission();

        // Tüm butonlar güvenli şekilde bağlanıyor
        bindClick(R.id.btnSave, this::saveCurrentFile);
        bindClick(R.id.btnRefresh, () -> loadDirectory(currentDir != null ? currentDir : projectRoot));
        bindClick(R.id.btnBuild, this::triggerBuild);
        bindClick(R.id.btnRun, this::triggerBuild);
        bindClick(R.id.btnLibrary, () -> startActivity(new Intent(MainActivity.this, LibraryActivity.class)));
        bindClick(R.id.btnTerminal, () -> startActivity(new Intent(MainActivity.this, TerminalActivity.class)));

        log("Android Studio Mobile");
        log("Project: " + projectRoot.getAbsolutePath());
        log("Termux installed: " + isTermuxInstalled());
        log("Termux allow-external-apps: " + isTermuxAllowExternalApps());

        if (!projectRoot.exists()) {
            projectRoot.mkdirs();
            log("Created project root");
        }

        currentDir = projectRoot;
        loadDirectory(currentDir);
    }

    /** View id bulunamazsa crash etmesin, log atsın. */
    private void bindClick(int id, Runnable action) {
        View v = findViewById(id);
        if (v != null) {
            v.setOnClickListener(x -> action.run());
        } else {
            try {
                log("(view yok: " + getResources().getResourceEntryName(id) + ")");
            } catch (Exception ignored) {
                log("(view id eksik)");
            }
        }
    }

    // ---------- İZİNLER ----------
    private void requestStoragePermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (!Environment.isExternalStorageManager()) {
                log("Please grant 'All files access'...");
                try {
                    Intent i = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
                    i.setData(Uri.parse("package:" + getPackageName()));
                    startActivity(i);
                } catch (Exception e) {
                    try {
                        startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
                    } catch (Exception ignored) {}
                }
            }
        } else {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this,
                        new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE,
                                     Manifest.permission.READ_EXTERNAL_STORAGE},
                        REQ_STORAGE);
            }
        }
    }

    private boolean canReadStorage() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return Environment.isExternalStorageManager();
        }
        return ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
    }

    // ---------- TERMUX KONTROLLERİ ----------
    private boolean isTermuxInstalled() {
        try {
            getPackageManager().getPackageInfo("com.termux", 0);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private boolean isTermuxAllowExternalApps() {
        try {
            File props = new File("/data/data/com.termux/files/home/.termux/termux.properties");
            if (!props.exists()) return false;
            byte[] data = new byte[(int) props.length()];
            FileInputStream fis = new FileInputStream(props);
            fis.read(data);
            fis.close();
            return new String(data, StandardCharsets.UTF_8).contains("allow-external-apps=true");
        } catch (Exception e) {
            return false;
        }
    }

    // ---------- DOSYA AĞACI ----------
    private void loadDirectory(File dir) {
        currentDir = dir;
        if (fileList == null) return;
        fileList.removeAllViews();

        if (!canReadStorage()) {
            addFileRow("Storage permission required", null, 0xFFE57373);
            log("Storage permission not granted. Tap here to request.");
            return;
        }

        if (dir == null || !dir.exists()) {
            addFileRow("Directory not found", null, 0xFFE57373);
            log("Not found: " + dir);
            return;
        }

        if (dir.getParentFile() != null
                && dir.getAbsolutePath().startsWith(projectRoot.getAbsolutePath())
                && !dir.getAbsolutePath().equals(projectRoot.getAbsolutePath())) {
            addFileRow("..", dir.getParentFile(), 0xFF9AA0A6);
        }

        File[] files = dir.listFiles();
        if (files == null) {
            addFileRow("(unreadable)", null, 0xFFE57373);
            return;
        }

        List<File> list = new ArrayList<>();
        for (File f : files) {
            String name = f.getName();
            if (name.startsWith(".")) continue;
            if (name.equals("build") && f.isDirectory()) continue;
            list.add(f);
        }

        Collections.sort(list, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                if (a.isDirectory() && !b.isDirectory()) return -1;
                if (!a.isDirectory() && b.isDirectory()) return 1;
                return a.getName().compareToIgnoreCase(b.getName());
            }
        });

        if (list.isEmpty()) {
            addFileRow("(empty)", null, 0xFF9AA0A6);
        }

        for (File f : list) {
            addFileRow(f.getName(), f, f.isDirectory() ? 0xFFE8BF6A : 0xFFC8CCD4);
        }
    }

    private void addFileRow(String label, File file, int color) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(8, 6, 8, 6);
        row.setClickable(true);
        row.setFocusable(true);

        ImageView icon = new ImageView(this);
        int size = dp(16);
        icon.setLayoutParams(new LinearLayout.LayoutParams(size, size));
        if (file == null) {
            icon.setImageResource(R.drawable.ic_arrow_up);
        } else if (file.isDirectory()) {
            icon.setImageResource(R.drawable.ic_folder);
        } else {
            icon.setImageResource(R.drawable.ic_file);
        }
        row.addView(icon);

        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(11);
        tv.setTextColor(color);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        tv.setPadding(dp(6), 0, 0, 0);
        tv.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(tv);

        row.setOnClickListener(v -> {
            if (file == null) {
                if (!canReadStorage()) requestStoragePermission();
                return;
            }
            if (file.isDirectory()) {
                loadDirectory(file);
            } else {
                openFile(file);
            }
        });

        fileList.addView(row);
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    // ---------- DOSYA AÇ / KAYDET ----------
    private void openFile(File file) {
        try {
            if (file.length() > 800_000) {
                log("Too large: " + file.getName() + " (" + (file.length() / 1024) + " KB)");
                return;
            }
            byte[] data = new byte[(int) file.length()];
            FileInputStream fis = new FileInputStream(file);
            fis.read(data);
            fis.close();

            if (editor != null) editor.setText(new String(data, StandardCharsets.UTF_8));
            if (tvFileName != null) tvFileName.setText(file.getName());
            currentFile = file;
            log("Opened: " + file.getName());
        } catch (Exception e) {
            log("Error: " + e.getMessage());
        }
    }

    private void saveCurrentFile() {
        if (currentFile == null) {
            log("No file open");
            return;
        }
        if (editor == null) return;
        try {
            FileOutputStream fos = new FileOutputStream(currentFile);
            fos.write(editor.getText().toString().getBytes(StandardCharsets.UTF_8));
            fos.close();
            log("Saved: " + currentFile.getName());
            Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            log("Save error: " + e.getMessage());
        }
    }

    // ---------- GERÇEK BUILD ----------
    private void triggerBuild() {
        log("──────────────────────────");
        log("Build requested...");

        if (!isTermuxInstalled()) {
            log("Termux not installed!");
            log("Install from F-Droid: https://f-droid.org/packages/com.termux/");
            return;
        }

        if (!isTermuxAllowExternalApps()) {
            log("Termux allow-external-apps not set!");
            log("Run in Termux:");
            log("  mkdir -p ~/.termux");
            log("  echo 'allow-external-apps=true' >> ~/.termux/termux.properties");
            log("  termux-reload-settings");
            log("Then try again.");
            return;
        }

        File logFile = new File(projectRoot, "build.log");
        if (logFile.exists()) logFile.delete();

        try {
            Intent intent = new Intent();
            intent.setClassName("com.termux", "com.termux.app.RunCommandService");
            intent.setAction("com.termux.RUN_COMMAND");
            intent.putExtra("com.termux.RUN_COMMAND_PATH",
                    "/data/data/com.termux/files/usr/bin/bash");
            intent.putExtra("com.termux.RUN_COMMAND_ARGUMENTS", new String[]{
                    "-c",
                    "export PATH=$HOME/tools/gradle-8.7/bin:$PATH; " +
                    "export ANDROID_HOME=$HOME/android-sdk; " +
                    "export JAVA_HOME=/data/data/com.termux/files/usr/lib/jvm/java-21-openjdk; " +
                    "cd " + projectRoot.getAbsolutePath() + " && " +
                    "gradle assembleDebug --no-daemon 2>&1 | tee build.log"
            });
            intent.putExtra("com.termux.RUN_COMMAND_WORKDIR", projectRoot.getAbsolutePath());
            intent.putExtra("com.termux.RUN_COMMAND_BACKGROUND", true);
            intent.putExtra("com.termux.RUN_COMMAND_SESSION_ACTION", "0");
            startService(intent);

            log("Intent sent to Termux. Watching build.log...");
            watchBuildLog();
        } catch (Exception e) {
            log("Intent failed: " + e.getMessage());
            log("Manual: cd " + projectRoot.getAbsolutePath() + " && gradle assembleDebug");
        }
    }

    private void watchBuildLog() {
        final File logFile = new File(projectRoot, "build.log");
        lastLogSize = 0;

        if (logWatcher != null) handler.removeCallbacks(logWatcher);

        logWatcher = new Runnable() {
            @Override
            public void run() {
                if (logFile.exists()) {
                    long size = logFile.length();
                    if (size > lastLogSize) {
                        try {
                            RandomAccessFile raf = new RandomAccessFile(logFile, "r");
                            raf.seek(lastLogSize);
                            byte[] buf = new byte[(int) (size - lastLogSize)];
                            raf.readFully(buf);
                            raf.close();

                            String chunk = new String(buf, StandardCharsets.UTF_8);
                            if (output != null) output.append(chunk);
                            lastLogSize = size;

                            if (outputScroll != null) {
                                outputScroll.post(() -> outputScroll.fullScroll(View.FOCUS_DOWN));
                            }

                            if (chunk.contains("BUILD SUCCESSFUL")) {
                                log("");
                                log(">>> BUILD SUCCESSFUL <<<");
                                log("APK: " + projectRoot.getAbsolutePath()
                                        + "/app/build/outputs/apk/debug/app-debug.apk");
                                return;
                            }
                            if (chunk.contains("BUILD FAILED") || chunk.contains("FAILURE:")) {
                                log("");
                                log(">>> BUILD FAILED <<<");
                                return;
                            }
                        } catch (Exception e) {
                            log("Log read error: " + e.getMessage());
                        }
                    }
                }
                handler.postDelayed(this, 2000);
            }
        };
        handler.post(logWatcher);
    }

    private void log(String msg) {
        if (output != null) output.append("\n" + msg);
        if (outputScroll != null) {
            outputScroll.post(() -> outputScroll.fullScroll(View.FOCUS_DOWN));
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (logWatcher != null) handler.removeCallbacks(logWatcher);
    }
}
