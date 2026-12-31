#!/usr/bin/env bash
# Build Vdex incrementally inside the persistent ARM64 Linux chroot.

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
REPO_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
CHROOT_DIR="${VDEX_CHROOT_DIR:-/data/local/tmp/vdex-chroot}"
GRADLE_CACHE_DIR="${VDEX_GRADLE_HOME:-/data/local/tmp/vdex-gradle-home}"
SDK_DIR="/opt/android-sdk"
REPO_MOUNT="/workspace/Vdex"

run_root() {
    if [ "$(id -u)" -eq 0 ]; then
        bash -c "$1"
    else
        su -c "$1"
    fi
}

mount_chroot() {
    run_root "
        set -euo pipefail
        CHROOT='$CHROOT_DIR'
        REPO='$REPO_DIR'
        GCACHE='$GRADLE_CACHE_DIR'

        if [ ! -x \"\$CHROOT/bin/bash\" ]; then
            echo \"error: chroot missing at \$CHROOT\" >&2
            exit 1
        fi

        # Android toybox mountpoint compares st_dev, which misses same-fs bind mounts; read /proc/mounts.
        is_mounted() {
            awk -v t=\"\$1\" '\$2 == t { found=1; exit } END { exit !found }' /proc/mounts
        }

        mkdir -p \"\$GCACHE\" \"\$CHROOT/proc\" \"\$CHROOT/sys\" \"\$CHROOT/dev\" \
                 \"\$CHROOT/dev/pts\" \"\$CHROOT/root/.gradle\" \"\$CHROOT$REPO_MOUNT\"

        is_mounted \"\$CHROOT/proc\"         || mount -t proc proc \"\$CHROOT/proc\"
        is_mounted \"\$CHROOT/sys\"          || mount -t sysfs sysfs \"\$CHROOT/sys\"
        is_mounted \"\$CHROOT/dev\"          || mount --bind /dev \"\$CHROOT/dev\"
        is_mounted \"\$CHROOT/dev/pts\"      || mount --bind /dev/pts \"\$CHROOT/dev/pts\"
        mkdir -p \"\$CHROOT/dev/shm\"
        is_mounted \"\$CHROOT/dev/shm\"      || mount -t tmpfs -o size=1G tmpfs \"\$CHROOT/dev/shm\"
        is_mounted \"\$CHROOT/root/.gradle\" || mount --bind \"\$GCACHE\" \"\$CHROOT/root/.gradle\"
        is_mounted \"\$CHROOT$REPO_MOUNT\"   || mount --bind \"\$REPO\" \"\$CHROOT$REPO_MOUNT\"
    "
}

unmount_chroot() {
    run_root "
        set -euo pipefail
        CHROOT='$CHROOT_DIR'
        is_mounted() {
            awk -v t=\"\$1\" '\$2 == t { found=1; exit } END { exit !found }' /proc/mounts
        }
        if is_mounted \"\$CHROOT$REPO_MOUNT\"; then
            chroot \"\$CHROOT\" /usr/bin/env -i HOME=/root PATH=/usr/local/bin:/usr/bin:/bin \
                JAVA_HOME=/usr/lib/jvm/java-17-openjdk-arm64 \
                /bin/bash -c 'cd $REPO_MOUNT/android && ./gradlew --stop' >/dev/null 2>&1 || true
        fi
        for mp in \"$REPO_MOUNT\" \"/root/.gradle\" \"/tmp/dl\" \"/dev/shm\" \"/dev/pts\" \"/dev\" \"/sys\" \"/proc\"; do
            tries=0
            while is_mounted \"\$CHROOT\$mp\" && [ \"\$tries\" -lt 32 ]; do
                umount \"\$CHROOT\$mp\" 2>/dev/null || umount -l \"\$CHROOT\$mp\" 2>/dev/null || break
                tries=\$((tries + 1))
            done
        done
    "
}

# Size JVM heap to device RAM so Gradle never triggers LMKD on SystemUI.
compute_heap_mb() {
    local mem_kb
    mem_kb="$(awk '/MemTotal:/ {print $2}' /proc/meminfo 2>/dev/null || echo 6291456)"
    local mem_mb=$(( mem_kb / 1024 ))
    if [ "$mem_mb" -le 4500 ]; then
        echo "1536"
    elif [ "$mem_mb" -le 9000 ]; then
        echo "2560"
    else
        echo "3584"
    fi
}

TASKS=()
ALL_FLAVORS=0
NO_TESTS=0
EXTRA_FLAGS=()

while [ $# -gt 0 ]; do
    case "$1" in
        --unmount)
            unmount_chroot
            echo "chroot unmounted: $CHROOT_DIR"
            exit 0
            ;;
        --mount-only)
            mount_chroot
            echo "chroot mounted: $CHROOT_DIR"
            exit 0
            ;;
        --all-flavors)
            ALL_FLAVORS=1
            shift
            ;;
        --assemble-only)
            NO_TESTS=1
            shift
            ;;
        --no-daemon)
            EXTRA_FLAGS+=("--no-daemon")
            shift
            ;;
        --)
            shift
            TASKS+=("$@")
            break
            ;;
        *)
            TASKS+=("$1")
            shift
            ;;
    esac
done

if [ ${#TASKS[@]} -eq 0 ]; then
    if [ "$ALL_FLAVORS" -eq 1 ]; then
        if [ "$NO_TESTS" -eq 1 ]; then
            TASKS=(":app:assembleDebug")
        else
            TASKS=(":app:testDebugUnitTest" ":app:assembleDebug")
        fi
    else
        if [ "$NO_TESTS" -eq 1 ]; then
            TASKS=(":app:assembleGithubDebug")
        else
            TASKS=(":app:testGithubDebugUnitTest" ":app:assembleGithubDebug")
        fi
    fi
fi

mount_chroot

HEAP_MB="$(compute_heap_mb)"
WORKERS="$(nproc 2>/dev/null || echo 4)"
# Cap parallel workers to avoid thrashing memory on 8-core mobile SoCs.
if [ "$WORKERS" -gt 4 ]; then
    WORKERS=4
fi

START_TS="$(date +%s)"

TASK_STR="${TASKS[*]}"
EXTRA_STR="${EXTRA_FLAGS[*]:-}"

run_root "
    set -euo pipefail
    chroot '$CHROOT_DIR' /usr/bin/env -i \
        HOME=/root \
        USER=root \
        PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin \
        JAVA_HOME=/usr/lib/jvm/java-17-openjdk-arm64 \
        JAVA_OPTS='-Djava.net.preferIPv4Stack=true' \
        GRADLE_OPTS='-Djava.net.preferIPv4Stack=true' \
        ANDROID_HOME='$SDK_DIR' \
        ANDROID_SDK_ROOT='$SDK_DIR' \
        GRADLE_USER_HOME=/root/.gradle \
        /bin/bash -c '
            set -euo pipefail
            cd $REPO_MOUNT/android
            chmod +x ./gradlew
            ./gradlew $TASK_STR \
                --build-cache \
                --parallel \
                --daemon \
                --max-workers=$WORKERS \
                -Dorg.gradle.jvmargs=\"-Xmx${HEAP_MB}m -XX:MaxMetaspaceSize=768m -XX:ReservedCodeCacheSize=384m -XX:+UseParallelGC -Djava.net.preferIPv4Stack=true\" \
                -Pandroid.aapt2FromMavenOverride=$SDK_DIR/bin/aapt2 \
                -PvdexDevAbi=arm64-v8a \
                $EXTRA_STR
        '
"

END_TS="$(date +%s)"
ELAPSED=$(( END_TS - START_TS ))

APK_PATH="$REPO_DIR/build/app/outputs/apk/github/debug/app-github-debug.apk"
if [ ! -f "$APK_PATH" ]; then
    APK_PATH="$(find "$REPO_DIR/build/app/outputs/apk" -name '*.apk' -type f 2>/dev/null | head -n 1 || true)"
fi

echo "BUILD_ELAPSED_SEC=$ELAPSED"
if [ -n "$APK_PATH" ] && [ -f "$APK_PATH" ]; then
    echo "APK_PATH=$APK_PATH"
fi
