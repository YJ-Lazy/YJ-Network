// SPDX-License-Identifier: GPL-3.0
// Fixed local-only controller. Emergency stop only signals processes whose executable
// and complete argv match this app's private asteriskd session layout.
#ifndef _GNU_SOURCE
#define _GNU_SOURCE
#endif
#include <errno.h>
#include <fcntl.h>
#include <dirent.h>
#include <signal.h>
#include <stddef.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/time.h>
#include <sys/un.h>
#include <unistd.h>

#define PACKAGE "com.yjlazy.singbox"
#define REPLY "{\"protocolVersion\":2,\"requestId\":\"%s\",\"result\":{\"code\":\"ok\",\"snapshot\":"
struct session {
    char token[56], mode[16], phase[24];
    int pid;
};
enum state { IDLE, OWNED, UNVERIFIED, UNKNOWN };

static int member(const char *s, const char *const *values) {
    for (; *values; ++values) if (!strcmp(s, *values)) return 1;
    return 0;
}
static int segment(const char *s, size_t n) {
    if (!n || n > 255) return 0;
    for (size_t i = 0; i < n; ++i)
        if (!s[i] || !strchr("abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789_-=+", s[i])) return 0;
    return 1;
}
static int package_char(char c) {
    return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') ||
        (c >= '0' && c <= '9') || c == '.' || c == '_';
}
static int valid_package(const char *s, size_t n) {
    if (!n || n > 255) return 0;
    int dot = 0;
    for (size_t i = 0; i < n; ++i) {
        if (!package_char(s[i])) return 0;
        dot |= s[i] == '.';
    }
    return dot;
}
static int valid_exe(const char *path, char *package, size_t package_size) {
    const char *p = path;
    if (!strncmp(p, "/mnt/expand/", 12)) {
        p += 12;
        const char *volume = strchr(p, '/');
        if (!volume || !segment(p, volume - p) || strncmp(volume, "/app/", 5)) return 0;
        p = volume + 5;
    } else if (!strncmp(p, "/data/app/", 10)) p += 10;
    else return 0;
    if (!strncmp(p, "~~", 2)) {
        const char *end = strchr(p, '/');
        if (!end || !segment(p + 2, end - p - 2)) return 0;
        p = end + 1;
    }
    const char *slash = strchr(p, '/');
    if (!slash || strncmp(slash, "/lib/", 5)) return 0;
    const char *dash = memchr(p, '-', slash - p);
    if (!dash || !valid_package(p, dash - p) || !segment(dash + 1, slash - dash - 1)) return 0;
    const char *const abis[] = {"/lib/arm64/libasteriskd.so", "/lib/arm/libasteriskd.so",
        "/lib/x86/libasteriskd.so", "/lib/x86_64/libasteriskd.so", NULL};
    if (!member(slash, abis) || (size_t)(dash-p) >= package_size) return 0;
    memcpy(package, p, dash-p);
    package[dash-p] = 0;
    return 1;
}

static int valid_args(const char *exe, const char *package, const char *data, size_t size, struct session *s) {
    const char *args[4];
    for (int i = 0; i < 4; ++i) {
        const char *end = memchr(data, 0, size);
        if (!end) return 0;
        args[i] = data;
        size -= (size_t)(end - data) + 1;
        data = end + 1;
    }
    if (size || strcmp(args[0], exe) || (strcmp(args[1], "start") && strcmp(args[1], "monitor"))
        || strcmp(args[2], "--config")) return 0;
    char prefix[384];
    int n = snprintf(prefix, sizeof(prefix), "/data/user/0/%s/files/", package);
    if (n <= 0 || (size_t)n >= sizeof(prefix) || strncmp(args[3], prefix, n)) {
        n = snprintf(prefix, sizeof(prefix), "/data/data/%s/files/", package);
        if (n <= 0 || (size_t)n >= sizeof(prefix) || strncmp(args[3], prefix, n)) return 0;
    }
    const char *id = strstr(args[3] + n, "session-");
    if (!id || (id != args[3] + n && id[-1] != '/') ||
        strlen(id + 8) != 36 + strlen("/asteriskd.json") ||
        strcmp(id + 8 + 36, "/asteriskd.json")) return 0;
    id += 8;
    for (int i = 0; i < 36; ++i) {
        int dash = i == 8 || i == 13 || i == 18 || i == 23;
        if (dash ? id[i] != '-' : !strchr("0123456789abcdef", id[i])) return 0;
    }
    snprintf(s->token, sizeof(s->token), "%d.%.36s", s->pid, id);
    return 1;
}

// An APK replacement can unlink the original executable and remove the old data
// directory. The kernel still identifies the live peer and its original argv.
static int identify(int fd, struct session *s) {
    struct ucred cred;
    socklen_t n = sizeof(cred);
    if (getsockopt(fd, SOL_SOCKET, SO_PEERCRED, &cred, &n) || n != sizeof(cred)
        || cred.uid != 0 || cred.pid <= 1) return 0;
    s->pid = cred.pid;
    char name[64], exe[1024], package[256], args[4096];
    snprintf(name, sizeof(name), "/proc/%d/exe", s->pid);
    ssize_t len = readlink(name, exe, sizeof(exe));
    if (len <= 0 || len >= (ssize_t)sizeof(exe)) return 0;
    exe[len] = 0;
    const char suffix[] = " (deleted)";
    if (len >= (ssize_t)sizeof(suffix) && !strcmp(exe + len - (sizeof(suffix)-1), suffix))
        exe[len - (sizeof(suffix)-1)] = 0;
    if (!valid_exe(exe, package, sizeof(package))) return 0;
    snprintf(name, sizeof(name), "/proc/%d/cmdline", s->pid);
    int f = open(name, O_RDONLY | O_CLOEXEC);
    if (f < 0) return 0;
    len = read(f, args, sizeof(args));
    close(f);
    return len > 0 && len < (ssize_t)sizeof(args) && valid_args(exe, package, args, (size_t)len, s);
}

static int report(const char *msg, int rc);
static int process_session(pid_t pid, struct session *s) {
 char name[64], exe[1024], package[256], args[4096]; snprintf(name,sizeof(name),"/proc/%d/exe",(int)pid);
 ssize_t len=readlink(name,exe,sizeof(exe)); if(len<=0||len>=(ssize_t)sizeof(exe))return 0; exe[len]=0;
 const char suffix[]=" (deleted)"; if(len>=(ssize_t)sizeof(suffix)&&!strcmp(exe+len-(sizeof(suffix)-1),suffix))exe[len-(sizeof(suffix)-1)]=0;
 if(!valid_exe(exe,package,sizeof(package)))return 0; snprintf(name,sizeof(name),"/proc/%d/cmdline",(int)pid);
 int fd=open(name,O_RDONLY|O_CLOEXEC);if(fd<0)return 0;len=read(fd,args,sizeof(args));close(fd);s->pid=(int)pid;
 return len>0&&len<(ssize_t)sizeof(args)&&valid_args(exe,package,args,(size_t)len,s);
}
static int same_process(pid_t pid,const char *token){struct session s={0};return process_session(pid,&s)&&!strcmp(s.token,token);}
static int force_stop(void){
 DIR *proc=opendir("/proc");if(!proc)return report("unknown",1);
 pid_t pids[32];char tokens[32][56];size_t count=0;struct dirent *e;
 while((e=readdir(proc))!=NULL){char *end=NULL;long n=strtol(e->d_name,&end,10);if(!end||*end||n<=1||n>2147483647L)continue;
  struct session s={0};if(!process_session((pid_t)n,&s))continue;
  if(count==32){closedir(proc);return report("too_many",4);}pids[count]=(pid_t)n;strcpy(tokens[count],s.token);count++;
 }
 closedir(proc);if(!count)return report("closed",0);
 for(size_t i=0;i<count;i++)if(same_process(pids[i],tokens[i]))(void)kill(pids[i],SIGTERM);
 for(int n=0;n<50;n++){int alive=0;for(size_t i=0;i<count;i++)alive+=same_process(pids[i],tokens[i]);if(!alive)return report("closed",0);usleep(100000);}
 // Revalidate PID, executable and private session UUID immediately before SIGKILL.
 for(size_t i=0;i<count;i++)if(same_process(pids[i],tokens[i]))(void)kill(pids[i],SIGKILL);
 for(int n=0;n<20;n++){int alive=0;for(size_t i=0;i<count;i++)alive+=same_process(pids[i],tokens[i]);if(!alive)return report("closed",0);usleep(100000);}
 return report("unknown",1);
}

// One request per connection. Always check the peer of the actual shutdown
// connection, including the session UUID from the earlier, user-visible probe.
static int channel(void) {
    const char address[] = "\0asteriskd.control";
    struct sockaddr_un addr = { .sun_family = AF_UNIX };
    memcpy(addr.sun_path, address, sizeof(address) - 1);
    int fd = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
    if (fd < 0) return -1;
    const struct timeval limit = {.tv_sec = 3};
    if (setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, &limit, sizeof(limit))) { close(fd); return -1; }
    if (connect(fd, (struct sockaddr *)&addr, offsetof(struct sockaddr_un, sun_path) + sizeof(address) - 1)) {
        int absent = errno == ECONNREFUSED;
        close(fd);
        return absent ? -2 : -1;
    }
    return fd;
}

static int request(int fd, const char *method, struct session *s) {
    char query[160], reply[65537], prefix[128];
    int stop = !strcmp(method, "shutdown");
    struct timeval limit = {.tv_sec = stop ? 30 : 4};
    if (setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &limit, sizeof(limit))) return 0;
    int len = snprintf(query, sizeof(query),
        "{\"protocolVersion\":2,\"requestId\":\"%s\",\"method\":\"%s\",\"params\":{}}\n", method, method);
    if (send(fd, query, len, MSG_NOSIGNAL) != len) return 0;
    size_t used = 0;
    while (used < sizeof(reply) - 1) {
        ssize_t count = recv(fd, reply + used, sizeof(reply) - 1 - used, 0);
        if (count <= 0 || memchr(reply + used, 0, count)) return 0;
        used += count;
        if (memchr(reply, '\n', used)) break;
    }
    if (used < 4 || reply[used-1] != '\n' || memchr(reply, '\n', used-1) || memcmp(reply+used-3, "}}\n", 3)) return 0;
    reply[used] = 0;
    // Match the canonical header emitted by the pinned protocol encoder. Only
    // allowlisted tokens are returned. Never forward raw replies or errors.
    int off = snprintf(prefix, sizeof(prefix), REPLY, method);
    if (strncmp(reply, prefix, off)) return 0;
    const char *const modes[] = {"tproxy", "tun", "tun2socks", "bpf2socks", "ebpf", NULL};
    const char *const phases[] = {"validating","acquiring","starting","applying-rules",
        "running","stopping","stopped","failed","paused",NULL};
    char phase[24], mode[16], pid[12], expected[12];
    int end = -1;
    int found = sscanf(reply+off, "{\"phase\":\"%23[a-z-]\",\"owner\":\"asteriskbox\","
        "\"coreType\":\"sing-box\",\"mode\":\"%15[a-z0-9]\",\"supervisorPid\":%10[0-9],\"corePid\":%n",
        phase, mode, pid, &end);
    snprintf(expected, sizeof(expected), "%d", s->pid);
    if (found != 3 || end < 0 || strcmp(expected, pid) || !member(mode, modes) ||
        !member(phase, phases) || !strstr(reply+off+end, "},\"message\":")) return 0;
    strcpy(s->phase, phase);
    strcpy(s->mode, mode);
    return !stop || !strcmp(phase, "stopped");
}

static enum state probe(struct session *s) {
    int fd = channel();
    if (fd == -2) return IDLE;
    if (fd < 0) return UNKNOWN;
    enum state state = !identify(fd,s) ? UNVERIFIED : request(fd, "status",s) ? OWNED : UNKNOWN;
    close(fd);
    return state;
}
static int report(const char *msg, int rc) { puts(msg); return rc; }

#include "meter.h"

int main(int argc, char **argv) {
    if (geteuid() != 0) return report("unknown", 1);
    int stop = argc == 3 && !strcmp(argv[1],"stop");
    int force = argc == 3 && !strcmp(argv[1],"force-stop") && !strcmp(argv[2],"CONFIRM");
    int summary = argc == 2 && !strcmp(argv[1], "card");
    int telemetry = summary || (argc == 2 && !strcmp(argv[1], "live"));
    if (!stop && !force && !telemetry && !(argc == 2 && !strcmp(argv[1],"status"))) return report("unknown", 1);
    alarm(stop ? 45 : force ? 18 : 9);
    if (force) return force_stop();
    struct session s = {0};
    enum state state = probe(&s);
    if (telemetry) return live(state, &s, summary);
    if (state == UNVERIFIED) return report("unverified", 2);
    if (state == UNKNOWN) return report("unknown", 1);
    if (!stop) {
        if (state == IDLE) return report("idle", 0);
        printf("active %s %s %s\n", s.mode, s.phase, s.token);
        return 0;
    }
    if (state != OWNED || strcmp(s.token, argv[2])) return report("changed", 3);
    int fd = channel();
    struct session current = {0};
    if (fd < 0 || !identify(fd,&current) || strcmp(current.token, s.token)) {
        if (fd >= 0) close(fd);
        return report("changed", 3);
    }
    int ok = request(fd, "shutdown", &current);
    close(fd);
    if (!ok) return report("unknown", 1);
    for (int i = 0; i < 25; ++i) {
        fd = channel();
        if (fd == -2) return report("closed", 0);
        if (fd < 0 || !identify(fd,&current) || strcmp(current.token, s.token)) {
            if (fd >= 0) close(fd);
            return report("changed", 3);
        }
        close(fd);
        usleep(120000);
    }
    return report("unknown", 1);
}
