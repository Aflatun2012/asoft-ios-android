/*
 * What it costs to keep a growing log file on the disk, measured on the phone's own storage: a writer appends
 * lines as QEMU does (one write() each, no sync of its own), and
 *   none   nobody syncs (what 0.1.7 does);
 *   timer  another descriptor of the same file is fsync()ed every <period> ms when the file has grown
 *          (what the app's LogSync does from Java);
 *   dsync  the writer's descriptor is O_DSYNC: every write() returns once it is on the disk.
 * It prints the writer's write() times and the syncer's fsync() times, and each one of 20 ms or more with its
 * place in the run (the first fsync of a file just made is another thing than one in the middle). The phone's
 * /data/local/tmp is on the same file system as the app's files. With "keep" the file stays at the end, so the
 * next run writes over a file that was there, as QEMU does with the logs of the run before.
 *
 *   NDK:  aarch64-linux-android24-clang -O2 -static -o logsync-bench logsync-bench.c
 *   adb -s <serial> push logsync-bench /data/local/tmp/ && adb -s <serial> shell chmod 755 /data/local/tmp/logsync-bench
 *   adb -s <serial> shell /data/local/tmp/logsync-bench /data/local/tmp/lsb.txt 10 50 timer 100
 *
 *   logsync-bench <file> <seconds> <lines per second> none|timer|dsync [period ms] [keep]
 */
#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <pthread.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <time.h>
#include <unistd.h>

static const char *path;
static volatile int done;
static int period_ms = 100;

static uint64_t now_ns(void)
{
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return (uint64_t)t.tv_sec * 1000000000ull + t.tv_nsec;
}

static int cmp(const void *a, const void *b)
{
    uint64_t x = *(const uint64_t *)a, y = *(const uint64_t *)b;
    return x < y ? -1 : x > y;
}

/* the long ones in the order they came: @at is each one's start, counted from the run's */
static void slow(const char *what, const uint64_t *v, const uint64_t *at, size_t n)
{
    int shown = 0;
    for (size_t i = 0; i < n && shown < 16; i++) {
        if (v[i] >= 20000000ull) {
            printf("  %s %zu of %zu, %.2f s in: %.1f ms\n", what, i + 1, n, at[i] / 1e9, v[i] / 1e6);
            shown++;
        }
    }
}

static void report(const char *what, uint64_t *v, const uint64_t *at, size_t n)
{
    if (n == 0) {
        printf("%s: none\n", what);
        return;
    }
    slow(what, v, at, n);
    uint64_t sum = 0;
    qsort(v, n, sizeof *v, cmp);
    for (size_t i = 0; i < n; i++) {
        sum += v[i];
    }
    printf("%s: %zu, mean %.3f ms, median %.3f, p99 %.3f, longest %.3f, total %.1f ms\n", what, n,
           sum / (double)n / 1e6, v[n / 2] / 1e6, v[n - 1 - (n - 1) / 100] / 1e6, v[n - 1] / 1e6, sum / 1e6);
}

static uint64_t sync_ns[1 << 16], sync_at[1 << 16];
static size_t syncs;
static uint64_t start;

/* LogSync's pass: a descriptor of its own, fsync when the file has grown since the last one */
static void *syncer(void *arg)
{
    (void)arg;
    int fd = open(path, O_WRONLY);
    if (fd < 0) {
        perror("syncer open");
        return NULL;
    }
    off_t last = 0;
    while (!done) {
        struct stat st;
        if (fstat(fd, &st) == 0 && st.st_size != last && syncs < sizeof sync_ns / sizeof *sync_ns) {
            uint64_t t = now_ns();
            if (fsync(fd) != 0) {
                perror("fsync");
            }
            sync_at[syncs] = t - start;
            sync_ns[syncs++] = now_ns() - t;
            last = st.st_size;
        }
        usleep(period_ms * 1000);
    }
    close(fd);
    return NULL;
}

int main(int argc, char **argv)
{
    if (argc < 5) {
        fprintf(stderr, "usage: %s <file> <seconds> <lines per second> none|timer|dsync [period ms] [keep]\n", argv[0]);
        return 2;
    }
    path = argv[1];
    int seconds = atoi(argv[2]), rate = atoi(argv[3]);
    const char *mode = argv[4];
    int keep = 0;
    for (int i = 5; i < argc; i++) {
        if (strcmp(argv[i], "keep") == 0) {
            keep = 1;
        } else {
            period_ms = atoi(argv[i]);
        }
    }
    if (seconds <= 0 || rate <= 0 || period_ms <= 0) {
        return 2;
    }
    int dsync = strcmp(mode, "dsync") == 0, timer = strcmp(mode, "timer") == 0;
    struct stat was;
    int there = stat(path, &was) == 0;
    int fd = open(path, O_WRONLY | O_CREAT | O_TRUNC | (dsync ? O_DSYNC : 0), 0600);
    if (fd < 0) {
        perror(path);
        return 1;
    }
    size_t max = (size_t)seconds * rate + 16, n = 0;
    uint64_t *w = calloc(max, sizeof *w), *w_at = calloc(max, sizeof *w_at);
    pthread_t th;
    start = now_ns();
    if (timer && pthread_create(&th, NULL, syncer, NULL) != 0) {
        return 1;
    }
    char line[160];
    uint64_t end = start + (uint64_t)seconds * 1000000000ull, gap = 1000000000ull / rate;
    /* each line is due at start + n * gap: a slow write() makes the next ones late, never fewer */
    while (n < max - 1) {
        uint64_t due = start + n * gap, t = now_ns();
        if (due >= end) {
            break;
        }
        if (t < due) {
            struct timespec s = { (time_t)((due - t) / 1000000000ull), (long)((due - t) % 1000000000ull) };
            nanosleep(&s, NULL);
        }
        int len = snprintf(line, sizeof line, "%08zu reims[debug] a line as long as the engine's own, padded out to the usual length .......\n", n);
        t = now_ns();
        if (write(fd, line, len) != len) {
            perror("write");
            return 1;
        }
        w_at[n] = t - start;
        w[n++] = now_ns() - t;
    }
    uint64_t took = now_ns() - start;
    done = 1;
    if (timer) {
        pthread_join(th, NULL);
    }
    struct stat st;
    fstat(fd, &st);
    close(fd);
    printf("mode %s%s, %s, %d lines/s asked for %d s: %zu lines (%lld bytes) in %.2f s\n", mode,
           timer ? (period_ms == 100 ? " 100 ms" : period_ms == 1000 ? " 1000 ms" : " (period given)") : "",
           there ? "over a file that was there" : "a new file", rate, seconds, n, (long long)st.st_size, took / 1e9);
    report("write()", w, w_at, n);
    if (timer) {
        report("fsync()", sync_ns, sync_at, syncs);
    }
    if (!keep) {
        unlink(path);
    }
    return 0;
}
