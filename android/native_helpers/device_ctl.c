#include <arpa/inet.h>
#include <netinet/in.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <unistd.h>

/*
 * Standalone Android ARM64 device-ctl helper (libdevice_ctl.so).
 * Allows embedded libagy.so to execute privileged commands (Root or Shizuku ADB):
 *   device-ctl status
 *   device-ctl exec <shell command>
 *   device-ctl screenshot [output_path]
 *   device-ctl tap <x> <y>
 *   device-ctl swipe <x1> <y1> <x2> <y2> [duration_ms]
 *   device-ctl text <text>
 *   device-ctl key <keycode>
 *   device-ctl ui-tree
 */
int main(int argc, char **argv) {
    const char *port_str = getenv("AGY_CTL_PORT");
    const char *token = getenv("AGY_CTL_TOKEN");
    if (!port_str || atoi(port_str) <= 0) {
        fprintf(stderr, "error: AGY_CTL_PORT not configured\n");
        return 1;
    }
    if (argc < 2) {
        fprintf(stderr, "Usage: device-ctl <status|exec|screenshot|tap|swipe|text|key|ui-tree> [args...]\n");
        return 1;
    }

    size_t cap = 65536;
    char *body = (char *)calloc(1, cap);
    if (!body) return 1;

    size_t pos = 0;
    for (int i = 1; i < argc; i++) {
        size_t alen = strlen(argv[i]);
        if (pos + alen + 2 >= cap) break;
        if (i > 1) body[pos++] = '\n';
        memcpy(body + pos, argv[i], alen);
        pos += alen;
    }
    body[pos] = '\0';

    int fd = socket(AF_INET, SOCK_STREAM, 0);
    if (fd < 0) {
        free(body);
        return 2;
    }

    struct sockaddr_in addr;
    memset(&addr, 0, sizeof(addr));
    addr.sin_family = AF_INET;
    addr.sin_port = htons((uint16_t)atoi(port_str));
    addr.sin_addr.s_addr = htonl(INADDR_LOOPBACK);

    if (connect(fd, (struct sockaddr *)&addr, sizeof(addr)) < 0) {
        fprintf(stderr, "error: cannot connect to app control server\n");
        close(fd);
        free(body);
        return 3;
    }

    char header[1024];
    int hlen = snprintf(
        header, sizeof(header),
        "POST /device-ctl HTTP/1.1\r\n"
        "Host: 127.0.0.1:%d\r\n"
        "X-Agy-Token: %s\r\n"
        "Content-Type: text/plain; charset=utf-8\r\n"
        "Content-Length: %zu\r\n"
        "Connection: close\r\n\r\n",
        atoi(port_str), token ? token : "", pos
    );
    ssize_t w1 = write(fd, header, (size_t)hlen);
    ssize_t w2 = write(fd, body, pos);
    (void)w1;
    (void)w2;
    free(body);

    char buf[4096];
    int in_body = 0;
    int exit_code = 0;
    char hdr_acc[2048];
    size_t hdr_len = 0;

    ssize_t n;
    while ((n = read(fd, buf, sizeof(buf))) > 0) {
        if (!in_body) {
            size_t copy = (size_t)n;
            if (hdr_len + copy >= sizeof(hdr_acc)) copy = sizeof(hdr_acc) - 1 - hdr_len;
            memcpy(hdr_acc + hdr_len, buf, copy);
            hdr_len += copy;
            hdr_acc[hdr_len] = '\0';
            char *sep = strstr(hdr_acc, "\r\n\r\n");
            if (sep) {
                if (!strstr(hdr_acc, "200 OK")) exit_code = 1;
                in_body = 1;
                size_t used = (size_t)((sep + 4) - hdr_acc);
                if (hdr_len > used) {
                    fwrite(sep + 4, 1, hdr_len - used, stdout);
                }
            }
        } else {
            fwrite(buf, 1, (size_t)n, stdout);
        }
    }
    close(fd);
    return exit_code;
}
