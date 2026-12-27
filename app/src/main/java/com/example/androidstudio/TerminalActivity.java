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

    // Native metodlar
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
        btnClear.setOnClickListener(v -> {
            termOut.setText("");
        });

        btnRun.setOnClickListener(v -> sendInput(termInput.getText().toString() + "\n"));
        termInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_GO
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                        && event.getAction() == KeyEvent.ACTION_DOWN)) {
                sendInput(termInput.getText().toString() + "\n");
                termInput.setText("");
                return true;
            }
            return false;
        });

        // PTY başlat
        int fd = createPty();
        if (fd < 0) {
            append("PTY oluşturulamadı. Termux'ta bash var mı?\n");
            return;
        }
        append("Gerçek terminal hazır. Komut yaz.\n");
        startReadLoop();
    }

    private void startReadLoop() {
        new Thread(() -> {
            byte[] buf = new byte[4096];
            while (running) {
                int n = readPty(buf);
                if (n > 0) {
                    String s = new String(buf, 0, n, StandardCharsets.UTF_8);
                    handler.post(() -> append(s));
                } else if (n < 0) {
                    // EAGAIN / would block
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
