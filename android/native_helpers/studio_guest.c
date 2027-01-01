// Private Ubuntu mount namespace. No user command or environment is evaluated by su.
#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <grp.h>
#include <limits.h>
#include <sched.h>
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mount.h>
#include <sys/prctl.h>
#include <sys/stat.h>
#include <sys/statvfs.h>
#include <sys/wait.h>
#include <unistd.h>

#define FALLBACK 125
#define REQUIRE(x) do { if (!(x)) return FALLBACK; } while (0)
static volatile sig_atomic_t committed;
static void running(int sig) { (void)sig; committed = 1; }

// Resolve mount targets one component at a time without following guest symlinks.
static int directory(int base, const char *path) {
    char buf[PATH_MAX], *save = NULL;
    if (strlen(path) >= sizeof(buf)) return -1;
    strcpy(buf, path);
    int fd = dup(base);
    for (char *p = strtok_r(buf, "/", &save); p && fd >= 0; p = strtok_r(NULL, "/", &save)) {
        int next = -1;
        if (strcmp(p, "..") && strcmp(p, "."))
            next = openat(fd, p, O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC | O_RDONLY);
        close(fd);
        fd = next;
    }
    return fd;
}

static int bind_dir(int base, const char *source, const char *target, unsigned long flags) {
    int fd = directory(base, target);
    if (fd < 0) return 0;
    char path[64];
    snprintf(path, sizeof(path), "/proc/self/fd/%d", fd);
    int ok = mount(source, path, NULL, MS_BIND, NULL) == 0;
    close(fd);
    if (!ok) return 0;
    fd = directory(base, target);
    if (fd < 0) return 0;
    snprintf(path, sizeof(path), "/proc/self/fd/%d", fd);
    // Retain restrictive host mount flags, never turn a noexec volume executable.
    struct statvfs fs;
    if (fstatvfs(fd, &fs) != 0) { close(fd); return 0; }
    flags |= fs.f_flag & (MS_RDONLY | MS_NOSUID | MS_NODEV | MS_NOEXEC);
    ok = mount(NULL, path, NULL, MS_BIND | MS_REMOUNT | MS_NOSUID | flags, NULL) == 0;
    close(fd);
    return ok;
}

static int enter(pid_t parent) {
    REQUIRE(getuid() == 0 && parent > 1);
    char path[80], cmd[256 * 1024];
    snprintf(path, sizeof(path), "/proc/%d/cmdline", parent);
    int fd = open(path, O_RDONLY | O_CLOEXEC);
    struct stat st;
    REQUIRE(fd >= 0 && !fstat(fd, &st) && st.st_uid >= 10000);
    uid_t uid = st.st_uid;
    size_t bytes = 0;
    ssize_t n;
    while ((n = read(fd, cmd + bytes, sizeof(cmd) - bytes)) > 0) bytes += n;
    close(fd);
    REQUIRE(n == 0 && bytes && bytes < sizeof(cmd) && !cmd[bytes - 1]);
    char *av[2048];
    int count = 0;
    for (size_t i = 0; i < bytes; i += strlen(cmd + i) + 1) {
        REQUIRE(count < 2047);
        av[count++] = cmd + i;
    }
    av[count] = NULL;
    REQUIRE(count >= 6 && !strcmp(av[1], "--launch") && !strcmp(av[4], "/usr/bin/env"));
    const char *data = av[2];
    char expected[160];
    snprintf(expected, sizeof(expected), "/data/user/%u/com.modelstudio.mobile", uid / 100000);
    REQUIRE(!strncmp(data, expected, strlen(expected)));
    const char *suffix = data + strlen(expected);
    REQUIRE(!*suffix || !strcmp(suffix, ".review") || !strcmp(suffix, ".debug"));
    int app = open(data, O_DIRECTORY | O_CLOEXEC | O_NOFOLLOW | O_RDONLY);
    REQUIRE(app >= 0 && !fstat(app, &st) && st.st_uid == uid);
    int base = directory(app, "files/ubuntu/rootfs");
    int home = directory(app, "files/home");
    REQUIRE(base >= 0 && home >= 0 && !fstat(base, &st) && st.st_uid == uid);
    REQUIRE(!unshare(CLONE_NEWNS) && !mount(NULL, "/", NULL, MS_REC | MS_PRIVATE, NULL));
    char src[64];
    snprintf(src, sizeof(src), "/proc/self/fd/%d", home);
    REQUIRE(bind_dir(base, src, "root", MS_NODEV));
    snprintf(src, sizeof(src), "/proc/self/fd/%d", app);
    REQUIRE(bind_dir(base, src, data, MS_NODEV));
    if (uid < 100000) {
        char alias[180];
        snprintf(alias, sizeof(alias), "/data/data/%s", strrchr(data, '/') + 1);
        REQUIRE(bind_dir(base, src, alias, MS_NODEV));
    }
    REQUIRE(bind_dir(base, "/dev", "dev", MS_NOEXEC));
    REQUIRE(bind_dir(base, "/dev/pts", "dev/pts", MS_NOEXEC));
    REQUIRE(bind_dir(base, "/proc", "proc", MS_RDONLY | MS_NODEV | MS_NOEXEC));
    REQUIRE(!fchdir(base) && !chroot(".") && !chdir("/"));
    close(base); close(home); close(app);
    gid_t groups[] = {uid, 3003, 3004};
    REQUIRE(!prctl(PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0));
    REQUIRE(!setgroups(3, groups) && !setresgid(uid, uid, uid) && !setresuid(uid, uid, uid));
    REQUIRE(geteuid() == uid && !chdir(av[3]) && !access("/usr/bin/env", X_OK));
    // Confirm the dynamic linker, SELinux domain and filesystem permit guest execution
    // before declaring the handoff. Only this probe can be retried through PRoot.
    pid_t probe = fork();
    REQUIRE(probe >= 0);
    if (!probe) { execle("/usr/bin/true", "true", NULL, (char *const[]){NULL}); _exit(126); }
    int status;
    REQUIRE(waitpid(probe, &status, 0) == probe && status == 0);
    // su may fork into a different process group. Keep an independent
    // lease and reap the guest if its original Android supervisor disappears.
    char lease_path[PATH_MAX];
    snprintf(lease_path, sizeof(lease_path), "%s/files/.ubuntu-use", data);
    int lease = open(lease_path, O_RDONLY | O_NOFOLLOW | O_CLOEXEC);
    struct flock lock = {.l_type = F_RDLCK, .l_whence = SEEK_SET};
    REQUIRE(lease >= 0 && fcntl(lease, F_SETLK, &lock) == 0);
    REQUIRE(!kill(parent, SIGUSR1));
    int batch = !isatty(STDIN_FILENO);
    pid_t supervisor = getpid();
    pid_t guest = fork();
    if (guest < 0) return 126;
    if (!guest) {
        if (batch && setpgid(0, 0)) _exit(126);
        if (prctl(PR_SET_PDEATHSIG, SIGKILL) || getppid() != supervisor) _exit(126);
        execve("/usr/bin/env", av + 4, (char *const[]){NULL});
        _exit(126);
    }
    for (;;) {
        pid_t done = waitpid(guest, &status, WNOHANG);
        if (done == guest) break;
        if (done < 0 && errno != EINTR) return 126;
        if (kill(parent, 0) && errno == ESRCH) {
            if (batch) kill(-guest, SIGKILL);
            kill(guest, SIGKILL);
            waitpid(guest, NULL, 0);
            return 130;
        }
        usleep(100000);
    }
    if (batch) kill(-guest, SIGKILL);
    return WIFEXITED(status) ? WEXITSTATUS(status) : 128 + WTERMSIG(status);
}

int main(int argc, char **argv) {
    if (argc == 3 && !strcmp(argv[1], "--enter")) return enter(atoi(argv[2]));
    if (argc >= 3 && !strcmp(argv[1], "--group")) {
        if (setsid() < 0 && getpgrp() != getpid()) return 126;
        if (prctl(PR_SET_PDEATHSIG, SIGKILL) || getppid() == 1) return 126;
        dprintf(STDERR_FILENO, "MS-GROUP:%d\n", getpid());
        execv(argv[2], argv + 2);
        return 126;
    }
    REQUIRE(argc >= 6 && !strcmp(argv[1], "--launch") && getuid() >= 10000);
    char lock[PATH_MAX];
    snprintf(lock, sizeof(lock), "%s/files/.ubuntu-use", argv[2]);
    int lease = open(lock, O_RDWR | O_CREAT | O_NOFOLLOW | O_CLOEXEC, 0600);
    struct flock readlock = {.l_type = F_RDLCK, .l_whence = SEEK_SET};
    REQUIRE(lease >= 0 && fcntl(lease, F_SETLK, &readlock) == 0);
    char exe[PATH_MAX], command[PATH_MAX + 64];
    ssize_t len = readlink("/proc/self/exe", exe, sizeof(exe) - 1);
    REQUIRE(len > 0 && len < (ssize_t)sizeof(exe) - 1);
    exe[len] = 0;
    REQUIRE(!strncmp(exe, "/data/app/", 10) && !strchr(exe, '\''));
    snprintf(command, sizeof(command), "exec '%s' --enter %d", exe, getpid());
    sigset_t ready;
    sigemptyset(&ready);
    sigaddset(&ready, SIGUSR1);
    REQUIRE(signal(SIGUSR1, running) != SIG_ERR && !sigprocmask(SIG_UNBLOCK, &ready, NULL));
    pid_t child = fork();
    REQUIRE(child >= 0);
    if (!child) {
        clearenv();
        setenv("PATH", "/system/bin:/system/xbin:/sbin:/su/bin:/vendor/bin:/product/bin", 1);
        execlp("su", "su", "-c", command, NULL);
        _exit(127);
    }
    int result;
    while (waitpid(child, &result, 0) < 0) if (errno != EINTR) return 126;
    if (!committed) return FALLBACK;
    if (!WIFEXITED(result) || WEXITSTATUS(result) == FALLBACK) return 126;
    return WEXITSTATUS(result);
}
