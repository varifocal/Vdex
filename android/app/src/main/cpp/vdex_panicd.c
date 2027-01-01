#define _POSIX_C_SOURCE 200809L

#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <linux/input.h>
#include <poll.h>
#include <signal.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/stat.h>
#include <sys/types.h>
#include <sys/wait.h>
#include <time.h>
#include <unistd.h>

#define MAX_EVDEV_FDS       32
#define DEV_NAME_LEN        128
#define PATH_BUF_LEN        256
#define DEFAULT_WINDOW_MS   3500U
#define OVERLAY_WINDOW_MS   2500U
#define REQUIRED_COMBOS     3U
#define OVERLAY_COMBOS      2U
#define DEFAULT_GRACE_MS    220U
#define DEFAULT_LOG_PATH    "/data/adb/vdex/vdex_panicd.log"
#define DEFAULT_RESTORE_SH  "/data/adb/vdex/vdex_panic_restore.sh"
#define DEFAULT_PID_FILE    "/data/adb/vdex/vdex_panicd.pid"
#define DEFAULT_PACKAGE     "com.varifocal.vdex"
#define PANIC_ACTION        "moe.n4tsu.dextop.ACTION_PANIC_STOP"

#define BIT_ARRAY_BYTES(max_code) (((max_code) / 8U) + 1U)

enum {
    KEY_CAP_POWER   = 1U << 0,
    KEY_CAP_VOLUP   = 1U << 1,
    KEY_CAP_VOLDOWN = 1U << 2,
};

struct evdev_node {
    int fd;
    uint32_t caps;
    char path[PATH_BUF_LEN];
    char name[DEV_NAME_LEN];
};

enum combo_event {
    COMBO_NONE    = 0,
    COMBO_PANIC   = 1,
    COMBO_OVERLAY = 2,
};

struct panic_state {
    uint32_t pwr_mask;
    uint32_t volup_mask;
    uint32_t voldn_mask;
    bool combo_active;
    uint32_t combo_count;
    uint64_t last_combo_ms;
    uint32_t window_ms;
    bool overlay_chord_down;
    bool overlay_chord_tainted;
    uint32_t overlay_count;
    uint64_t last_overlay_ms;
};

struct daemon_config {
    const char *package_name;
    const char *restore_script;
    const char *log_path;
    const char *pid_file;
    const char *inject_path;
    const char *overlay_action;
    uint32_t window_ms;
    uint32_t grace_ms;
    bool list_only;
    bool dry_run;
    bool run_restore_in_dry_run;
    bool once;
};

static volatile sig_atomic_t g_stop_requested = 0;

static void handle_signal(int sig)
{
    (void)sig;
    g_stop_requested = 1;
}

static bool test_bit(const uint8_t *bits, size_t len, unsigned int code)
{
    size_t byte_idx = (size_t)(code / 8U);
    unsigned int bit_idx = code % 8U;
    if (byte_idx >= len) {
        return false;
    }
    return (bits[byte_idx] & (uint8_t)(1U << bit_idx)) != 0;
}

static uint64_t monotonic_ms(void)
{
    struct timespec ts;
    if (clock_gettime(CLOCK_MONOTONIC, &ts) != 0) {
        return 0;
    }
    return ((uint64_t)ts.tv_sec * 1000ULL) + ((uint64_t)ts.tv_nsec / 1000000ULL);
}

static void sleep_ms(uint32_t ms)
{
    struct timespec req;
    req.tv_sec = (time_t)(ms / 1000U);
    req.tv_nsec = (long)((ms % 1000U) * 1000000UL);
    while (nanosleep(&req, &req) == -1 && errno == EINTR) {
        if (g_stop_requested) {
            break;
        }
    }
}

static void format_wall_time(char *buf, size_t buf_len)
{
    time_t now = time(NULL);
    struct tm tm_now;
    if (localtime_r(&now, &tm_now) == NULL ||
        strftime(buf, buf_len, "%Y-%m-%d %H:%M:%S", &tm_now) == 0) {
        (void)snprintf(buf, buf_len, "1970-01-01 00:00:00");
    }
}

static void log_line(const char *log_path, const char *msg)
{
    char ts[32];
    format_wall_time(ts, sizeof(ts));

    int fd = open(log_path, O_WRONLY | O_CREAT | O_APPEND | O_NOFOLLOW | O_CLOEXEC, 0600);
    if (fd >= 0) {
        struct stat st;
        if (fstat(fd, &st) == 0 && S_ISREG(st.st_mode) && st.st_uid == geteuid()) {
            char line[512];
            int n = snprintf(line, sizeof(line), "[%s] %s\n", ts, msg);
            if (n > 0) {
                size_t to_write = (size_t)n < sizeof(line) ? (size_t)n : sizeof(line) - 1U;
                ssize_t ignored = write(fd, line, to_write);
                (void)ignored;
            }
        }
        (void)close(fd);
    }
    (void)fprintf(stderr, "vdex_panicd: [%s] %s\n", ts, msg);
}

static void panic_state_init(struct panic_state *st, uint32_t window_ms)
{
    memset(st, 0, sizeof(*st));
    st->window_ms = window_ms > 0U ? window_ms : DEFAULT_WINDOW_MS;
}

static enum combo_event panic_state_feed(struct panic_state *st, size_t dev_idx,
                                         uint16_t type, uint16_t code, int32_t value,
                                         uint64_t now_ms)
{
    if (type != EV_KEY || dev_idx >= MAX_EVDEV_FDS) {
        return COMBO_NONE;
    }
    // ignore auto-repeat (value == 2); only edge transitions update held masks
    if (value != 0 && value != 1) {
        return COMBO_NONE;
    }

    uint32_t bit = 1U << (uint32_t)dev_idx;
    switch (code) {
    case KEY_POWER:
        if (value == 1) {
            st->pwr_mask |= bit;
        } else {
            st->pwr_mask &= ~bit;
        }
        break;
    case KEY_VOLUMEUP:
        if (value == 1) {
            st->volup_mask |= bit;
        } else {
            st->volup_mask &= ~bit;
        }
        break;
    case KEY_VOLUMEDOWN:
        if (value == 1) {
            st->voldn_mask |= bit;
        } else {
            st->voldn_mask &= ~bit;
        }
        break;
    default:
        return COMBO_NONE;
    }

    bool pwr_down = st->pwr_mask != 0U;
    bool volup_down = st->volup_mask != 0U;
    bool voldn_down = st->voldn_mask != 0U;
    bool all_down = pwr_down && volup_down && voldn_down;

    if (voldn_down) {
        // Any 3-button press taints the current chord so it never fires the 2-button overlay combo.
        st->overlay_chord_tainted = true;
        st->overlay_chord_down = false;
    }

    if (all_down && !st->combo_active) {
        st->combo_active = true;
        st->overlay_count = 0U;
        if (st->combo_count == 0U ||
            now_ms < st->last_combo_ms ||
            (now_ms - st->last_combo_ms) > (uint64_t)st->window_ms) {
            st->combo_count = 1U;
        } else {
            st->combo_count++;
        }
        st->last_combo_ms = now_ms;

        if (st->combo_count >= REQUIRED_COMBOS) {
            st->combo_count = 0U;
            return COMBO_PANIC;
        }
    } else if (!all_down) {
        st->combo_active = false;
    }

    enum combo_event result = COMBO_NONE;
    if (pwr_down && volup_down && !voldn_down && !st->overlay_chord_tainted) {
        st->overlay_chord_down = true;
    } else if (st->overlay_chord_down && (!pwr_down || !volup_down)) {
        st->overlay_chord_down = false;
        if (!st->overlay_chord_tainted) {
            if (st->overlay_count == 0U ||
                now_ms < st->last_overlay_ms ||
                (now_ms - st->last_overlay_ms) > (uint64_t)OVERLAY_WINDOW_MS) {
                st->overlay_count = 1U;
            } else {
                st->overlay_count++;
            }
            st->last_overlay_ms = now_ms;
            if (st->overlay_count >= OVERLAY_COMBOS) {
                st->overlay_count = 0U;
                result = COMBO_OVERLAY;
            }
        }
    }

    if (!pwr_down && !volup_down && !voldn_down) {
        st->overlay_chord_tainted = false;
    }

    return result;
}

static bool probe_evdev(const char *path, struct evdev_node *out)
{
    int fd = open(path, O_RDONLY | O_NONBLOCK | O_CLOEXEC);
    if (fd < 0) {
        return false;
    }

    uint8_t ev_bits[BIT_ARRAY_BYTES(EV_MAX)];
    memset(ev_bits, 0, sizeof(ev_bits));
    if (ioctl(fd, EVIOCGBIT(0, sizeof(ev_bits)), ev_bits) < 0 ||
        !test_bit(ev_bits, sizeof(ev_bits), EV_KEY)) {
        (void)close(fd);
        return false;
    }

    uint8_t key_bits[BIT_ARRAY_BYTES(KEY_MAX)];
    memset(key_bits, 0, sizeof(key_bits));
    if (ioctl(fd, EVIOCGBIT(EV_KEY, sizeof(key_bits)), key_bits) < 0) {
        (void)close(fd);
        return false;
    }

    uint32_t caps = 0U;
    if (test_bit(key_bits, sizeof(key_bits), KEY_POWER)) {
        caps |= KEY_CAP_POWER;
    }
    if (test_bit(key_bits, sizeof(key_bits), KEY_VOLUMEUP)) {
        caps |= KEY_CAP_VOLUP;
    }
    if (test_bit(key_bits, sizeof(key_bits), KEY_VOLUMEDOWN)) {
        caps |= KEY_CAP_VOLDOWN;
    }

    if (caps == 0U) {
        (void)close(fd);
        return false;
    }

    memset(out, 0, sizeof(*out));
    out->fd = fd;
    out->caps = caps;
    (void)snprintf(out->path, sizeof(out->path), "%s", path);
    if (ioctl(fd, EVIOCGNAME(sizeof(out->name) - 1U), out->name) < 0) {
        (void)snprintf(out->name, sizeof(out->name), "unknown");
    }
    out->name[sizeof(out->name) - 1U] = '\0';
    return true;
}

static size_t scan_evdev_devices(struct evdev_node *nodes, size_t max_nodes)
{
    DIR *dir = opendir("/dev/input");
    if (dir == NULL) {
        return 0;
    }

    size_t count = 0;
    struct dirent *ent = NULL;
    while ((ent = readdir(dir)) != NULL && count < max_nodes) {
        if (strncmp(ent->d_name, "event", 5) != 0) {
            continue;
        }
        char full_path[PATH_BUF_LEN];
        int n = snprintf(full_path, sizeof(full_path), "/dev/input/%s", ent->d_name);
        if (n <= 0 || (size_t)n >= sizeof(full_path)) {
            continue;
        }
        if (probe_evdev(full_path, &nodes[count])) {
            count++;
        }
    }

    (void)closedir(dir);
    return count;
}

static bool valid_package_name(const char *pkg)
{
    if (pkg == NULL || pkg[0] == '\0' || strlen(pkg) > 128U) {
        return false;
    }
    for (size_t i = 0; pkg[i] != '\0'; i++) {
        char c = pkg[i];
        bool ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') ||
                  (c >= '0' && c <= '9') || c == '.' || c == '_';
        if (!ok) {
            return false;
        }
    }
    return true;
}

static bool valid_safe_path(const char *path)
{
    if (path == NULL || path[0] != '/' || strlen(path) > 200U) {
        return false;
    }
    if (strstr(path, "..") != NULL || strstr(path, "//") != NULL) {
        return false;
    }
    for (size_t i = 0; path[i] != '\0'; i++) {
        char c = path[i];
        bool ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') ||
                  (c >= '0' && c <= '9') || c == '/' || c == '.' ||
                  c == '_' || c == '-';
        if (!ok) {
            return false;
        }
    }
    return true;
}

static bool is_trusted_executable_file(const char *path)
{
    if (!valid_safe_path(path)) {
        return false;
    }
    int fd = open(path, O_RDONLY | O_NOFOLLOW | O_CLOEXEC);
    if (fd < 0) {
        return false;
    }
    struct stat st;
    bool trusted = (fstat(fd, &st) == 0 &&
                    S_ISREG(st.st_mode) &&
                    st.st_uid == geteuid() &&
                    (st.st_mode & (S_IWGRP | S_IWOTH)) == 0 &&
                    (st.st_mode & S_IXUSR) != 0);
    (void)close(fd);
    return trusted;
}

static void reap_zombies(void)
{
    while (waitpid(-1, NULL, WNOHANG) > 0) {
    }
}

static pid_t find_package_pid(const char *pkg)
{
    DIR *proc = opendir("/proc");
    if (proc == NULL) {
        return -1;
    }

    size_t pkg_len = strlen(pkg);
    pid_t found = -1;
    struct dirent *ent = NULL;

    while ((ent = readdir(proc)) != NULL) {
        if (ent->d_name[0] < '0' || ent->d_name[0] > '9') {
            continue;
        }
        char *endp = NULL;
        long pid_val = strtol(ent->d_name, &endp, 10);
        if (endp == ent->d_name || *endp != '\0' || pid_val <= 1) {
            continue;
        }

        char cmd_path[64];
        int n = snprintf(cmd_path, sizeof(cmd_path), "/proc/%ld/cmdline", pid_val);
        if (n <= 0 || (size_t)n >= sizeof(cmd_path)) {
            continue;
        }
        int fd = open(cmd_path, O_RDONLY | O_CLOEXEC);
        if (fd < 0) {
            continue;
        }
        char cmdline[160];
        ssize_t r = read(fd, cmdline, sizeof(cmdline) - 1U);
        (void)close(fd);
        if (r <= 0) {
            continue;
        }
        cmdline[r] = '\0';
        if (strlen(cmdline) == pkg_len && strcmp(cmdline, pkg) == 0) {
            found = (pid_t)pid_val;
            break;
        }
    }

    (void)closedir(proc);
    return found;
}

static pid_t spawn_shell_async(const char *script)
{
    pid_t pid = fork();
    if (pid < 0) {
        return -1;
    }
    if (pid == 0) {
        int devnull = open("/dev/null", O_RDWR);
        if (devnull >= 0) {
            (void)dup2(devnull, STDIN_FILENO);
            (void)dup2(devnull, STDOUT_FILENO);
            (void)dup2(devnull, STDERR_FILENO);
            if (devnull > STDERR_FILENO) {
                (void)close(devnull);
            }
        }
        execl("/system/bin/sh", "sh", "-c", script, (char *)NULL);
        execl("/bin/sh", "sh", "-c", script, (char *)NULL);
        _exit(127);
    }
    return pid;
}

static void wait_child_bounded(pid_t pid, uint32_t timeout_ms)
{
    if (pid <= 0) {
        return;
    }
    uint64_t deadline = monotonic_ms() + (uint64_t)timeout_ms;
    for (;;) {
        int status = 0;
        pid_t r = waitpid(pid, &status, WNOHANG);
        if (r == pid || (r < 0 && errno != EINTR)) {
            return;
        }
        if (monotonic_ms() >= deadline) {
            return;
        }
        sleep_ms(10U);
    }
}

static void trigger_overlay_toggle(const struct daemon_config *cfg)
{
    if (cfg->overlay_action == NULL || cfg->overlay_action[0] == '\0') {
        return;
    }
    if (cfg->dry_run) {
        log_line(cfg->log_path, "OVERLAY_TOGGLE dry_run=1");
        return;
    }
    const char *pkg = valid_package_name(cfg->package_name) ? cfg->package_name : DEFAULT_PACKAGE;
    char cmd[512];
    int n = snprintf(cmd, sizeof(cmd),
                     "am broadcast -a %s -p %s --receiver-foreground >/dev/null 2>&1 || true",
                     cfg->overlay_action, pkg);
    if (n > 0 && (size_t)n < sizeof(cmd)) {
        (void)spawn_shell_async(cmd);
        log_line(cfg->log_path, "OVERLAY_TOGGLE");
    }
}

static void trigger_panic_recovery(const struct daemon_config *cfg)
{
    uint64_t t0 = monotonic_ms();
    char msg[384];

    if (cfg->dry_run) {
        int restore_rc = -1;
        if (cfg->run_restore_in_dry_run && cfg->restore_script != NULL &&
            is_trusted_executable_file(cfg->restore_script)) {
            pid_t rpid = spawn_shell_async(cfg->restore_script);
            if (rpid > 0) {
                int status = 0;
                while (waitpid(rpid, &status, 0) < 0 && errno == EINTR) {
                }
                restore_rc = WIFEXITED(status) ? WEXITSTATUS(status) : -1;
            }
        }
        uint64_t elapsed = monotonic_ms() - t0;
        (void)snprintf(msg, sizeof(msg),
                       "PANIC_TRIGGERED dry_run=1 pkg=%s restore_rc=%d elapsed_ms=%llu",
                       cfg->package_name, restore_rc, (unsigned long long)elapsed);
        log_line(cfg->log_path, msg);
        return;
    }

    const char *pkg = valid_package_name(cfg->package_name) ? cfg->package_name : DEFAULT_PACKAGE;
    const char *restore_sh = valid_safe_path(cfg->restore_script)
                                 ? cfg->restore_script
                                 : DEFAULT_RESTORE_SH;

    // 1. Fire SystemUI/WM/OEM restore + ACTION_PANIC_STOP in parallel for <500ms recovery.
    bool trusted_restore = is_trusted_executable_file(restore_sh);
    char restore_cmd[2048];
    int rn;
    if (trusted_restore) {
        rn = snprintf(
            restore_cmd, sizeof(restore_cmd),
            "(cmd notification set_dnd off >/dev/null 2>&1 || true) & "
            "(cmd power set-fixed-performance-mode-enabled false >/dev/null 2>&1 || true) & "
            "(cmd statusbar send-disable-flag none >/dev/null 2>&1 || true) & "
            "(cmd statusbar disable-for-setup false >/dev/null 2>&1 || true) & "
            "(wm disable-blur false >/dev/null 2>&1 || true) & "
            "(settings delete global policy_control >/dev/null 2>&1 || true) & "
            "(settings put global desktop_windowing_force_hide_taskbar 0 >/dev/null 2>&1 || true) & "
            "(cmd window set-display-windowing-mode -d 0 1 >/dev/null 2>&1 || "
            " wm set-display-windowing-mode -d 0 1 >/dev/null 2>&1 || true) & "
            "(wm set-display-engagement-mode -d 0 0 >/dev/null 2>&1 || true) & "
            "(wm density reset -d 0 >/dev/null 2>&1 || wm density reset >/dev/null 2>&1 || true) & "
            "('%s' >/dev/null 2>&1 || true) & "
            "(am broadcast -a %s --receiver-foreground >/dev/null 2>&1 || true) & "
            "wait; "
            "(am start -a android.intent.action.MAIN -c android.intent.category.HOME --display 0 >/dev/null 2>&1 || true)",
            restore_sh, PANIC_ACTION);
    } else {
        rn = snprintf(
            restore_cmd, sizeof(restore_cmd),
            "(cmd notification set_dnd off >/dev/null 2>&1 || true) & "
            "(cmd power set-fixed-performance-mode-enabled false >/dev/null 2>&1 || true) & "
            "(cmd statusbar send-disable-flag none >/dev/null 2>&1 || true) & "
            "(cmd statusbar disable-for-setup false >/dev/null 2>&1 || true) & "
            "(wm disable-blur false >/dev/null 2>&1 || true) & "
            "(settings delete global policy_control >/dev/null 2>&1 || true) & "
            "(settings put global desktop_windowing_force_hide_taskbar 0 >/dev/null 2>&1 || true) & "
            "(cmd window set-display-windowing-mode -d 0 1 >/dev/null 2>&1 || "
            " wm set-display-windowing-mode -d 0 1 >/dev/null 2>&1 || true) & "
            "(wm set-display-engagement-mode -d 0 0 >/dev/null 2>&1 || true) & "
            "(wm density reset -d 0 >/dev/null 2>&1 || wm density reset >/dev/null 2>&1 || true) & "
            "(am broadcast -a %s --receiver-foreground >/dev/null 2>&1 || true) & "
            "wait; "
            "(am start -a android.intent.action.MAIN -c android.intent.category.HOME --display 0 >/dev/null 2>&1 || true)",
            PANIC_ACTION);
    }

    pid_t restore_pid = (rn > 0 && (size_t)rn < sizeof(restore_cmd))
                            ? spawn_shell_async(restore_cmd)
                            : -1;

    // 2. Give Vdex a short grace window to exit on ACTION_PANIC_STOP; force-kill if frozen (SIGSTOP/ANR).
    pid_t target_pid = find_package_pid(pkg);
    bool forced_kill = false;
    if (target_pid > 0) {
        uint64_t grace_deadline = monotonic_ms() + (uint64_t)cfg->grace_ms;
        while (monotonic_ms() < grace_deadline) {
            if (kill(target_pid, 0) != 0 && errno == ESRCH) {
                target_pid = -1;
                break;
            }
            sleep_ms(15U);
        }
        if (target_pid > 0) {
            // SIGKILL tears down overlays immediately even when target is SIGSTOPed
            (void)kill(target_pid, SIGKILL);
            forced_kill = true;
            char force_cmd[256];
            int fn = snprintf(force_cmd, sizeof(force_cmd),
                              "am force-stop %s >/dev/null 2>&1 || true", pkg);
            if (fn > 0 && (size_t)fn < sizeof(force_cmd)) {
                pid_t fpid = spawn_shell_async(force_cmd);
                wait_child_bounded(fpid, 150U);
            }
        }
    } else {
        char force_cmd[256];
        int fn = snprintf(force_cmd, sizeof(force_cmd),
                          "am force-stop %s >/dev/null 2>&1 || true", pkg);
        if (fn > 0 && (size_t)fn < sizeof(force_cmd)) {
            pid_t fpid = spawn_shell_async(force_cmd);
            wait_child_bounded(fpid, 150U);
        }
    }

    uint64_t spent = monotonic_ms() - t0;
    uint32_t rem = (spent < 420ULL) ? (uint32_t)(420ULL - spent) : 20U;
    wait_child_bounded(restore_pid, rem);
    reap_zombies();

    uint64_t elapsed = monotonic_ms() - t0;
    (void)snprintf(msg, sizeof(msg),
                   "PANIC_TRIGGERED dry_run=0 pkg=%s forced_kill=%d elapsed_ms=%llu",
                   pkg, forced_kill ? 1 : 0, (unsigned long long)elapsed);
    log_line(cfg->log_path, msg);
}

static void write_pid_file(const char *pid_file)
{
    if (pid_file == NULL || pid_file[0] == '\0') {
        return;
    }
    int fd = open(pid_file, O_WRONLY | O_CREAT | O_TRUNC | O_NOFOLLOW | O_CLOEXEC, 0600);
    if (fd < 0) {
        return;
    }
    struct stat st;
    if (fstat(fd, &st) == 0 && S_ISREG(st.st_mode) && st.st_uid == geteuid()) {
        char buf[32];
        int n = snprintf(buf, sizeof(buf), "%ld\n", (long)getpid());
        if (n > 0 && (size_t)n < sizeof(buf)) {
            ssize_t ignored = write(fd, buf, (size_t)n);
            (void)ignored;
        }
    }
    (void)close(fd);
}

static void remove_pid_file(const char *pid_file)
{
    if (pid_file == NULL || pid_file[0] == '\0') {
        return;
    }
    // only unlink if this process still owns the pid file (avoids restart race)
    int fd = open(pid_file, O_RDONLY | O_NOFOLLOW | O_CLOEXEC);
    if (fd < 0) {
        return;
    }
    char buf[32];
    ssize_t n = read(fd, buf, sizeof(buf) - 1U);
    (void)close(fd);
    if (n > 0) {
        buf[n] = '\0';
        long recorded = strtol(buf, NULL, 10);
        if (recorded == (long)getpid()) {
            (void)unlink(pid_file);
        }
    }
}

static int run_inject_loop(const struct daemon_config *cfg)
{
    int fd = open(cfg->inject_path, O_RDONLY | O_NONBLOCK | O_NOFOLLOW | O_CLOEXEC);
    if (fd < 0) {
        fprintf(stderr, "vdex_panicd: failed to open inject source %s: %s\n",
                cfg->inject_path, strerror(errno));
        return 1;
    }

    struct panic_state st;
    panic_state_init(&st, cfg->window_ms);

    struct pollfd pfd;
    pfd.fd = fd;
    pfd.events = POLLIN;
    pfd.revents = 0;

    char line_buf[128];
    size_t line_len = 0;
    int rc = 0;

    while (!g_stop_requested) {
        int pr = poll(&pfd, 1, -1);
        if (pr < 0) {
            if (errno == EINTR) {
                continue;
            }
            rc = 1;
            break;
        }
        if ((pfd.revents & POLLIN) != 0) {
            char chunk[256];
            for (;;) {
                ssize_t n = read(fd, chunk, sizeof(chunk));
                if (n < 0) {
                    if (errno == EAGAIN || errno == EWOULDBLOCK) {
                        break;
                    }
                    if (errno == EINTR) {
                        continue;
                    }
                    rc = 1;
                    goto cleanup;
                }
                if (n == 0) {
                    goto cleanup;
                }
                for (ssize_t i = 0; i < n; i++) {
                    if (chunk[i] == '\n') {
                        line_buf[line_len] = '\0';
                        unsigned int dev_idx = 0;
                        char key_tok[16];
                        int val = 0;
                        if (sscanf(line_buf, "%u %15s %d", &dev_idx, key_tok, &val) == 3) {
                            uint16_t code = 0;
                            if (strcmp(key_tok, "PWR") == 0) {
                                code = KEY_POWER;
                            } else if (strcmp(key_tok, "VOLUP") == 0) {
                                code = KEY_VOLUMEUP;
                            } else if (strcmp(key_tok, "VOLDN") == 0) {
                                code = KEY_VOLUMEDOWN;
                            }
                            if (code != 0) {
                                enum combo_event ev = panic_state_feed(&st, (size_t)dev_idx, EV_KEY, code,
                                                                       (int32_t)val, monotonic_ms());
                                if (ev == COMBO_PANIC) {
                                    trigger_panic_recovery(cfg);
                                    if (cfg->once) {
                                        goto cleanup;
                                    }
                                } else if (ev == COMBO_OVERLAY) {
                                    trigger_overlay_toggle(cfg);
                                }
                            }
                        }
                        line_len = 0;
                    } else if (line_len + 1U < sizeof(line_buf)) {
                        line_buf[line_len++] = chunk[i];
                    }
                }
            }
        }
        if ((pfd.revents & (POLLHUP | POLLERR | POLLNVAL)) != 0) {
            break;
        }
    }

cleanup:
    (void)close(fd);
    return rc;
}

static void print_usage(const char *prog)
{
    fprintf(stderr,
            "usage: %s [--list-devices] [--dry-run] [--run-restore] [--once]\n"
            "          [--package PKG] [--restore-script PATH] [--log PATH]\n"
            "          [--pid-file PATH] [--window-ms MS] [--grace-ms MS]\n"
            "          [--overlay-action ACTION] [--inject-fifo PATH]\n",
            prog);
}

int main(int argc, char **argv)
{
    struct daemon_config cfg;
    memset(&cfg, 0, sizeof(cfg));
    cfg.package_name = DEFAULT_PACKAGE;
    cfg.restore_script = DEFAULT_RESTORE_SH;
    cfg.log_path = DEFAULT_LOG_PATH;
    cfg.pid_file = DEFAULT_PID_FILE;
    cfg.window_ms = DEFAULT_WINDOW_MS;
    cfg.grace_ms = DEFAULT_GRACE_MS;

    for (int i = 1; i < argc; i++) {
        if (strcmp(argv[i], "--list-devices") == 0) {
            cfg.list_only = true;
        } else if (strcmp(argv[i], "--dry-run") == 0) {
            cfg.dry_run = true;
        } else if (strcmp(argv[i], "--run-restore") == 0) {
            cfg.run_restore_in_dry_run = true;
        } else if (strcmp(argv[i], "--once") == 0) {
            cfg.once = true;
        } else if (strcmp(argv[i], "--package") == 0 && i + 1 < argc) {
            cfg.package_name = argv[++i];
        } else if (strcmp(argv[i], "--restore-script") == 0 && i + 1 < argc) {
            cfg.restore_script = argv[++i];
        } else if (strcmp(argv[i], "--log") == 0 && i + 1 < argc) {
            cfg.log_path = argv[++i];
        } else if (strcmp(argv[i], "--pid-file") == 0 && i + 1 < argc) {
            cfg.pid_file = argv[++i];
        } else if (strcmp(argv[i], "--overlay-action") == 0 && i + 1 < argc) {
            cfg.overlay_action = argv[++i];
        } else if (strcmp(argv[i], "--inject-fifo") == 0 && i + 1 < argc) {
            cfg.inject_path = argv[++i];
        } else if (strcmp(argv[i], "--window-ms") == 0 && i + 1 < argc) {
            unsigned long v = strtoul(argv[++i], NULL, 10);
            if (v >= 200UL && v <= 30000UL) {
                cfg.window_ms = (uint32_t)v;
            }
        } else if (strcmp(argv[i], "--grace-ms") == 0 && i + 1 < argc) {
            unsigned long v = strtoul(argv[++i], NULL, 10);
            if (v <= 2000UL) {
                cfg.grace_ms = (uint32_t)v;
            }
        } else {
            print_usage(argv[0]);
            return 2;
        }
    }

    struct sigaction sa;
    memset(&sa, 0, sizeof(sa));
    sa.sa_handler = handle_signal;
    (void)sigemptyset(&sa.sa_mask);
    (void)sigaction(SIGTERM, &sa, NULL);
    (void)sigaction(SIGINT, &sa, NULL);
    // avoid zombie children from background recovery commands
    struct sigaction chld_sa;
    memset(&chld_sa, 0, sizeof(chld_sa));
    chld_sa.sa_handler = SIG_DFL;
    (void)sigemptyset(&chld_sa.sa_mask);
    (void)sigaction(SIGCHLD, &chld_sa, NULL);

    if (!valid_package_name(cfg.package_name) ||
        !valid_safe_path(cfg.restore_script) ||
        !valid_safe_path(cfg.log_path) ||
        !valid_safe_path(cfg.pid_file) ||
        (cfg.overlay_action != NULL && !valid_package_name(cfg.overlay_action)) ||
        (cfg.inject_path != NULL && !valid_safe_path(cfg.inject_path))) {
        fprintf(stderr, "vdex_panicd: invalid argument value\n");
        return 2;
    }

    if (cfg.inject_path != NULL) {
        return run_inject_loop(&cfg);
    }

    struct evdev_node nodes[MAX_EVDEV_FDS];
    memset(nodes, 0, sizeof(nodes));
    size_t node_count = scan_evdev_devices(nodes, MAX_EVDEV_FDS);

    if (cfg.list_only) {
        for (size_t i = 0; i < node_count; i++) {
            char caps_str[32];
            size_t pos = 0;
            caps_str[0] = '\0';
            if ((nodes[i].caps & KEY_CAP_POWER) != 0U) {
                pos += (size_t)snprintf(caps_str + pos, sizeof(caps_str) - pos, "PWR");
            }
            if ((nodes[i].caps & KEY_CAP_VOLUP) != 0U) {
                pos += (size_t)snprintf(caps_str + pos, sizeof(caps_str) - pos,
                                        "%sVOLUP", pos > 0 ? "," : "");
            }
            if ((nodes[i].caps & KEY_CAP_VOLDOWN) != 0U) {
                (void)snprintf(caps_str + pos, sizeof(caps_str) - pos,
                               "%sVOLDN", pos > 0 ? "," : "");
            }
            printf("%s name=\"%s\" keys=%s\n", nodes[i].path, nodes[i].name, caps_str);
        }
        for (size_t i = 0; i < node_count; i++) {
            (void)close(nodes[i].fd);
        }
        return node_count > 0 ? 0 : 1;
    }

    int rc = 0;
    if (node_count == 0) {
        log_line(cfg.log_path, "ERROR no matching /dev/input/event* devices found");
        return 1;
    }

    write_pid_file(cfg.pid_file);

    char start_msg[256];
    (void)snprintf(start_msg, sizeof(start_msg),
                   "STARTED pid=%ld devices=%zu pkg=%s window_ms=%u",
                   (long)getpid(), node_count, cfg.package_name, cfg.window_ms);
    log_line(cfg.log_path, start_msg);

    struct pollfd pfds[MAX_EVDEV_FDS];
    for (size_t i = 0; i < node_count; i++) {
        pfds[i].fd = nodes[i].fd;
        pfds[i].events = POLLIN;
        pfds[i].revents = 0;
    }

    struct panic_state st;
    panic_state_init(&st, cfg.window_ms);

    while (!g_stop_requested) {
        reap_zombies();
        int pr = poll(pfds, (nfds_t)node_count, -1);
        if (pr < 0) {
            if (errno == EINTR) {
                continue;
            }
            rc = 1;
            break;
        }

        uint64_t now = monotonic_ms();
        for (size_t i = 0; i < node_count; i++) {
            if (pfds[i].fd < 0) {
                continue;
            }
            if ((pfds[i].revents & (POLLERR | POLLHUP | POLLNVAL)) != 0) {
                uint32_t bit = 1U << (uint32_t)i;
                st.pwr_mask &= ~bit;
                st.volup_mask &= ~bit;
                st.voldn_mask &= ~bit;
                if (st.pwr_mask == 0U || st.volup_mask == 0U || st.voldn_mask == 0U) {
                    st.combo_active = false;
                }
                (void)close(pfds[i].fd);
                pfds[i].fd = -1;
                nodes[i].fd = -1;
                continue;
            }
            if ((pfds[i].revents & POLLIN) == 0) {
                continue;
            }
            struct input_event events[32];
            for (;;) {
                ssize_t n = read(pfds[i].fd, events, sizeof(events));
                if (n < 0) {
                    if (errno == EAGAIN || errno == EWOULDBLOCK) {
                        break;
                    }
                    if (errno == EINTR) {
                        continue;
                    }
                    if (errno == ENODEV) {
                        uint32_t bit = 1U << (uint32_t)i;
                        st.pwr_mask &= ~bit;
                        st.volup_mask &= ~bit;
                        st.voldn_mask &= ~bit;
                        if (st.pwr_mask == 0U || st.volup_mask == 0U || st.voldn_mask == 0U) {
                            st.combo_active = false;
                        }
                        (void)close(pfds[i].fd);
                        pfds[i].fd = -1;
                        nodes[i].fd = -1;
                    }
                    break;
                }
                if (n == 0) {
                    break;
                }
                size_t count = (size_t)n / sizeof(events[0]);
                for (size_t j = 0; j < count; j++) {
                    enum combo_event ev = panic_state_feed(&st, i, events[j].type, events[j].code,
                                                           events[j].value, now);
                    if (ev == COMBO_PANIC) {
                        trigger_panic_recovery(&cfg);
                        if (cfg.once) {
                            goto cleanup;
                        }
                    } else if (ev == COMBO_OVERLAY) {
                        trigger_overlay_toggle(&cfg);
                    }
                }
            }
        }
    }

cleanup:
    for (size_t i = 0; i < node_count; i++) {
        if (nodes[i].fd >= 0) {
            (void)close(nodes[i].fd);
        }
    }
    remove_pid_file(cfg.pid_file);
    log_line(cfg.log_path, "STOPPED");
    return rc;
}
