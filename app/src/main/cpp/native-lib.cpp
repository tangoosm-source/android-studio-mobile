#include <jni.h>
#include <unistd.h>
#include <sys/wait.h>
#include <sys/ioctl.h>
#include <termios.h>
#include <fcntl.h>
#include <signal.h>
#include <cstring>
#include <cstdio>
#include <cstdlib>
#include <linux/tty.h>

static int master_fd = -1;
static pid_t child_pid = -1;

extern "C" JNIEXPORT jint JNICALL
Java_com_example_androidstudio_TerminalActivity_createPty(JNIEnv* env, jobject /* this */) {
    int master = open("/dev/ptmx", O_RDWR | O_NOCTTY);
    if (master < 0) return -1;

    // Slave'i unlock et
    int unlock = 0;
    if (ioctl(master, TIOCSPTLCK, &unlock) < 0) {
        close(master);
        return -1;
    }

    // Slave PTY numarasını al
    int ptn = 0;
    if (ioctl(master, TIOCGPTN, &ptn) < 0) {
        close(master);
        return -1;
    }

    char slave_path[64];
    snprintf(slave_path, sizeof(slave_path), "/dev/pts/%d", ptn);

    int slave = open(slave_path, O_RDWR | O_NOCTTY);
    if (slave < 0) {
        close(master);
        return -1;
    }

    pid_t pid = fork();
    if (pid < 0) {
        close(master);
        close(slave);
        return -1;
    }

    if (pid == 0) {
        // Child: yeni oturum + slave'i kontrol terminali yap
        close(master);
        setsid();
        ioctl(slave, TIOCSCTTY, 0);
        dup2(slave, 0);
        dup2(slave, 1);
        dup2(slave, 2);
        if (slave > 2) close(slave);

        setenv("TERM", "xterm-256color", 1);
        setenv("HOME", "/data/local/tmp", 1);
        setenv("PATH", "/system/bin:/system/xbin:/vendor/bin:/product/bin", 1);

        // /system/bin/sh (mksh) — Android'de her zaman var
        execl("/system/bin/sh", "sh", "-i", nullptr);
        _exit(127);
    }

    // Parent
    close(slave);
    master_fd = master;
    child_pid = pid;

    // Non-blocking okuma
    int flags = fcntl(master_fd, F_GETFL, 0);
    fcntl(master_fd, F_SETFL, flags | O_NONBLOCK);

    // İlk boyut
    struct winsize ws;
    ws.ws_col = 80;
    ws.ws_row = 24;
    ioctl(master_fd, TIOCSWINSZ, &ws);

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
        waitpid(child_pid, nullptr, WNOHANG);
        child_pid = -1;
    }
}
