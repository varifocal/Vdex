#define _POSIX_C_SOURCE 200809L

#include <jni.h>
#include <stdatomic.h>
#include <stdbool.h>
#include <stdint.h>
#include <string.h>
#include <sys/prctl.h>
#include <sys/resource.h>
#include <time.h>

#define FRAME_RING_SIZE 120U

struct frame_ring {
    uint64_t deltas_ns[FRAME_RING_SIZE];
    uint32_t head;
    uint32_t count;
};

static struct frame_ring g_ring;
static atomic_flag g_ring_lock = ATOMIC_FLAG_INIT;

static void ring_lock(void)
{
    while (atomic_flag_test_and_set_explicit(&g_ring_lock, memory_order_acquire)) {
#if defined(__aarch64__) || defined(__arm__)
        __asm__ __volatile__("yield" ::: "memory");
#elif defined(__x86_64__) || defined(__i386__)
        __asm__ __volatile__("pause" ::: "memory");
#endif
    }
}

static void ring_unlock(void)
{
    atomic_flag_clear_explicit(&g_ring_lock, memory_order_release);
}

static uint64_t monotonic_ns(void)
{
    struct timespec ts;
    if (clock_gettime(CLOCK_MONOTONIC, &ts) != 0) {
        return 0ULL;
    }
    return ((uint64_t)ts.tv_sec * 1000000000ULL) + (uint64_t)ts.tv_nsec;
}

static void sort_u64(uint64_t *arr, size_t n)
{
    for (size_t i = 1; i < n; i++) {
        uint64_t key = arr[i];
        size_t j = i;
        while (j > 0 && arr[j - 1] > key) {
            arr[j] = arr[j - 1];
            j--;
        }
        arr[j] = key;
    }
}

JNIEXPORT jlong JNICALL
Java_moe_n4tsu_dextop_plasma_root_VdexNativeBridge_nativeMonotonicNanos(
    JNIEnv *env, jclass clazz)
{
    (void)env;
    (void)clazz;
    return (jlong)monotonic_ns();
}

JNIEXPORT void JNICALL
Java_moe_n4tsu_dextop_plasma_root_VdexNativeBridge_nativeResetFrameStats(
    JNIEnv *env, jclass clazz)
{
    (void)env;
    (void)clazz;
    ring_lock();
    memset(&g_ring, 0, sizeof(g_ring));
    ring_unlock();
}

JNIEXPORT void JNICALL
Java_moe_n4tsu_dextop_plasma_root_VdexNativeBridge_nativeRecordFrameDeltaNs(
    JNIEnv *env, jclass clazz, jlong delta_ns)
{
    (void)env;
    (void)clazz;
    if (delta_ns <= 0 || delta_ns > 5000000000LL) {
        return;
    }
    ring_lock();
    g_ring.deltas_ns[g_ring.head] = (uint64_t)delta_ns;
    g_ring.head = (g_ring.head + 1U) % FRAME_RING_SIZE;
    if (g_ring.count < FRAME_RING_SIZE) {
        g_ring.count++;
    }
    ring_unlock();
}

/*
 * Writes [count, p50Ns, p95Ns, p99Ns, jankCount] into outStats (length >= 5).
 */
JNIEXPORT jboolean JNICALL
Java_moe_n4tsu_dextop_plasma_root_VdexNativeBridge_nativeSnapshotFrameStats(
    JNIEnv *env, jclass clazz, jlong jank_threshold_ns, jlongArray out_stats)
{
    (void)clazz;
    if (out_stats == NULL || (*env)->GetArrayLength(env, out_stats) < 5) {
        return JNI_FALSE;
    }

    uint64_t copy[FRAME_RING_SIZE];
    uint32_t n = 0;

    ring_lock();
    n = g_ring.count;
    if (n > 0U) {
        memcpy(copy, g_ring.deltas_ns, (size_t)n * sizeof(copy[0]));
    }
    ring_unlock();

    jlong res[5] = { 0, 0, 0, 0, 0 };
    if (n > 0U) {
        sort_u64(copy, (size_t)n);
        uint64_t threshold = jank_threshold_ns > 0 ? (uint64_t)jank_threshold_ns : 16666666ULL;
        uint32_t jank = 0;
        for (uint32_t i = 0; i < n; i++) {
            if (copy[i] > threshold) {
                jank++;
            }
        }
        res[0] = (jlong)n;
        res[1] = (jlong)copy[(n - 1U) / 2U];
        res[2] = (jlong)copy[((n - 1U) * 95U) / 100U];
        res[3] = (jlong)copy[((n - 1U) * 99U) / 100U];
        res[4] = (jlong)jank;
    }

    (*env)->SetLongArrayRegion(env, out_stats, 0, 5, res);
    return JNI_TRUE;
}

JNIEXPORT jboolean JNICALL
Java_moe_n4tsu_dextop_plasma_root_VdexNativeBridge_nativeTuneRenderThread(
    JNIEnv *env, jclass clazz, jint nice_value)
{
    (void)env;
    (void)clazz;
    int clamped = nice_value;
    if (clamped < -20) {
        clamped = -20;
    } else if (clamped > 19) {
        clamped = 19;
    }
    bool ok = (setpriority(PRIO_PROCESS, 0, clamped) == 0);
#ifdef PR_SET_TIMERSLACK
    (void)prctl(PR_SET_TIMERSLACK, 50000UL, 0UL, 0UL, 0UL);
#endif
    return ok ? JNI_TRUE : JNI_FALSE;
}

/*
 * Fast zero-allocation snap-zone hit test:
 * returns 0=none, 1=left-half, 2=right-half, 3=maximize-top.
 */
JNIEXPORT jint JNICALL
Java_moe_n4tsu_dextop_plasma_root_VdexNativeBridge_nativeHitTestSnapZone(
    JNIEnv *env, jclass clazz,
    jint x, jint y, jint work_left, jint work_top, jint work_right, jint work_bottom,
    jint edge_slop_px)
{
    (void)env;
    (void)clazz;
    (void)work_bottom;
    int slop = edge_slop_px > 4 ? edge_slop_px : 16;
    if (y <= work_top + slop) {
        return 3;
    }
    if (x <= work_left + slop) {
        return 1;
    }
    if (x >= work_right - slop) {
        return 2;
    }
    return 0;
}
