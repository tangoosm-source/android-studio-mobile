package com.example.androidstudio;

import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import java.nio.charset.StandardCharsets;

public class TerminalActivity extends AppCompatActivity {

    static {
        System.loadLibrary("terminal");
    }

    // Native metodlar — native-lib.cpp ile imza eşleşmeli
    public native int createPty(String prefixPath, String homePath);
    public native int readPty(byte[] buffer);
    public native void writePty(byte[] data);
    public native void resizePty(int cols, int rows);
    public native void closePty();

    private TextView termOut;
    private EditText termInput;
    private ScrollView termScroll;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean running = true;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_terminal);

        termOut = findViewById(R.id.termOut);
        termInput = findViewById(R.id.termInput);
        termScroll = findViewById(R.id.termScroll);
        View btnRun = findViewById(R.id.btnTermRun);
        View btnBack = findViewById(R.id.btnTermBack);
        View btnClear = findViewById(R.id.btnClearTerm);

        termOut.setTypeface(Typeface.MONOSPACE);
        termInput.setTypeface(Typeface.MONOSPACE);

        btnBack.setOnClickListener(v -> finish());
        btnClear.setOnClickListener(v -> termOut.setText(""));
        btnRun.setOnClickListener(v -> sendInput(termInput.getText().toString() + "\n"));

        termInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_GO
                    || actionId == EditorInfo.IME_ACTION_DONE
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                        && event.getAction() == KeyEvent.ACTION_DOWN)) {
                sendInput(termInput.getText().toString() + "\n");
                termInput.setText("");
                return true;
            }
            return false;
        });

        // Bootstrap kontrolü
        if (!BootstrapManager.isInstalled(this)) {
            append("İlk açılış: Termux bootstrap indiriliyor (~35 MB)...\n");
            append("Lütfen bekleyin. Wi-Fi'ye göre 1-3 dakika sürebilir.\n\n");

            BootstrapManager.install(this,
                (stage, pct) -> handler.post(() -> append("[" + pct + "%] " + stage + "\n")),
                (ok, msg) -> handler.post(() -> {
                    if (ok) {
                        append("\nBootstrap hazır: " + msg + "\n\n");
                    } else {
                        append("\nBootstrap başarısız: " + msg + "\n");
                        append("Sistem shell'i ile devam ediliyor.\n\n");
                    }
                    startPty();
                }));
        } else {
            startPty();
        }
    }

    private void startPty() {
        String prefix = BootstrapManager.getPrefix(this).getAbsolutePath();
        String home = BootstrapManager.getHome(this).getAbsolutePath();
        new java.io.File(home).mkdirs();

        int fd = createPty(prefix, home);
        if (fd < 0) {
            append("PTY oluşturulamadı.\n");
            return;
        }
        append("Terminal hazır. Komut yazabilirsin.\n");
        startReadLoop();
    }

    private void startReadLoop() {
        new Thread(() -> {
            byte[] buf = new byte[4096];
            while (running) {
                int n = readPty(buf);
                if (n > 0) {
                    String s = new String(buf, 0, n, StandardCharsets.UTF_8);
                    handler.post(() -> append(stripAnsi(s)));
                } else if (n < 0) {
                    try { Thread.sleep(50); } catch (InterruptedException ignored) {}
                } else {
                    handler.post(() -> append("\n[oturum kapandı]\n"));
                    break;
                }
            }
        }).start();
    }

    private void sendInput(String s) {
        writePty(s.getBytes(StandardCharsets.UTF_8));
    }

    private String stripAnsi(String s) {
        return s.replaceAll("\u001B\\[[0-9;]*[A-Za-z]", "")
                .replaceAll("\u001B\\][^\u0007]*\u0007", "");
    }

    private void append(String text) {
        termOut.append(text);
        termScroll.post(() -> termScroll.fullScroll(View.FOCUS_DOWN));
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        running = false;
        closePty();
    }
}
