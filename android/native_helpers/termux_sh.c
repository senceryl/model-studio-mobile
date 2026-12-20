#include <limits.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

/*
 * Standalone Android ARM64 Embedded Termux shell bridge (libtermux_sh.so).
 *
 * Uses an app-private lightweight PRoot rootfs (`-r <AGY_TERMUX_ROOTFS>`) so
 * guest `/data/data/com.termux/files/usr` and `/data/data/com.termux/files/home`
 * are 100% owned by this app and NEVER traverse host `/data/data/com.termux`
 * (which causes EACCES / SELinux avc:denied when external Termux is installed).
 *
 * Linked ONLY against Android Bionic libc.so.
 */

static const char *base_name(const char *path) {
    if (!path) return "bash";
    const char *slash = strrchr(path, '/');
    return slash ? (slash + 1) : path;
}

static int path_exists(const char *path) {
    return path && path[0] != '\0' && access(path, F_OK) == 0;
}

static int dir_exists(const char *path) {
    struct stat st;
    return path && path[0] != '\0' && stat(path, &st) == 0 && S_ISDIR(st.st_mode);
}

static void add_bind(char **pargv, int *idx, int max_args, const char *spec) {
    if (!spec || spec[0] == '\0') return;
    if (*idx + 2 >= max_args) return;
    pargv[(*idx)++] = (char *)"-b";
    pargv[(*idx)++] = (char *)spec;
}

static void add_host_bind_if_exists(char **pargv, int *idx, int max_args, const char *host_path) {
    if (path_exists(host_path)) {
        add_bind(pargv, idx, max_args, host_path);
    }
}

int main(int argc, char **argv) {
    const char *prog = base_name(argc > 0 ? argv[0] : "bash");
    const char *in_proot = getenv("AGY_IN_TERMUX_PROOT");

    int is_termux_exec = (strcmp(prog, "termux-exec") == 0);
    const char *target_bin = "/data/data/com.termux/files/usr/bin/bash";
    int arg_start = 1;

    if (is_termux_exec) {
        if (argc < 2) {
            fprintf(stderr, "Usage: termux-exec <command> [args...]\n");
            return 1;
        }
        target_bin = argv[1];
        arg_start = 2;
    } else if (strcmp(prog, "pkg") == 0) {
        target_bin = "/data/data/com.termux/files/usr/bin/pkg";
    } else if (strcmp(prog, "apt") == 0) {
        target_bin = "/data/data/com.termux/files/usr/bin/apt";
    } else if (strcmp(prog, "apt-get") == 0) {
        target_bin = "/data/data/com.termux/files/usr/bin/apt-get";
    } else if (strcmp(prog, "dpkg") == 0) {
        target_bin = "/data/data/com.termux/files/usr/bin/dpkg";
    } else if (strcmp(prog, "git") == 0) {
        target_bin = "/data/data/com.termux/files/usr/bin/git";
    }

    // Prevent nested proot recursion if already inside embedded Termux proot
    if (in_proot && strcmp(in_proot, "1") == 0) {
        char **direct_argv = (char **)calloc((size_t)(argc - arg_start + 2), sizeof(char *));
        if (!direct_argv) return 127;
        direct_argv[0] = (char *)target_bin;
        for (int i = arg_start; i < argc; i++) {
            direct_argv[i - arg_start + 1] = argv[i];
        }
        execvp(target_bin, direct_argv);
        perror("termux-sh direct exec failed");
        return 127;
    }

    const char *proot_bin = getenv("AGY_PROOT_BIN");
    const char *proot_loader = getenv("AGY_PROOT_LOADER");
    const char *proot_lib_dir = getenv("AGY_PROOT_LIB_DIR");
    const char *termux_rootfs = getenv("AGY_TERMUX_ROOTFS");
    const char *termux_ready_file = getenv("AGY_TERMUX_READY_FILE");
    const char *termux_extracting_file = getenv("AGY_TERMUX_EXTRACTING_FILE");
    const char *termux_usr = getenv("AGY_TERMUX_USR");
    const char *termux_home = getenv("AGY_TERMUX_HOME");
    const char *termux_tmp = getenv("AGY_TERMUX_TMP");
    const char *agy_bin_dir = getenv("AGY_BIN_DIR");
    const char *app_data_dir = getenv("AGY_APP_DATA_DIR");
    const char *native_lib_dir = getenv("AGY_NATIVE_LIB_DIR");
    const char *verbose = getenv("AGY_TERMUX_VERBOSE");

    // If first-boot bootstrap extraction is actively in progress, wait briefly (up to 10s)
    if (termux_ready_file && !path_exists(termux_ready_file) &&
        termux_extracting_file && path_exists(termux_extracting_file)) {
        for (int attempt = 0; attempt < 100; attempt++) {
            usleep(100000); // 100ms
            if (path_exists(termux_ready_file) || !path_exists(termux_extracting_file)) {
                break;
            }
        }
    }

    // Check if embedded Termux bootstrap + rootfs are extracted and executable
    char bash_check[PATH_MAX];
    char env_check[PATH_MAX];
    char coreutils_check[PATH_MAX];
    char cert_check[PATH_MAX];
    int ready = 0;
    int has_env = 0;
    int has_coreutils = 0;
    int has_cert = 0;

    if (proot_bin && proot_loader && proot_lib_dir && termux_usr && termux_home && termux_tmp) {
        snprintf(bash_check, sizeof(bash_check), "%s/bin/bash", termux_usr);
        snprintf(env_check, sizeof(env_check), "%s/bin/env", termux_usr);
        snprintf(coreutils_check, sizeof(coreutils_check), "%s/bin/coreutils", termux_usr);
        snprintf(cert_check, sizeof(cert_check), "%s/etc/tls/cert.pem", termux_usr);

        int marker_ok = (!termux_ready_file || path_exists(termux_ready_file));
        if (marker_ok && access(bash_check, X_OK) == 0 && access(proot_bin, X_OK) == 0) {
            ready = 1;
            has_env = (access(env_check, X_OK) == 0);
            has_coreutils = (access(coreutils_check, X_OK) == 0);
            has_cert = (access(cert_check, R_OK) == 0);
        }
    }

    if (!ready) {
        // Graceful fallback to /system/bin/sh if bootstrap is not ready yet
        if (is_termux_exec) {
            execvp(argv[1], &argv[1]);
            perror("fallback execvp failed");
            return 127;
        }
        char **fb_argv = (char **)calloc((size_t)(argc + 1), sizeof(char *));
        if (!fb_argv) return 127;
        fb_argv[0] = (char *)"/system/bin/sh";
        for (int i = 1; i < argc; i++) {
            fb_argv[i] = argv[i];
        }
        execv("/system/bin/sh", fb_argv);
        perror("fallback /system/bin/sh failed");
        return 127;
    }

    char cwd[PATH_MAX];
    if (!getcwd(cwd, sizeof(cwd)) || cwd[0] == '\0') {
        snprintf(cwd, sizeof(cwd), "%s", termux_home);
    }

    // Prepare bind mount specs
    char bind_usr_data[PATH_MAX * 2];
    char bind_home_data[PATH_MAX * 2];
    char bind_usr_user0[PATH_MAX * 2];
    char bind_home_user0[PATH_MAX * 2];
    char bind_tmp[PATH_MAX * 2];
    char bind_app_data[PATH_MAX * 2];
    char bind_app_data_legacy[PATH_MAX * 2];
    char bind_native_lib[PATH_MAX * 2];
    char inner_path[PATH_MAX * 2];
    char host_path_for_proot[PATH_MAX * 2];

    snprintf(bind_usr_data, sizeof(bind_usr_data), "%s:/data/data/com.termux/files/usr", termux_usr);
    snprintf(bind_home_data, sizeof(bind_home_data), "%s:/data/data/com.termux/files/home", termux_home);
    snprintf(bind_usr_user0, sizeof(bind_usr_user0), "%s:/data/user/0/com.termux/files/usr", termux_usr);
    snprintf(bind_home_user0, sizeof(bind_home_user0), "%s:/data/user/0/com.termux/files/home", termux_home);
    snprintf(bind_tmp, sizeof(bind_tmp), "%s/tmp:/tmp", termux_usr);

    if (agy_bin_dir && agy_bin_dir[0] != '\0') {
        snprintf(inner_path, sizeof(inner_path),
                 "PATH=/data/data/com.termux/files/usr/bin:%s:/system/bin:/vendor/bin",
                 agy_bin_dir);
        snprintf(host_path_for_proot, sizeof(host_path_for_proot),
                 "/data/data/com.termux/files/usr/bin:%s:/system/bin:/vendor/bin",
                 agy_bin_dir);
    } else {
        snprintf(inner_path, sizeof(inner_path),
                 "PATH=/data/data/com.termux/files/usr/bin:/system/bin:/vendor/bin");
        snprintf(host_path_for_proot, sizeof(host_path_for_proot),
                 "/data/data/com.termux/files/usr/bin:/system/bin:/vendor/bin");
    }

    // Configure proot runtime environment (ALWAYS set PATH so proot never sees $PATH=(null))
    setenv("PATH", host_path_for_proot, 1);
    setenv("LD_LIBRARY_PATH", proot_lib_dir, 1);
    setenv("PROOT_LOADER", proot_loader, 1);
    setenv("PROOT_TMP_DIR", termux_tmp, 1);
    setenv("PROOT_NO_SECCOMP", "1", 1);
    setenv("ANDROID_DATA", "/data", 0);
    setenv("ANDROID_ROOT", "/system", 0);

    int max_args = 96 + argc;
    char **pargv = (char **)calloc((size_t)max_args, sizeof(char *));
    if (!pargv) return 127;

    int idx = 0;
    pargv[idx++] = (char *)proot_bin;
    pargv[idx++] = (char *)"--link2symlink";

    if (verbose && strcmp(verbose, "1") == 0) {
        pargv[idx++] = (char *)"-v";
        pargv[idx++] = (char *)"5";
    }

    // Use isolated app-private rootfs when present (eliminates host /data/data/com.termux EACCES!)
    int using_rootfs = (termux_rootfs && dir_exists(termux_rootfs));
    if (using_rootfs) {
        pargv[idx++] = (char *)"-r";
        pargv[idx++] = (char *)termux_rootfs;

        // Bind core Android system partitions & virtual filesystems
        add_host_bind_if_exists(pargv, &idx, max_args, "/system");
        add_host_bind_if_exists(pargv, &idx, max_args, "/vendor");
        add_host_bind_if_exists(pargv, &idx, max_args, "/apex");
        add_host_bind_if_exists(pargv, &idx, max_args, "/linkerconfig");
        add_host_bind_if_exists(pargv, &idx, max_args, "/product");
        add_host_bind_if_exists(pargv, &idx, max_args, "/system_ext");
        add_host_bind_if_exists(pargv, &idx, max_args, "/odm");
        add_host_bind_if_exists(pargv, &idx, max_args, "/dev");
        add_host_bind_if_exists(pargv, &idx, max_args, "/proc");
        add_host_bind_if_exists(pargv, &idx, max_args, "/sys");
        add_host_bind_if_exists(pargv, &idx, max_args, "/etc");
        add_host_bind_if_exists(pargv, &idx, max_args, "/storage");
        add_host_bind_if_exists(pargv, &idx, max_args, "/sdcard");
        add_host_bind_if_exists(pargv, &idx, max_args, "/mnt");
        add_host_bind_if_exists(pargv, &idx, max_args, "/data/local/tmp");

        // Bind app's own data directory & nativeLibraryDir so workspace paths & device-ctl work
        if (app_data_dir && dir_exists(app_data_dir)) {
            snprintf(bind_app_data, sizeof(bind_app_data), "%s:%s", app_data_dir, app_data_dir);
            add_bind(pargv, &idx, max_args, bind_app_data);

            const char *pkg_name = base_name(app_data_dir);
            if (pkg_name && pkg_name[0] != '\0') {
                snprintf(bind_app_data_legacy, sizeof(bind_app_data_legacy),
                         "%s:/data/data/%s", app_data_dir, pkg_name);
                if (strcmp(bind_app_data_legacy, bind_app_data) != 0) {
                    add_bind(pargv, &idx, max_args, bind_app_data_legacy);
                }
            }
        }
        if (native_lib_dir && dir_exists(native_lib_dir)) {
            snprintf(bind_native_lib, sizeof(bind_native_lib), "%s:%s", native_lib_dir, native_lib_dir);
            add_bind(pargv, &idx, max_args, bind_native_lib);
        }

        // Bind /tmp to embedded Termux usr/tmp
        add_bind(pargv, &idx, max_args, bind_tmp);
    }

    // Bind embedded Termux usr & home into both /data/data and /data/user/0 paths
    add_bind(pargv, &idx, max_args, bind_usr_data);
    add_bind(pargv, &idx, max_args, bind_home_data);
    add_bind(pargv, &idx, max_args, bind_usr_user0);
    add_bind(pargv, &idx, max_args, bind_home_user0);

    // Ensure working directory is accessible inside guest rootfs
    const char *guest_cwd = cwd;
    if (using_rootfs) {
        int cwd_mapped = 0;
        if (app_data_dir && strncmp(cwd, app_data_dir, strlen(app_data_dir)) == 0) cwd_mapped = 1;
        else if (strncmp(cwd, "/data/data/com.termux", 21) == 0) cwd_mapped = 1;
        else if (strncmp(cwd, "/data/user/0/com.termux", 23) == 0) cwd_mapped = 1;
        else if (strncmp(cwd, "/sdcard", 7) == 0 || strncmp(cwd, "/storage", 8) == 0) cwd_mapped = 1;
        else if (strncmp(cwd, "/tmp", 4) == 0 || strncmp(cwd, "/data/local/tmp", 15) == 0) cwd_mapped = 1;
        if (!cwd_mapped) {
            guest_cwd = "/data/data/com.termux/files/home";
        }
    }

    pargv[idx++] = (char *)"-w";
    pargv[idx++] = (char *)guest_cwd;

    // Strip proot's LD_LIBRARY_PATH inside the guest and set full Termux environment
    if (has_env || has_coreutils) {
        if (has_env) {
            pargv[idx++] = (char *)"/data/data/com.termux/files/usr/bin/env";
        } else {
            pargv[idx++] = (char *)"/data/data/com.termux/files/usr/bin/coreutils";
            pargv[idx++] = (char *)"--coreutils-prog=env";
        }
        pargv[idx++] = (char *)"-u";
        pargv[idx++] = (char *)"LD_LIBRARY_PATH";
        pargv[idx++] = (char *)"PREFIX=/data/data/com.termux/files/usr";
        pargv[idx++] = (char *)"HOME=/data/data/com.termux/files/home";
        pargv[idx++] = (char *)"TMPDIR=/data/data/com.termux/files/usr/tmp";
        pargv[idx++] = (char *)"SHELL=/data/data/com.termux/files/usr/bin/bash";
        pargv[idx++] = (char *)"TERM=xterm-256color";
        pargv[idx++] = (char *)"LANG=C.UTF-8";
        pargv[idx++] = (char *)"DEBIAN_FRONTEND=noninteractive";
        pargv[idx++] = (char *)"AGY_IN_TERMUX_PROOT=1";
        if (has_cert) {
            pargv[idx++] = (char *)"SSL_CERT_FILE=/data/data/com.termux/files/usr/etc/tls/cert.pem";
            pargv[idx++] = (char *)"CURL_CA_BUNDLE=/data/data/com.termux/files/usr/etc/tls/cert.pem";
        }
        pargv[idx++] = inner_path;
    } else {
        setenv("PREFIX", "/data/data/com.termux/files/usr", 1);
        setenv("HOME", "/data/data/com.termux/files/home", 1);
        setenv("TMPDIR", "/data/data/com.termux/files/usr/tmp", 1);
        setenv("SHELL", "/data/data/com.termux/files/usr/bin/bash", 1);
        setenv("AGY_IN_TERMUX_PROOT", "1", 1);
    }

    pargv[idx++] = (char *)target_bin;
    for (int i = arg_start; i < argc && idx < max_args - 1; i++) {
        pargv[idx++] = argv[i];
    }
    pargv[idx] = NULL;

    execv(proot_bin, pargv);
    perror("termux-sh execv(libproot.so) failed");
    return 127;
}
