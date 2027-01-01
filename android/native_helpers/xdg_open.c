#include <arpa/inet.h>
#include <errno.h>
#include <netinet/in.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/time.h>
#include <unistd.h>

/*
 * Tiny standalone Android ARM64 xdg-open helper (libxdg_open.so).
 * Invoked by embedded libagy.so during Google OAuth login.
 * Sends the OAuth URL to the in-app EmbeddedControlServer over 127.0.0.1
 * so Android opens Chrome Custom Tabs immediately.
 */
static int write_all(int fd, const char *buf, size_t len) {
    size_t sent = 0;
    while (sent < len) {
        ssize_t n = write(fd, buf + sent, len - sent);
        if (n < 0 && errno == EINTR) continue;
        if (n <= 0) return -1;
        sent += (size_t)n;
    }
    return 0;
}

static int send_http_post(int port, const char *token, const char *path, const char *body) {
    int fd = socket(AF_INET, SOCK_STREAM, 0);
    if (fd < 0) return 1;

    struct timeval tv;
    tv.tv_sec = 10;
    tv.tv_usec = 0;
    setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
    setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof(tv));

    struct sockaddr_in addr;
    memset(&addr, 0, sizeof(addr));
    addr.sin_family = AF_INET;
    addr.sin_port = htons((uint16_t)port);
    addr.sin_addr.s_addr = htonl(INADDR_LOOPBACK);

    if (connect(fd, (struct sockaddr *)&addr, sizeof(addr)) < 0) {
        close(fd);
        return 2;
    }

    size_t body_len = strlen(body);
    char header[1024];
    int hlen = snprintf(
        header, sizeof(header),
        "POST %s HTTP/1.1\r\n"
        "Host: 127.0.0.1:%d\r\n"
        "X-Agy-Token: %s\r\n"
        "Content-Type: text/plain; charset=utf-8\r\n"
        "Content-Length: %zu\r\n"
        "Connection: close\r\n\r\n",
        path, port, token ? token : "", body_len
    );
    if (hlen < 0 || (size_t)hlen >= sizeof(header)) {
        close(fd);
        return 3;
    }

    if (write_all(fd, header, (size_t)hlen) != 0 || write_all(fd, body, body_len) != 0) {
        close(fd);
        return 4;
    }

    char resp[512];
    char first_line[64];
    size_t first_len = 0;
    ssize_t n;
    while ((n = read(fd, resp, sizeof(resp))) > 0) {
        if (first_len < sizeof(first_line) - 1) {
            size_t copy = (size_t)n;
            if (first_len + copy >= sizeof(first_line)) copy = sizeof(first_line) - 1 - first_len;
            memcpy(first_line + first_len, resp, copy);
            first_len += copy;
            first_line[first_len] = '\0';
        }
    }
    close(fd);

    if (first_len >= 12 && strncmp(first_line, "HTTP/1.", 7) == 0 && first_line[9] == '2') {
        return 0;
    }
    return 5;
}

int main(int argc, char **argv) {
    if (argc < 2) {
        fprintf(stderr, "Usage: xdg-open <url>\n");
        return 1;
    }
    const char *port_str = getenv("AGY_CTL_PORT");
    const char *token = getenv("AGY_CTL_TOKEN");
    if (!port_str || atoi(port_str) <= 0) {
        fprintf(stderr, "AGY_CTL_PORT not set; URL: %s\n", argv[1]);
        return 0;
    }
    return send_http_post(atoi(port_str), token, "/open-url", argv[1]);
}
