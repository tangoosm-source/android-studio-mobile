#include <jni.h>
#include <pty.h>
#include <unistd.h>
#include <sys/wait.h>
#include <sys/ioctl.h>
#include <termios.h>
#include <fcntl.h>
#include <cstring>
#include <cstdlib>
#include <signal.h>
#include <string>

static int master_fd = -1;
static pid_t child_pid = -1;

extern "C" JNIEXPORT jint JNICALL
Java_com_example_androidstudio_TerminalActivity_createPty(JNIEnv* env, jobject /* this */) {
    int fd;
    struct winsize ws;
    ws.ws_col = 80;
    ws.ws_row = 24;

    child_pid = forkpty(&fd, nullptr, nullptr, &ws);
    if (child_pid == 0) {
        // Çocuk süreç: shell başlat
        setenv("TERM", "xterm-256color", 1);
        setenv("HOME", "/data/data/com.termux/files/home", 1);
        setenv("PATH", "/data/data/com.termux/files/usr/bin:/data/data/com.termux/files/home/tools/gradle-8.7/bin", 1);
        execl("/data/data/com.termux/files/usr/bin/bash", "bash", "-l", nullptr);
        _exit(1);
    } else if (child_pid < 0) {
        return -1;
    }
    master_fd = fd;
    // Non-blocking okuma için
    int flags = fcntl(master_fd, F_GETFL, 0);
    fcntl(master_fd, F_SETFL, flags | O_NONBLOCK);
    return master_fd;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_example_androidstudio_TerminalActivity_readPty(JNIEnv* env, jobject /* this */, jbyteArray buffer) {
    if (master_fd < 0) return -1;
    jbyte* bytes = env->GetByteArrayElements(buffer, nullptr);
    jsize len = env->GetArrayLength(buffer);
    ssize_t n = read(master_fd, bytes, len);
    env->ReleaseByteArrayElements(buffer, bytes, 0);
    return (jint)n;
}

extern "C" JNIEXPORT void JNICALL
Java_com_example_androidstudio_TerminalActivity_writePty(JNIEnv* env, jobject /* this */, jbyteArray data) {
    if (master_fd < 0) return;
    jbyte* bytes = env->GetByteArrayElements(data, nullptr);
    jsize len = env->GetArrayLength(data);
    write(master_fd, bytes, len);
    env->ReleaseByteArrayElements(data, bytes, JNI_ABORT);
}

extern "C" JNIEXPORT void JNICALL
Java_com_example_androidstudio_TerminalActivity_resizePty(JNIEnv* env, jobject /* this */, jint cols, jint rows) {
    if (master_fd < 0) return;
    struct winsize ws;
    ws.ws_col = cols;
    ws.ws_row = rows;
    ioctl(master_fd, TIOCSWINSZ, &ws);
}

extern "C" JNIEXPORT void JNICALL
Java_com_example_androidstudio_TerminalActivity_closePty(JNIEnv* env, jobject /* this */) {
    if (master_fd >= 0) {
        close(master_fd);
        master_fd = -1;
    }
    if (child_pid > 0) {
        kill(child_pid, SIGHUP);
        waitpid(child_pid, nullptr, 0);
        child_pid = -1;
    }
}
