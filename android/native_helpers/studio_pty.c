// stdin frames: big endian length followed by input, or zero followed by rows/cols.
#include <errno.h>
#include <fcntl.h>
#include <poll.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <sys/ioctl.h>
#include <sys/prctl.h>
#include <sys/wait.h>
#include <unistd.h>

static int transfer(int fd, unsigned char *data, int n, int writing) {
    while (n) {
        int count = writing ? write(fd, data, n) : read(fd, data, n);
        if (count < 0 && errno == EINTR) continue;
        if (count <= 0) return 0;
        data += count;
        n -= count;
    }
    return 1;
}
static int word(unsigned char *p) { return p[0]*256 + p[1]; }

int main(int argc, char **argv) {
    if (argc < 2) return 2;
    prctl(PR_SET_PDEATHSIG, SIGHUP);
    int master = open("/dev/ptmx", O_RDWR | O_NOCTTY | O_CLOEXEC);
    int unlock = 0, number;
    if (master < 0 || ioctl(master,TIOCSPTLCK,&unlock) || ioctl(master,TIOCGPTN,&number)) {
        perror("ptmx"); return 1;
    }
    char path[64];
    snprintf(path,sizeof(path),"/dev/pts/%d",number);
    struct winsize size = {24,80,0,0};
    ioctl(master,TIOCSWINSZ,&size);
    // Do not forward a resize or the first IME commit before a slave is attached.
    int attached[2];
    if (pipe(attached) != 0) { perror("pty ready"); return 1; }
    pid_t child = fork();
    if (child < 0) return 1;
    if (!child) {
        close(attached[0]);
        prctl(PR_SET_PDEATHSIG, SIGHUP);
        if (setsid() < 0) _exit(125);
        int slave = open(path,O_RDWR);
        if (slave < 0 || ioctl(slave,TIOCSCTTY,0)) { perror("pty slave"); _exit(126); }
        for (int i=0;i<3;i++) if (dup2(slave,i)<0) _exit(126);
        close(slave);
        close(master);
        unsigned char ready = 1;
        if (!transfer(attached[1], &ready, 1, 1)) _exit(126);
        close(attached[1]);
        setenv("TERM","xterm-256color",1);
        if (argc == 2) {
            execl("/system/bin/sh","sh",argv[1],"-i",(char *)NULL);
            perror("sh");
        } else {
            execvp(argv[1], &argv[1]);
            perror(argv[1]);
        }
        _exit(127);
    }
    close(attached[1]);
    unsigned char started = 0;
    int opened = transfer(attached[0], &started, 1, 0);
    close(attached[0]);
    struct pollfd fds[] = {{master,POLLIN,0},{0,POLLIN,0}};
    unsigned char data[65536];
    while (opened && started) {
        int ready = poll(fds,2,-1);
        if (ready < 0 && errno == EINTR) continue;
        if (ready < 0) break;
        if (fds[0].revents) {
            int n = read(master,data,sizeof(data));
            if (n <= 0 || !transfer(1,data,n,1)) break;
        }
        if (fds[1].revents) {
            if (!transfer(0,data,2,0)) break;
            int n = word(data);
            if (!transfer(0,data,n ? n : 4,0)) break;
            if (n == 0) {
                size.ws_row = word(data);
                size.ws_col = word(data+2);
                ioctl(master,TIOCSWINSZ,&size);
            } else if (!transfer(master,data,n,1)) break;
        }
    }
    close(master);
    int status = 0;
    // A HUP can precede publication of the normal exit code. Let waitpid observe
    // that exit instead of racing it with SIGKILL and reporting a spurious 137.
    pid_t reaped = 0;
    for (int retry = 0; retry < 25 && reaped == 0; retry++) {
        do { reaped = waitpid(child, &status, WNOHANG); } while (reaped < 0 && errno == EINTR);
        if (reaped == 0) usleep(10000);
    }
    if (reaped == 0) {
        kill(-child,SIGHUP);
        kill(child,SIGKILL);
        do { reaped = waitpid(child, &status, 0); } while (reaped < 0 && errno == EINTR);
    }
    if (reaped != child) return 1;
    return WIFEXITED(status) ? WEXITSTATUS(status) : 128 + WTERMSIG(status);
}
