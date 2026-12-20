#include <arpa/inet.h>
#include <netinet/in.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <unistd.h>

/*
 * Tiny standalone Android ARM64 xdg-open helper (libxdg_open.so).
 * Invoked by embedded libagy.so during Google OAuth login.
 * Sends the OAuth URL to the in-app EmbeddedControlServer over 127.0.0.1
 * so Android opens Chrome Custom Tabs immediately.
 */
static int send_http_post(int port, const char *token, const char *path, const char *body) {
    int fd = socket(AF_INET, SOCK_STREAM, 0);
    if (fd < 0) return 1;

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

    ssize_t w1 = write(fd, header, (size_t)hlen);
    ssize_t w2 = write(fd, body, body_len);
    (void)w1;
    (void)w2;

    char resp[512];
    while (read(fd, resp, sizeof(resp)) > 0) {}
    close(fd);
    return 0;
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
