#include <errno.h>
#include <fcntl.h>
#include <linux/input.h>
#include <linux/uinput.h>
#include <poll.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/types.h>
#include <sys/wait.h>
#include <time.h>
#include <unistd.h>

/* Closing either descriptor is the failure-safe path: the kernel releases the grab and virtual device. */

#define BITS_PER_LONG (sizeof(unsigned long) * 8)
#define NBITS(max) (((max) + BITS_PER_LONG) / BITS_PER_LONG)
#define TEST_BIT(bit, array) (((array)[(bit) / BITS_PER_LONG] >> ((bit) % BITS_PER_LONG)) & 1UL)

static const char *RECEIVER = "com.tvdroid17/.ShellKeyBridge";
static const char *ACTIVATE = "com.tvdroid17.action.ACTIVATE_SHELL_KEYS";
static const char *HEARTBEAT = "com.tvdroid17.action.SHELL_KEYS_HEARTBEAT";
static const char *DEACTIVATE = "com.tvdroid17.action.DEACTIVATE_SHELL_KEYS";
static const char *OPEN_CONTROLS = "com.tvdroid17.action.OPEN_CONTROLS";
static const char *OPEN_INPUTS = "com.tvdroid17.action.OPEN_INPUTS";
static volatile sig_atomic_t stopping = 0;

static void on_signal(int signal_number) {
    (void)signal_number;
    stopping = 1;
}

static long long monotonic_ms(void) {
    struct timespec now;
    clock_gettime(CLOCK_MONOTONIC, &now);
    return (long long)now.tv_sec * 1000LL + now.tv_nsec / 1000000LL;
}

static void send_action(const char *action) {
    pid_t child = fork();
    if (child != 0) return;
    int null_fd = open("/dev/null", O_RDWR);
    if (null_fd >= 0) {
        dup2(null_fd, STDIN_FILENO);
        dup2(null_fd, STDOUT_FILENO);
        dup2(null_fd, STDERR_FILENO);
    }
    execl("/system/bin/am", "am", "broadcast", "-n", RECEIVER, "-a", action, (char *)0);
    _exit(127);
}

static int write_event(int output, const struct input_event *event) {
    const char *position = (const char *)event;
    size_t remaining = sizeof(*event);
    while (remaining > 0) {
        ssize_t written = write(output, position, remaining);
        if (written > 0) {
            position += written;
            remaining -= (size_t)written;
            continue;
        }
        if (written < 0 && errno == EINTR) continue;
        if (written < 0 && (errno == EAGAIN || errno == EWOULDBLOCK)) {
            struct pollfd writable = { .fd = output, .events = POLLOUT };
            if (poll(&writable, 1, 250) > 0) continue;
        }
        return -1;
    }
    return 0;
}

static int copy_capability_bits(int source, int output, int type, int set_bit_command) {
    unsigned long bits[NBITS(KEY_MAX)];
    memset(bits, 0, sizeof(bits));
    if (ioctl(output, UI_SET_EVBIT, type) < 0) return -1;
    if (ioctl(source, EVIOCGBIT(type, sizeof(bits)), bits) < 0) return -1;
    if (ioctl(output, set_bit_command, 0) < 0 && errno != EINVAL) return -1;
    int max = type == EV_KEY ? KEY_MAX : type == EV_MSC ? MSC_MAX : type == EV_REL ? REL_MAX : ABS_MAX;
    for (int code = 0; code <= max; code++) {
        if (!TEST_BIT(code, bits)) continue;
        if (ioctl(output, set_bit_command, code) < 0) return -1;
        if (type == EV_ABS) {
            struct uinput_abs_setup axis;
            memset(&axis, 0, sizeof(axis));
            axis.code = (__u16)code;
            if (ioctl(source, EVIOCGABS(code), &axis.absinfo) < 0) return -1;
            if (ioctl(output, UI_ABS_SETUP, &axis) < 0) return -1;
        }
    }
    return 0;
}

static int open_reference_remote(char *path, size_t path_size, char *name, size_t name_size) {
    for (int index = 0; index < 32; index++) {
        snprintf(path, path_size, "/dev/input/event%d", index);
        int fd = open(path, O_RDONLY | O_NONBLOCK | O_CLOEXEC);
        if (fd < 0) continue;
        memset(name, 0, name_size);
        if (ioctl(fd, EVIOCGNAME(name_size - 1), name) >= 0
                && strcmp(name, "Xiaomi RC Consumer Control") == 0) return fd;
        close(fd);
    }
    return -1;
}

int main(void) {
    int source = -1;
    int output = -1;
    int grabbed = 0;
    int created = 0;
    int result = 1;
    char name[128];
    char source_path[32];
    memset(name, 0, sizeof(name));
    memset(source_path, 0, sizeof(source_path));

    struct sigaction action;
    memset(&action, 0, sizeof(action));
    action.sa_handler = on_signal;
    sigemptyset(&action.sa_mask);
    sigaction(SIGTERM, &action, NULL);
    sigaction(SIGINT, &action, NULL);
    sigaction(SIGHUP, &action, NULL);

    source = open_reference_remote(source_path, sizeof(source_path), name, sizeof(name));
    if (source < 0) {
        fprintf(stderr, "Xiaomi RC Consumer Control not found\n");
        goto cleanup;
    }

    output = open("/dev/uinput", O_RDWR | O_NONBLOCK | O_CLOEXEC);
    if (output < 0) {
        perror("open uinput");
        goto cleanup;
    }
    if (copy_capability_bits(source, output, EV_KEY, UI_SET_KEYBIT) < 0
            || copy_capability_bits(source, output, EV_MSC, UI_SET_MSCBIT) < 0
            || copy_capability_bits(source, output, EV_REL, UI_SET_RELBIT) < 0
            || copy_capability_bits(source, output, EV_ABS, UI_SET_ABSBIT) < 0) {
        perror("copy remote capabilities");
        goto cleanup;
    }

    struct uinput_setup setup;
    memset(&setup, 0, sizeof(setup));
    if (ioctl(source, EVIOCGID, &setup.id) < 0) {
        perror("read remote identity");
        goto cleanup;
    }
    strncpy(setup.name, name, sizeof(setup.name) - 1);
    if (ioctl(output, UI_DEV_SETUP, &setup) < 0 || ioctl(output, UI_DEV_CREATE) < 0) {
        perror("create virtual remote");
        goto cleanup;
    }
    created = 1;

    send_action(ACTIVATE);
    usleep(250000);
    if (ioctl(source, EVIOCGRAB, 1) < 0) {
        perror("grab physical remote");
        goto cleanup;
    }
    grabbed = 1;
    printf("NATIVE_BRIDGE_READY source=%s virtual=%s grab=1\n", source_path, name);
    fflush(stdout);

    long long last_heartbeat = monotonic_ms();
    while (!stopping) {
        struct pollfd readable = { .fd = source, .events = POLLIN };
        int ready = poll(&readable, 1, 500);
        while (waitpid(-1, NULL, WNOHANG) > 0) { }
        long long now = monotonic_ms();
        if (now - last_heartbeat >= 2000) {
            send_action(HEARTBEAT);
            last_heartbeat = now;
        }
        if (ready < 0) {
            if (errno == EINTR) continue;
            perror("poll physical remote");
            goto cleanup;
        }
        if (ready == 0) continue;
        if (readable.revents & (POLLERR | POLLHUP | POLLNVAL)) {
            fprintf(stderr, "Physical remote disconnected\n");
            goto cleanup;
        }

        struct input_event events[32];
        ssize_t count = read(source, events, sizeof(events));
        if (count < 0) {
            if (errno == EINTR || errno == EAGAIN || errno == EWOULDBLOCK) continue;
            perror("read physical remote");
            goto cleanup;
        }
        if (count == 0) continue;
        size_t event_count = (size_t)count / sizeof(struct input_event);
        for (size_t index = 0; index < event_count; index++) {
            struct input_event *event = &events[index];
            if (event->type == EV_KEY
                    && (event->code == KEY_TASKMANAGER || event->code == KEY_RECORD)) {
                if (event->value == 1) {
                    const char *key_action = event->code == KEY_RECORD ? OPEN_INPUTS : OPEN_CONTROLS;
                    printf("CONSUMED_KEY code=%u\n", event->code);
                    fflush(stdout);
                    send_action(key_action);
                }
                continue;
            }
            if (event->type == EV_KEY && (event->code == KEY_VOLUMEUP || event->code == KEY_VOLUMEDOWN)) {
                printf("FORWARD_NATIVE_VOLUME code=%u value=%d\n", event->code, event->value);
                fflush(stdout);
            }
            if (write_event(output, event) < 0) {
                perror("forward event");
                goto cleanup;
            }
        }
    }
    result = 0;

cleanup:
    if (grabbed && ioctl(source, EVIOCGRAB, 0) < 0) perror("release physical remote");
    if (created && ioctl(output, UI_DEV_DESTROY) < 0) perror("destroy virtual remote");
    if (output >= 0) close(output);
    if (source >= 0) close(source);
    send_action(DEACTIVATE);
    printf("NATIVE_BRIDGE_END result=%d\n", result);
    fflush(stdout);
    return result;
}
