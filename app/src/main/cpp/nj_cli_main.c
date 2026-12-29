/* Cầu nối giữa app (J2meClient.kt) và lõi nano_j2me.
 * Lệnh: JSON từng dòng qua Unix socket. Hình: file mmap (header 32 byte + RGBA). */
#include <errno.h>
#include <fcntl.h>
#include <netdb.h>
#include <poll.h>
#include <pthread.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/mman.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/un.h>
#include <time.h>
#include <unistd.h>
#include "nj2me/nj_port.h"
#include "nj2me/nj_port_headless.h"

#define W 240
#define H 320
#define HDR 32
#define MAGIC 0x4E4A324Du
#define QN 128

static nj_port base;
static const uint8_t *fb;
static int fbw, fbh, fbstride;
static uint8_t *shm;
static uint32_t seq;
static int client = -1;
static pthread_mutex_t qlock = PTHREAD_MUTEX_INITIALIZER, wlock = PTHREAD_MUTEX_INITIALIZER;
static struct { nj_event ev; uint64_t due; } q[QN];
static int qh, qt;

static uint64_t now_ms(void) {
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return (uint64_t)t.tv_sec * 1000u + (uint64_t)t.tv_nsec / 1000000u;
}

static void send_line(const char *s) {
    pthread_mutex_lock(&wlock);
    if (client >= 0) {
        (void)send(client, s, strlen(s), MSG_NOSIGNAL);
        (void)send(client, "\n", 1, MSG_NOSIGNAL);
    }
    pthread_mutex_unlock(&wlock);
}

static int push(int type, int key, int x, int y, unsigned delay) {
    int ok = 0;
    pthread_mutex_lock(&qlock);
    if ((qt + 1) % QN != qh) {
        memset(&q[qt], 0, sizeof q[qt]);
        q[qt].ev.type = (nj_u1)type;
        q[qt].ev.key = (nj_u1)key;
        q[qt].ev.x = (nj_s2)x;
        q[qt].ev.y = (nj_s2)y;
        q[qt].due = now_ms() + delay;
        qt = (qt + 1) % QN;
        ok = 1;
    }
    pthread_mutex_unlock(&qlock);
    return ok;
}

static int my_poll(void *ud, nj_event *ev) {
    int got = 0;
    (void)ud;
    pthread_mutex_lock(&qlock);
    if (qh != qt && q[qh].due <= now_ms()) {
        *ev = q[qh].ev;
        qh = (qh + 1) % QN;
        got = 1;
    }
    pthread_mutex_unlock(&qlock);
    return got;
}

static int my_init(void *ud, int *w, int *h, int *stride, void **pixels) {
    int r = base.display_init(ud, w, h, stride, pixels);
    fb = *pixels; fbw = *w; fbh = *h; fbstride = *stride;
    return r;
}

static void my_present(void *ud, int x, int y, int w, int h) {
    base.display_present(ud, x, y, w, h);
    if (!shm || !fb || fbw > W || fbh > H) return;
    uint8_t *out = shm + HDR;
    for (int row = 0; row < fbh; row++) {
        const uint8_t *src = fb + (size_t)row * fbstride;
        for (int col = 0; col < fbw; col++, out += 4) {
#if NJ_PIXFMT == NJ_PIXFMT_ARGB8888
            uint32_t p = ((const uint32_t *)src)[col];
            out[0] = p >> 16; out[1] = p >> 8; out[2] = p;
#else
            uint16_t p = ((const uint16_t *)src)[col];
            unsigned r = p >> 11, g = (p >> 5) & 63, b = p & 31;
            out[0] = (r << 3) | (r >> 2); out[1] = (g << 2) | (g >> 4); out[2] = (b << 3) | (b >> 2);
#endif
            out[3] = 255;
        }
    }
    uint32_t hd[5] = { MAGIC, ++seq, (uint32_t)fbw, (uint32_t)fbh, (uint32_t)(fbw * fbh * 4) };
    memcpy(shm, hd, sizeof hd);
    send_line("{\"event\":\"frame_ready\"}");
}

/* TCP thuần cho game online (mạng sẵn có của lõi cần libcurl, NDK không có).
 * Handle = fd + 1 để fd 0 không bị hiểu là NULL. */
#define FD(h) ((int)(intptr_t)(h) - 1)

static void *tcp_connect(void *ud, const char *url, nj_u4 timeout_ms,
                         nj_socket_info *info, char *err, nj_size cap) {
    char host[256], *colon;
    struct addrinfo hint = { .ai_socktype = SOCK_STREAM }, *res = NULL, *a;
    int fd = -1;
    (void)ud;
    if (strncmp(url, "socket://", 9)) goto bad;
    snprintf(host, sizeof host, "%s", url + 9);
    host[strcspn(host, ";/")] = 0;
    colon = strrchr(host, ':');
    if (!colon) goto bad;
    *colon = 0;
    if (getaddrinfo(host, colon + 1, &hint, &res)) goto bad;
    for (a = res; a; a = a->ai_next) {
        fd = socket(a->ai_family, a->ai_socktype, a->ai_protocol);
        if (fd < 0) continue;
        fcntl(fd, F_SETFL, O_NONBLOCK);
        int rc = connect(fd, a->ai_addr, a->ai_addrlen), so = 0;
        socklen_t sl = sizeof so;
        if (rc && errno == EINPROGRESS) {
            struct pollfd p = { fd, POLLOUT, 0 };
            if (poll(&p, 1, timeout_ms ? (int)timeout_ms : 15000) == 1 &&
                !getsockopt(fd, SOL_SOCKET, SO_ERROR, &so, &sl) && !so) rc = 0;
        }
        if (!rc) break;
        close(fd);
        fd = -1;
    }
    freeaddrinfo(res);
    if (fd < 0) goto bad;
    if (info) { memset(info, 0, sizeof *info); snprintf(info->address, sizeof info->address, "%s", host); info->port = atoi(colon + 1); }
    return (void *)(intptr_t)(fd + 1);
bad:
    if (err && cap) snprintf(err, cap, "không kết nối được %s", url);
    return NULL;
}

static int tcp_read(void *ud, void *h, nj_u1 *buf, int len, nj_u4 timeout_ms) {
    struct pollfd p = { FD(h), POLLIN, 0 };
    (void)ud;
    int r = poll(&p, 1, (int)timeout_ms);
    if (r == 0 || (r < 0 && errno == EINTR)) return 0;
    if (r < 0) return -1;
    ssize_t n = recv(FD(h), buf, (size_t)len, 0);
    if (n > 0) return (int)n;
    return n < 0 && (errno == EAGAIN || errno == EINTR) ? 0 : -1;
}

static int tcp_write(void *ud, void *h, const nj_u1 *buf, int len) {
    (void)ud;
    for (int sent = 0; sent < len;) {
        ssize_t n = send(FD(h), buf + sent, (size_t)(len - sent), MSG_NOSIGNAL);
        if (n > 0) { sent += (int)n; continue; }
        struct pollfd p = { FD(h), POLLOUT, 0 };
        if (n < 0 && errno != EAGAIN && errno != EINTR) return -1;
        if (poll(&p, 1, 15000) <= 0) return -1;
    }
    return len;
}

static void tcp_close(void *ud, void *h) { (void)ud; close(FD(h)); }

static int tcp_available(void *ud, void *h) {
    int n = 0;
    (void)ud;
    return ioctl(FD(h), FIONREAD, &n) ? -1 : n;
}

/* Đọc giá trị của "name" trong một dòng JSON phẳng do app gửi. */
static int field(const char *line, const char *name, char *out, size_t cap) {
    char pat[32];
    snprintf(pat, sizeof pat, "\"%s\":", name);
    const char *p = strstr(line, pat);
    if (!p) return 0;
    p += strlen(pat);
    if (*p == '"') p++;
    size_t n = 0;
    while (*p && *p != '"' && *p != ',' && *p != '}' && n + 1 < cap) out[n++] = *p++;
    out[n] = 0;
    return 1;
}

static int keycode(const char *k) {
    static const struct { const char *n; int k; } m[] = {
        {"UP", NJ_KEY_UP}, {"DOWN", NJ_KEY_DOWN}, {"LEFT", NJ_KEY_LEFT}, {"RIGHT", NJ_KEY_RIGHT},
        {"FIRE", NJ_KEY_FIRE}, {"OK", NJ_KEY_FIRE}, {"LSK", NJ_KEY_SOFT_LEFT}, {"RSK", NJ_KEY_SOFT_RIGHT},
        {"SOFT_LEFT", NJ_KEY_SOFT_LEFT}, {"SOFT_RIGHT", NJ_KEY_SOFT_RIGHT}, {"CLEAR", NJ_KEY_CLEAR},
        {"STAR", NJ_KEY_STAR}, {"*", NJ_KEY_STAR}, {"POUND", NJ_KEY_POUND}, {"#", NJ_KEY_POUND} };
    for (size_t i = 0; i < sizeof m / sizeof m[0]; i++)
        if (!strcmp(k, m[i].n)) return m[i].k;
    if (!strncmp(k, "NUM", 3)) k += 3;
    if (k[0] >= '0' && k[0] <= '9' && !k[1]) return NJ_KEY_0 + (k[0] - '0');
    return NJ_KEY_NONE;
}

static void handle(const char *line) {
    char cmd[24] = "", id[24] = "0", a[24] = "", b[24] = "", r[160];
    const char *err = NULL;
    field(line, "cmd", cmd, sizeof cmd);
    field(line, "id", id, sizeof id);
    if (!strcmp(cmd, "key")) {
        int k = field(line, "code", a, sizeof a) ? keycode(a) : NJ_KEY_NONE;
        if (!k) err = "unknown_key";
        else if (!push(NJ_EV_KEY_DOWN, k, 0, 0, 0) || !push(NJ_EV_KEY_UP, k, 0, 0, 90)) err = "queue_full";
    } else if (!strcmp(cmd, "touch")) {
        if (!field(line, "x", a, sizeof a) || !field(line, "y", b, sizeof b)) err = "missing_xy";
        else if (!push(NJ_EV_POINTER_DOWN, 0, atoi(a), atoi(b), 0) ||
                 !push(NJ_EV_POINTER_UP, 0, atoi(a), atoi(b), 90)) err = "queue_full";
    } else if (!strcmp(cmd, "quit")) {
        push(NJ_EV_QUIT, 0, 0, 0, 0);
    } else if (strcmp(cmd, "ping")) {
        err = "unsupported"; /* get_text, read_ram, save_state...: chưa làm */
    }
    if (err) snprintf(r, sizeof r, "{\"id\":%ld,\"ok\":false,\"error\":\"%s\"}", atol(id), err);
    else snprintf(r, sizeof r, "{\"id\":%ld,\"ok\":true}", atol(id));
    send_line(r);
}

static void *serve(void *arg) {
    int srv = (int)(intptr_t)arg;
    int c = accept(srv, NULL, NULL);
    if (c < 0) return NULL;
    pthread_mutex_lock(&wlock);
    client = c;
    pthread_mutex_unlock(&wlock);
    FILE *in = fdopen(dup(c), "r");
    char line[4096];
    while (in && fgets(line, sizeof line, in)) handle(line);
    exit(0); /* app đã đóng kết nối */
}

int main(int argc, char **argv) {
    const char *jar = NULL, *sock = NULL, *frame = NULL, *rms = NULL;
    for (int i = 1; i + 1 < argc; i += 2) {
        if (!strcmp(argv[i], "--jar")) jar = argv[i + 1];
        else if (!strcmp(argv[i], "--sock")) sock = argv[i + 1];
        else if (!strcmp(argv[i], "--frame-mmap")) frame = argv[i + 1];
        else if (!strcmp(argv[i], "--rms")) rms = argv[i + 1];
    }
    if (!jar || !sock || !frame) { fprintf(stderr, "thiếu --jar/--sock/--frame-mmap\n"); return 2; }
    signal(SIGPIPE, SIG_IGN);
    /* App không đọc stdout/stderr, ống đầy sẽ treo game: ghi log ra file. */
    char logpath[512];
    snprintf(logpath, sizeof logpath, "%s.log", frame);
    if (freopen(logpath, "w", stderr)) dup2(fileno(stderr), 1);

    int fd = open(frame, O_RDWR | O_CREAT, 0600);
    size_t size = HDR + W * H * 4;
    if (fd < 0 || ftruncate(fd, (off_t)size)) { perror("frame"); return 1; }
    shm = mmap(NULL, size, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
    if (shm == MAP_FAILED) { perror("mmap"); return 1; }

    struct sockaddr_un sa = { .sun_family = AF_UNIX };
    if (strlen(sock) >= sizeof sa.sun_path) { fprintf(stderr, "đường dẫn socket quá dài\n"); return 1; }
    strcpy(sa.sun_path, sock);
    unlink(sock);
    int srv = socket(AF_UNIX, SOCK_STREAM, 0);
    if (srv < 0 || bind(srv, (struct sockaddr *)&sa, sizeof sa) || listen(srv, 1)) { perror("socket"); return 1; }
    pthread_t t;
    pthread_create(&t, NULL, serve, (void *)(intptr_t)srv);

    nj_port port;
    if (nj_port_headless_ex(&port, W, H, 0, NULL) != NJ_OK) return 1;
    base = port;
    port.display_init = my_init;
    port.display_present = my_present;
    port.display_hd = NULL;
    port.input_poll = my_poll;
    port.rms_dir = rms;
    port.socket_connect = tcp_connect;
    port.socket_read = tcp_read;
    port.socket_write = tcp_write;
    port.socket_close = tcp_close;
    port.socket_available = tcp_available;
    port.fps_cap = 30;

    nj_run_opts opts;
    memset(&opts, 0, sizeof opts);
    opts.jar_path = jar;
    int rc = nj_run(&port, &opts);
    fprintf(stderr, "game kết thúc, mã %d\n", rc);
    return rc ? 1 : 0;
}
