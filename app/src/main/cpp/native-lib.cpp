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

#ifndef TIOCSPTLCK
#define TIOCSPTLCK 0x40045431
#endif
#ifndef TIOCGPTN
#define TIOCGPTN 0x80045430
#endif

static int master_fd = -1;
static pid_t child_pid = -1;

extern "C" JNIEXPORT jint JNICALL
Java_com_example_androidstudio_TerminalActivity_createPty(
        JNIEnv* env, jobject /* this */,
        jstring prefixPath, jstring homePath) {

    const char* prefix_c = env->GetStringUTFChars(prefixPath, nullptr);
    const char* home_c = env->GetStringUTFChars(homePath, nullptr);
    char prefix[400], home[400];
    strncpy(prefix, prefix_c, sizeof(prefix) - 1); prefix[sizeof(prefix) - 1] = 0;
    strncpy(home, home_c, sizeof(home) - 1); home[sizeof(home) - 1] = 0;
    env->ReleaseStringUTFChars(prefixPath, prefix_c);
    env->ReleaseStringUTFChars(homePath, home_c);

    int master = open("/dev/ptmx", O_RDWR | O_NOCTTY);
    if (master < 0) return -1;

    int unlock = 0;
    if (ioctl(master, TIOCSPTLCK, &unlock) < 0) { close(master); return -1; }

    int ptn = 0;
    if (ioctl(master, TIOCGPTN, &ptn) < 0) { close(master); return -1; }

    char slave_path[64];
    snprintf(slave_path, sizeof(slave_path), "/dev/pts/%d", ptn);

    int slave = open(slave_path, O_RDWR | O_NOCTTY);
    if (slave < 0) { close(master); return -1; }

    pid_t pid = fork();
    if (pid < 0) { close(master); close(slave); return -1; }

    if (pid == 0) {
        close(master);
        setsid();
        ioctl(slave, TIOCSCTTY, 0);
        dup2(slave, 0);
        dup2(slave, 1);
        dup2(slave, 2);
        if (slave > 2) close(slave);

        setenv("TERM", "xterm-256color", 1);
        setenv("HOME", home, 1);
        setenv("PREFIX", prefix, 1);
        setenv("TERMUX_PREFIX", prefix, 1);

        char pathBuf[700];
        snprintf(pathBuf, sizeof(pathBuf), "%s/bin:/system/bin:/system/xbin", prefix);
        setenv("PATH", pathBuf, 1);

        char ldBuf[500];
        snprintf(ldBuf, sizeof(ldBuf), "%s/lib", prefix);
        setenv("LD_LIBRARY_PATH", ldBuf, 1);

        char execLdBuf[500];
        snprintf(execLdBuf, sizeof(execLdBuf), "%s/lib/libtermux-exec-ld-preload.so", prefix);
        if (access(execLdBuf, R_OK) == 0) {
            setenv("LD_PRELOAD", execLdBuf, 1);
        }

        char aptConfBuf[500];
        snprintf(aptConfBuf, sizeof(aptConfBuf), "%s/etc/apt/apt.conf", prefix);
        setenv("APT_CONFIG", aptConfBuf, 1);

        char dpkgBuf[500];
        snprintf(dpkgBuf, sizeof(dpkgBuf), "%s/var/lib/dpkg", prefix);
        setenv("DPKG_ADMINDIR", dpkgBuf, 1);

        char bashPath[500];
        snprintf(bashPath, sizeof(bashPath), "%s/bin/bash", prefix);

        if (access(bashPath, X_OK) == 0) {
            // Android 10+ W^X için linker64 ile başlat
            execl("/system/bin/linker64", "linker64", bashPath, "-i", nullptr);
            // olmazsa doğrudan dene
            execl(bashPath, "bash", "-i", nullptr);
        }
        execl("/system/bin/sh", "sh", "-i", nullptr);
        _exit(127);
    }

    close(slave);
    master_fd = master;
    child_pid = pid;

    int flags = fcntl(master_fd, F_GETFL, 0);
    fcntl(master_fd, F_SETFL, flags | O_NONBLOCK);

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
    if (master_fd >= 0) { close(master_fd); master_fd = -1; }
    if (child_pid > 0) {
        kill(child_pid, SIGHUP);
        waitpid(child_pid, nullptr, WNOHANG);
        child_pid = -1;
    }
}
