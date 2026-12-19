// SPDX-License-Identifier: GPL-3.0
// Read-only telemetry. The app can supply numbers, never commands, identity,
// or a token for controlling a Root session.
#include <stdint.h>
#include <sys/stat.h>

#define APP_DATA "/data/user/0/" PACKAGE
#define METER_ADDRESS "\0" PACKAGE ".enhance.v1"

enum metric { UP, DOWN, SENT, RECEIVED, IN, OUT, MEMORY, METRICS };
struct meter {
    const char *mode, *state;
    unsigned long long seconds, value[METRICS];
    int awake;
};

static int meter_socket(void) {
    struct sockaddr_un addr = { .sun_family = AF_UNIX };
    const size_t length = sizeof(METER_ADDRESS) - 1;
    memcpy(addr.sun_path, METER_ADDRESS, length);
    int fd = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
    if (fd < 0) return -1;
    const struct timeval limit = {.tv_usec = 700000};
    if (setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, &limit, sizeof(limit)) ||
        connect(fd, (struct sockaddr *)&addr, offsetof(struct sockaddr_un, sun_path) + length)) {
        close(fd);
        return -1;
    }
    return fd;
}

static int meter_peer(int fd) {
    struct ucred cred;
    struct stat dir;
    socklen_t size = sizeof(cred);
    return !getsockopt(fd, SOL_SOCKET, SO_PEERCRED, &cred, &size) &&
        size == sizeof(cred) && cred.pid > 1 && cred.uid >= 10000 && cred.uid < 100000 &&
        !lstat(APP_DATA, &dir) && S_ISDIR(dir.st_mode) && dir.st_uid == cred.uid;
}

static int number(const char *field, unsigned long long *value) {
    if (!field || !*field || strlen(field) > 19 || strspn(field, "0123456789") != strlen(field)) return 0;
    *value = strtoull(field, NULL, 10);
    return *value <= INT64_MAX;
}

// v1 <mode> <local|session UUID> <elapsed seconds> <interactive> <state> [7 counters]
static int parse_meter(char *line, const struct session *root, struct meter *m) {
    char *version = strsep(&line, " "), *mode = strsep(&line, " "), *id = strsep(&line, " ");
    char *elapsed = strsep(&line, " "), *awake = strsep(&line, " "), *state = strsep(&line, " ");
    if (!state || strcmp(version, "v1") || !number(elapsed, &m->seconds) || m->seconds > UINT32_MAX ||
        (strcmp(awake, "0") && strcmp(awake, "1"))) return 0;
    if (root) {
        const char *uuid = strchr(root->token, '.');
        if (!uuid || strcmp(uuid + 1, id) || strcmp(root->mode, mode) || strcmp(root->phase, "running")) return 0;
        m->mode = root->mode;
    } else {
        if (strcmp(id, "local")) return 0;
        if (!strcmp(mode, "vpn")) m->mode = "vpn";
        else if (!strcmp(mode, "proxy")) m->mode = "proxy";
        else return 0;
    }
    m->awake = *awake == '1';
    if (!strcmp(state, "pending")) {
        m->state = "pending";
        return line == NULL;
    }
    if (!strcmp(state, "ok")) m->state = "ok";
    else if (!strcmp(state, "off")) m->state = "off";
    else return 0;
    for (int i = 0; i < METRICS; ++i)
        if (!number(strsep(&line, " "), &m->value[i])) return 0;
    return line == NULL;
}

static int read_meter(int fd, const struct session *root, struct meter *m) {
    char buf[256];
    size_t used = 0;
    const struct timeval limit = {.tv_usec = 700000};
    if (!meter_peer(fd) || setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &limit, sizeof(limit))) return 0;
    while (used < sizeof(buf)) {
        ssize_t count = recv(fd, buf + used, sizeof(buf) - used, 0);
        if (count <= 0 || memchr(buf + used, 0, count)) return 0;
        used += (size_t)count;
        if (memchr(buf, '\n', used)) {
            if (buf[used - 1] != '\n' || memchr(buf, '\n', used - 1)) return 0;
            buf[used - 1] = 0;
            return parse_meter(buf, root, m);
        }
    }
    return 0;
}

static const char *mode_name(const char *mode) {
    if (!strcmp(mode, "vpn")) return "VPN";
    if (!strcmp(mode, "proxy")) return "代理";
    if (!strcmp(mode, "tun")) return "TUN";
    if (!strcmp(mode, "tproxy")) return "TProxy";
    if (!strcmp(mode, "bpf2socks")) return "BPF2SOCKS";
    if (!strcmp(mode, "tun2socks")) return "TUN2SOCKS";
    return "eBPF";
}

static void amount(char text[32], unsigned long long bytes) {
    const char *units[] = {"B", "KiB", "MiB", "GiB", "TiB", "PiB", "EiB"};
    double value = (double)bytes;
    int unit = 0;
    while (value >= 1024 && unit < 6) { value /= 1024; ++unit; }
    snprintf(text, 32, unit && value < 100 ? "%.2f %s" : "%.0f %s", value, units[unit]);
}

// Exit codes are polling hints for service.sh. No raw socket strings reach
// the description, including when an old app or an orphaned daemon is active.
static int card(enum state state, const struct session *root, const struct meter *m) {
    if (state == UNVERIFIED || state == UNKNOWN) return report("服务状态未确认 · 请在 WebUI 检查", 10);
    if (!m && state == IDLE) return report("未检测到服务 · 打开 WebUI 查看状态", 10);
    printf("%s · ", mode_name(m ? m->mode : root->mode));
    if (!m) {
        const char *phase = root->phase;
        if (!strcmp(phase, "stopped")) return report("定时待机", 10);
        if (!strcmp(phase, "paused")) return report("已暂停", 10);
        if (!strcmp(phase, "stopping")) return report("关闭中", 11);
        if (!strcmp(phase, "failed")) return report("后端异常", 10);
        if (!strcmp(phase, "running")) return report("运行中 · 未连接 APP 统计", 0);
        return report("启动中", 11);
    }
    if (!m->awake) return report("运行中 · 熄屏暂停刷新流量", 10);
    printf("运行中 %02llu:%02llu:%02llu · ", m->seconds / 3600, m->seconds / 60 % 60, m->seconds % 60);
    if (!strcmp(m->state, "pending")) return report("等待读取流量", 11);
    if (!strcmp(m->state, "off")) return report("核心未提供流量统计", 0);
    char total[32], up[32], down[32];
    amount(total, m->value[SENT] + m->value[RECEIVED]);
    amount(up, m->value[UP]);
    amount(down, m->value[DOWN]);
    printf("已用 %s · ↑ %s/s  ↓ %s/s\n", total, up, down);
    return 0;
}

static int live(enum state state, const struct session *root, int summary) {
    struct meter sample = {0};
    int available = 0;
    if (state == IDLE || (state == OWNED && !strcmp(root->phase, "running"))) {
        int fd = meter_socket();
        if (fd >= 0) {
            available = read_meter(fd, state == OWNED ? root : NULL, &sample);
            close(fd);
        }
    }
    if (summary) return card(state, root, available ? &sample : NULL);
    if (state == UNVERIFIED) return report("unverified", 2);
    if (state == UNKNOWN) return report("unknown", 1);
    if (state == IDLE) puts("idle");
    else printf("active %s %s %s\n", root->mode, root->phase, root->token);
    if (available) {
        printf("meter %s %llu %s", sample.mode, sample.seconds, sample.state);
        if (strcmp(sample.state, "pending"))
            for (int i = 0; i < METRICS; ++i) printf(" %llu", sample.value[i]);
        putchar('\n');
    }
    return 0;
}
