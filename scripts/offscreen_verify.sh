#!/usr/bin/env bash
# Install a Vdex APK, launch components onto an isolated, always-awake offscreen
# VirtualDisplay (never waking Display 0), capture PNG screenshots, and scan logcat.

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
REPO_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
CHROOT_DIR="${VDEX_CHROOT_DIR:-/data/local/tmp/vdex-chroot}"
VDISP_SRC="$SCRIPT_DIR/offscreen/VdexVirtualDisplay.java"
VDISP_DEX="/data/local/tmp/vdex-vdisp.dex"

APK_PATH=""
OUT_DIR=""
PACKAGE_NAME="com.varifocal.vdex"
COMPONENT="com.varifocal.vdex/moe.n4tsu.dextop.VdexComposeActivity"
WIDTH=1280
HEIGHT=720
DPI=240
SETTLE_SEC=3
SKIP_INSTALL=0
REPLACE_SIG=0
HOOK_CMD=""
AM_EXTRA=""

while [ $# -gt 0 ]; do
    case "$1" in
        --apk)               APK_PATH="$2"; shift 2 ;;
        --out-dir)           OUT_DIR="$2"; shift 2 ;;
        --package)           PACKAGE_NAME="$2"; shift 2 ;;
        --component)         COMPONENT="$2"; shift 2 ;;
        --width)             WIDTH="$2"; shift 2 ;;
        --height)            HEIGHT="$2"; shift 2 ;;
        --dpi)               DPI="$2"; shift 2 ;;
        --settle)            SETTLE_SEC="$2"; shift 2 ;;
        --hook)              HOOK_CMD="$2"; shift 2 ;;
        --am-extra)          AM_EXTRA="$2"; shift 2 ;;
        --skip-install)      SKIP_INSTALL=1; shift ;;
        --replace-signature) REPLACE_SIG=1; shift ;;
        *)
            echo "usage: $0 [--apk PATH] [--out-dir DIR] [--component PKG/ACT] [--width W] [--height H] [--dpi D] [--hook CMD] [--am-extra ARGS] [--skip-install] [--replace-signature]" >&2
            exit 2
            ;;
    esac
done

if [ -z "$APK_PATH" ]; then
    APK_PATH="$REPO_DIR/build/app/outputs/apk/github/debug/app-github-debug.apk"
fi
if [ -z "$OUT_DIR" ]; then
    OUT_DIR="$(cd "$REPO_DIR/.." && pwd)/reports/screenshots/phase-01"
fi

mkdir -p "$OUT_DIR"

run_root() {
    if [ "$(id -u)" -eq 0 ]; then
        bash -c "$1"
    else
        su -c "$1"
    fi
}

ensure_vdisp_dex() {
    local need_build=0
    if ! run_root "[ -f '$VDISP_DEX' ]"; then
        need_build=1
    elif run_root "[ '$VDISP_SRC' -nt '$VDISP_DEX' ]"; then
        need_build=1
    fi
    if [ "$need_build" -eq 0 ]; then
        return 0
    fi

    "$SCRIPT_DIR/chroot_build.sh" --mount-only >/dev/null
    run_root "
        set -euo pipefail
        chroot '$CHROOT_DIR' /usr/bin/env -i \
            HOME=/root PATH=/usr/local/bin:/usr/bin:/bin \
            JAVA_HOME=/usr/lib/jvm/java-17-openjdk-arm64 \
            /bin/bash -c '
                set -euo pipefail
                WORK=/tmp/vdex-vdisp-build
                rm -rf \"\$WORK\" && mkdir -p \"\$WORK/classes\" \"\$WORK/dex\"
                javac --release 17 \
                    -cp /opt/android-sdk/platforms/android-36/android.jar \
                    -d \"\$WORK/classes\" \
                    /workspace/Vdex/scripts/offscreen/VdexVirtualDisplay.java
                /opt/android-sdk/build-tools/36.0.0/d8 \
                    --min-api 33 \
                    --output \"\$WORK/dex\" \
                    \"\$WORK/classes\"/*.class
                cp -f \"\$WORK/dex/classes.dex\" /tmp/vdex-vdisp.dex
            '
        cp -f '$CHROOT_DIR/tmp/vdex-vdisp.dex' '$VDISP_DEX'
        chmod 644 '$VDISP_DEX'
    "
}

send_vdisp_cmd() {
    local ctrl_dir="$1"
    local cmd="$2"
    run_root "
        rm -f '$ctrl_dir/cmd.res'
        printf '%s\n' '$cmd' > '$ctrl_dir/cmd.tmp'
        chmod 666 '$ctrl_dir/cmd.tmp'
        mv -f '$ctrl_dir/cmd.tmp' '$ctrl_dir/cmd.req'
    "
    local res=""
    for _ in $(seq 1 40); do
        res="$(run_root "cat '$ctrl_dir/cmd.res' 2>/dev/null || true")"
        if [ -n "$res" ]; then
            printf '%s\n' "$res"
            return 0
        fi
        sleep 0.15
    done
    return 1
}

ensure_vdisp_dex

if [ "$SKIP_INSTALL" -eq 0 ]; then
    if [ ! -f "$APK_PATH" ]; then
        echo "error: APK not found at $APK_PATH" >&2
        exit 1
    fi
    echo "Installing $APK_PATH..."
    run_root "
        set -euo pipefail
        cp -f '$APK_PATH' /data/local/tmp/vdex-verify.apk
        chmod 644 /data/local/tmp/vdex-verify.apk
        out=\$(pm install -r -t -d /data/local/tmp/vdex-verify.apk 2>&1) || rc=\$?
        rc=\${rc:-0}
        if [ \"\$rc\" -ne 0 ] && [ '$REPLACE_SIG' -eq 1 ] && printf '%s' \"\$out\" | grep -q 'INSTALL_FAILED_UPDATE_INCOMPATIBLE'; then
            orig=\$(pm path '$PACKAGE_NAME' 2>/dev/null | head -n 1 | sed 's/^package://')
            if [ -n \"\$orig\" ] && [ -f \"\$orig\" ] && [ ! -f /data/local/tmp/vdex-orig-backup.apk ]; then
                cp -f \"\$orig\" /data/local/tmp/vdex-orig-backup.apk
            fi
            pm uninstall '$PACKAGE_NAME' >/dev/null 2>&1 || true
            pm install -r -t -d /data/local/tmp/vdex-verify.apk
        elif [ \"\$rc\" -ne 0 ]; then
            echo \"\$out\" >&2
            rm -f /data/local/tmp/vdex-verify.apk
            exit \"\$rc\"
        else
            echo \"\$out\"
        fi
        rm -f /data/local/tmp/vdex-verify.apk
    "
fi

run_root "logcat -c"

CTRL_DIR="/data/local/tmp/vdex-offscreen-run-$$"
ERR_LOG="$CTRL_DIR/vdisp.err"
RAW_PNG="$CTRL_DIR/capture.png"
PID_FILE="$CTRL_DIR/vdisp.pid"

cleanup_run() {
    run_root "
        if [ -d '$CTRL_DIR' ]; then
            printf 'QUIT\n' > '$CTRL_DIR/cmd.tmp' 2>/dev/null && mv -f '$CTRL_DIR/cmd.tmp' '$CTRL_DIR/cmd.req' 2>/dev/null || true
            sleep 0.2
            if [ -f '$PID_FILE' ]; then
                pid=\$(cat '$PID_FILE' 2>/dev/null || true)
                if [ -n \"\$pid\" ]; then
                    kill \"\$pid\" 2>/dev/null || true
                fi
            fi
            rm -rf '$CTRL_DIR'
        fi
    " >/dev/null 2>&1 || true
}
trap cleanup_run EXIT

# Run VdexVirtualDisplay as shell (uid 2000) so IVirtualDeviceManager + companiondevice
# authorize an always-awake, always-unlocked display group on Android 14-16.
run_root "
    set -euo pipefail
    mkdir -p '$CTRL_DIR'
    chmod 777 '$CTRL_DIR'
    nohup su 2000 -c \"CLASSPATH='$VDISP_DEX' app_process /system/bin VdexVirtualDisplay $WIDTH $HEIGHT $DPI '$CTRL_DIR'\" \
        </dev/null >/dev/null 2>'$ERR_LOG' &
    echo \$! > '$PID_FILE'
"

DISPLAY_ID=""
for _ in $(seq 1 40); do
    DISPLAY_ID="$(run_root "grep -m1 '^VIRTUAL_DISPLAY_ID=' '$CTRL_DIR/ready.txt' 2>/dev/null | cut -d= -f2" || true)"
    if [ -n "$DISPLAY_ID" ]; then
        break
    fi
    sleep 0.15
done

if [ -z "$DISPLAY_ID" ]; then
    echo "error: virtual display failed to start:" >&2
    run_root "cat '$ERR_LOG' 2>/dev/null || true" >&2
    exit 1
fi

echo "OFFSCREEN_DISPLAY_ID=$DISPLAY_ID"
run_root "cat '$ERR_LOG' 2>/dev/null || true"

run_root "
    set -euo pipefail
    am force-stop '$PACKAGE_NAME' || true
    am start --display '$DISPLAY_ID' -W -n '$COMPONENT' $AM_EXTRA
"

sleep "$SETTLE_SEC"

if [ -n "$HOOK_CMD" ]; then
    DISPLAY_ID="$DISPLAY_ID" CTRL_DIR="$CTRL_DIR" OUT_DIR="$OUT_DIR" bash -c "$HOOK_CMD"
    sleep 1
fi

CAPTURE_LINE="$(send_vdisp_cmd "$CTRL_DIR" "CAPTURE $RAW_PNG" || echo "CAPTURE_TIMEOUT")"

SHOT_NAME="$(basename "${COMPONENT//\//_}").png"
HOST_PNG="$OUT_DIR/$SHOT_NAME"

if [[ "$CAPTURE_LINE" == CAPTURED* ]]; then
    run_root "cat '$RAW_PNG'" > "$HOST_PNG"
    echo "SCREENSHOT_PATH=$HOST_PNG"
    echo "CAPTURE_INFO=$CAPTURE_LINE"
else
    echo "warn: ImageReader capture returned: $CAPTURE_LINE" >&2
    if run_root "screencap -d '$DISPLAY_ID' -p '$RAW_PNG' 2>/dev/null && [ -s '$RAW_PNG' ]"; then
        run_root "cat '$RAW_PNG'" > "$HOST_PNG"
        echo "SCREENSHOT_PATH=$HOST_PNG"
        echo "CAPTURE_INFO=screencap_fallback"
    fi
fi

DUMPSYS_FILE="$OUT_DIR/dumpsys_display.txt"
LOGCAT_FILE="$OUT_DIR/logcat_check.txt"

run_root "dumpsys display 2>/dev/null" | grep -E "VdexOffscreen|mDisplayId=$DISPLAY_ID|Display $DISPLAY_ID" -A 3 | head -n 40 > "$DUMPSYS_FILE" || true
run_root "logcat -d -v time AndroidRuntime:E ActivityManager:E System.err:W *:S" > "$LOGCAT_FILE" || true

FATAL_HITS="$(grep -E "FATAL EXCEPTION|ANR in $PACKAGE_NAME" "$LOGCAT_FILE" || true)"
if [ -n "$FATAL_HITS" ]; then
    echo "LOGCAT_STATUS=FAIL"
    echo "$FATAL_HITS" >&2
    exit 1
fi

echo "LOGCAT_STATUS=OK"

run_root "am force-stop '$PACKAGE_NAME' || true"
send_vdisp_cmd "$CTRL_DIR" "QUIT" >/dev/null 2>&1 || true
