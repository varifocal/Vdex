/*
 * Shared types, constants, RAII descriptors, and keycode mapping for Vdex's
 * privileged Linux evdev/uinput input subsystem.
 */
#pragma once

#include <android/keycodes.h>
#include <android/log.h>
#include <errno.h>
#include <linux/input.h>
#include <unistd.h>

#include <algorithm>
#include <array>
#include <chrono>
#include <cstdint>
#include <cstring>
#include <sstream>
#include <string>
#include <utility>
#include <vector>

namespace dextop::input {

constexpr const char* kTag = "DextopNativeInput";
constexpr int kProtocolVersion = 3;
constexpr int kConfigSize = 34;
constexpr int kProfileDisabled = 0;
constexpr int kProfileTouchpad = 1;
constexpr int kProfileMouse = 2;
constexpr int kMaxPhysicalSlots = 32;
constexpr int kMaxVirtualSlots = 5;

enum ConfigIndex {
    CFG_VERSION = 0,
    CFG_PROFILE = 1,
    CFG_ROTATION = 2,
    CFG_HOST_WIDTH = 3,
    CFG_HOST_HEIGHT = 4,
    CFG_FULLSCREEN_LEFT = 5,
    CFG_FULLSCREEN_TOP = 6,
    CFG_FULLSCREEN_RIGHT = 7,
    CFG_FULLSCREEN_BOTTOM = 8,
    CFG_TRACKPAD_LEFT = 9,
    CFG_TRACKPAD_TOP = 10,
    CFG_TRACKPAD_RIGHT = 11,
    CFG_TRACKPAD_BOTTOM = 12,
    CFG_DIRECT_TOUCH = 13,
    CFG_LAPTOP_MODE = 14,
    CFG_TOUCHPAD_MAX_X = 15,
    CFG_TOUCHPAD_MAX_Y = 16,
    CFG_TOUCHPAD_RESOLUTION = 17,
    CFG_DEBUG_ALL_EVENTS = 18,
    CFG_NATURAL_SCROLL = 19,
    CFG_MOUSE_SENSITIVITY_MILLI = 20,
    CFG_TAP_TIMEOUT_MS = 21,
    CFG_DOUBLE_TAP_TIMEOUT_MS = 22,
    CFG_TAP_SLOP_MILLI = 23,
    CFG_GENERATION = 24,
    CFG_IME_LEFT = 25,
    CFG_IME_TOP = 26,
    CFG_IME_RIGHT = 27,
    CFG_IME_BOTTOM = 28,
    CFG_GESTURE_FINGERS = 29,
    CFG_MENU_BUTTON_LEFT = 30,
    CFG_MENU_BUTTON_TOP = 31,
    CFG_MENU_BUTTON_RIGHT = 32,
    CFG_MENU_BUTTON_BOTTOM = 33,
};

#define LOGD(...) __android_log_print(ANDROID_LOG_DEBUG, ::dextop::input::kTag, __VA_ARGS__)
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, ::dextop::input::kTag, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, ::dextop::input::kTag, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, ::dextop::input::kTag, __VA_ARGS__)

/** Move-only RAII wrapper for POSIX file descriptors. */
class UniqueFd {
public:
    UniqueFd() noexcept = default;
    explicit UniqueFd(int fd) noexcept : fd_(fd) {}
    ~UniqueFd() noexcept { reset(); }

    UniqueFd(const UniqueFd&) = delete;
    UniqueFd& operator=(const UniqueFd&) = delete;

    UniqueFd(UniqueFd&& other) noexcept : fd_(std::exchange(other.fd_, -1)) {}
    UniqueFd& operator=(UniqueFd&& other) noexcept {
        if (this != &other) {
            reset(std::exchange(other.fd_, -1));
        }
        return *this;
    }

    int get() const noexcept { return fd_; }
    explicit operator bool() const noexcept { return fd_ >= 0; }

    int release() noexcept { return std::exchange(fd_, -1); }

    void reset(int newFd = -1) noexcept {
        if (fd_ >= 0) ::close(fd_);
        fd_ = newFd;
    }

private:
    int fd_ = -1;
};

inline int64_t nowMs() noexcept {
    return std::chrono::duration_cast<std::chrono::milliseconds>(
        std::chrono::steady_clock::now().time_since_epoch()).count();
}

inline std::string errnoText(const char* operation, const std::string& path = {}) {
    std::ostringstream out;
    out << operation;
    if (!path.empty()) out << " path=" << path;
    out << " errno=" << errno << "(" << std::strerror(errno) << ")";
    return out.str();
}

template <size_t N>
constexpr bool testBit(const std::array<unsigned long, N>& bits, int bit) noexcept {
    constexpr int width = static_cast<int>(sizeof(unsigned long) * 8);
    const int index = bit / width;
    return index >= 0 && index < static_cast<int>(N) &&
        (bits[static_cast<size_t>(index)] & (1UL << (bit % width))) != 0;
}

struct Rect {
    int left = 0;
    int top = 0;
    int right = 0;
    int bottom = 0;

    constexpr bool valid() const noexcept { return right > left && bottom > top; }
    constexpr int width() const noexcept { return std::max(1, right - left); }
    constexpr int height() const noexcept { return std::max(1, bottom - top); }
    constexpr bool contains(float x, float y) const noexcept {
        return valid() && x >= static_cast<float>(left) && x < static_cast<float>(right) &&
            y >= static_cast<float>(top) && y < static_cast<float>(bottom);
    }
};

struct Config {
    int version = kProtocolVersion;
    int profile = kProfileDisabled;
    int rotation = 0;
    int hostWidth = 1;
    int hostHeight = 1;
    Rect fullscreen;
    Rect trackpad;
    Rect imeTouch;
    /** Floating menu button on the host screen: contacts starting there belong to it. */
    Rect menuButton;
    bool directTouch = false;
    bool laptopMode = false;
    int touchpadMaxX = 1839;
    int touchpadMaxY = 1199;
    int touchpadResolution = 12;
    bool debugAllEvents = false;
    bool naturalScroll = false;
    float mouseSensitivity = 1.1f;
    int tapTimeoutMs = 250;
    int doubleTapTimeoutMs = 300;
    float tapSlopFraction = 0.018f;
    /** Contacts that trigger the configured gesture (3, or 4 where the OS owns 3). */
    int gestureFingers = 3;
    int generation = 0;
};

inline Config parseConfig(const std::vector<int>& values) {
    Config config;
    if (values.size() != kConfigSize) return config;
    config.version = values[CFG_VERSION];
    config.profile = values[CFG_PROFILE];
    config.rotation = values[CFG_ROTATION];
    config.hostWidth = std::max(1, values[CFG_HOST_WIDTH]);
    config.hostHeight = std::max(1, values[CFG_HOST_HEIGHT]);
    config.fullscreen = {
        values[CFG_FULLSCREEN_LEFT], values[CFG_FULLSCREEN_TOP],
        values[CFG_FULLSCREEN_RIGHT], values[CFG_FULLSCREEN_BOTTOM]
    };
    config.trackpad = {
        values[CFG_TRACKPAD_LEFT], values[CFG_TRACKPAD_TOP],
        values[CFG_TRACKPAD_RIGHT], values[CFG_TRACKPAD_BOTTOM]
    };
    config.imeTouch = {
        values[CFG_IME_LEFT], values[CFG_IME_TOP],
        values[CFG_IME_RIGHT], values[CFG_IME_BOTTOM]
    };
    config.directTouch = values[CFG_DIRECT_TOUCH] != 0;
    config.laptopMode = values[CFG_LAPTOP_MODE] != 0;
    config.touchpadMaxX = std::max(1, values[CFG_TOUCHPAD_MAX_X]);
    config.touchpadMaxY = std::max(1, values[CFG_TOUCHPAD_MAX_Y]);
    config.touchpadResolution = std::max(1, values[CFG_TOUCHPAD_RESOLUTION]);
    config.debugAllEvents = values[CFG_DEBUG_ALL_EVENTS] != 0;
    config.naturalScroll = values[CFG_NATURAL_SCROLL] != 0;
    config.mouseSensitivity = std::max(0.05f, values[CFG_MOUSE_SENSITIVITY_MILLI] / 1000.0f);
    config.tapTimeoutMs = std::max(50, values[CFG_TAP_TIMEOUT_MS]);
    config.doubleTapTimeoutMs = std::max(100, values[CFG_DOUBLE_TAP_TIMEOUT_MS]);
    config.tapSlopFraction = std::clamp(values[CFG_TAP_SLOP_MILLI] / 1000.0f, 0.002f, 0.1f);
    config.gestureFingers = std::clamp(values[CFG_GESTURE_FINGERS], 3, 4);
    config.menuButton = {
        values[CFG_MENU_BUTTON_LEFT], values[CFG_MENU_BUTTON_TOP],
        values[CFG_MENU_BUTTON_RIGHT], values[CFG_MENU_BUTTON_BOTTOM]
    };
    config.generation = values[CFG_GENERATION];
    return config;
}

constexpr bool sameRect(const Rect& left, const Rect& right) noexcept {
    return left.left == right.left && left.top == right.top &&
        left.right == right.right && left.bottom == right.bottom;
}

inline bool sameConfigSemantics(const Config& left, const Config& right) noexcept {
    return left.version == right.version && left.profile == right.profile &&
        left.rotation == right.rotation && left.hostWidth == right.hostWidth &&
        left.hostHeight == right.hostHeight && sameRect(left.fullscreen, right.fullscreen) &&
        sameRect(left.trackpad, right.trackpad) && sameRect(left.imeTouch, right.imeTouch) &&
        sameRect(left.menuButton, right.menuButton) &&
        left.directTouch == right.directTouch &&
        left.laptopMode == right.laptopMode && left.touchpadMaxX == right.touchpadMaxX &&
        left.touchpadMaxY == right.touchpadMaxY &&
        left.touchpadResolution == right.touchpadResolution &&
        left.debugAllEvents == right.debugAllEvents &&
        left.naturalScroll == right.naturalScroll &&
        left.mouseSensitivity == right.mouseSensitivity &&
        left.tapTimeoutMs == right.tapTimeoutMs &&
        left.doubleTapTimeoutMs == right.doubleTapTimeoutMs &&
        left.tapSlopFraction == right.tapSlopFraction &&
        left.gestureFingers == right.gestureFingers;
}

inline bool configInvalidatesActiveGesture(const Config& left, const Config& right) noexcept {
    return left.profile != right.profile || left.rotation != right.rotation ||
        left.hostWidth != right.hostWidth || left.hostHeight != right.hostHeight ||
        !sameRect(left.fullscreen, right.fullscreen) || !sameRect(left.trackpad, right.trackpad) ||
        left.directTouch != right.directTouch || left.laptopMode != right.laptopMode ||
        left.touchpadMaxX != right.touchpadMaxX || left.touchpadMaxY != right.touchpadMaxY ||
        left.touchpadResolution != right.touchpadResolution;
}

struct PhysicalContact {
    int slot = 0;
    int trackingId = -1;
    int x = 0;
    int y = 0;
    int major = 0;
};

struct MappedContact {
    int trackingId = -1;
    float screenX = 0;
    float screenY = 0;
    float localX = 0;
    float localY = 0;
    int virtualX = 0;
    int virtualY = 0;
    int major = 20;
};

struct SlotState {
    int trackingId = -1;
    int x = 0;
    int y = 0;
    int major = 0;
};

struct Device {
    int fd = -1;
    std::string path;
    std::string name;
    input_id id{};
    input_absinfo xInfo{};
    input_absinfo yInfo{};
    int currentSlot = 0;
    std::array<SlotState, kMaxPhysicalSlots> slots{};

    ~Device() {
        if (fd >= 0) ::close(fd);
    }

    std::vector<PhysicalContact> contacts() const {
        std::vector<PhysicalContact> result;
        result.reserve(8);
        for (int index = 0; index < kMaxPhysicalSlots; ++index) {
            const auto& slot = slots[static_cast<size_t>(index)];
            if (slot.trackingId < 0) continue;
            result.push_back({index, slot.trackingId, slot.x, slot.y, slot.major});
        }
        return result;
    }

    void clear() noexcept {
        currentSlot = 0;
        for (auto& slot : slots) {
            slot = {};
            slot.trackingId = -1;
        }
    }
};

enum class Target { NONE, FULLSCREEN, TRACKPAD, IGNORED };

constexpr const char* targetName(Target target) noexcept {
    switch (target) {
        case Target::FULLSCREEN: return "fullscreen";
        case Target::TRACKPAD: return "laptop_trackpad";
        case Target::IGNORED: return "ignored";
        default: return "none";
    }
}

constexpr int linuxKeyCodeForAndroid(int keyCode) noexcept {
    switch (keyCode) {
        case AKEYCODE_ESCAPE: return KEY_ESC;
        case AKEYCODE_1: return KEY_1;
        case AKEYCODE_2: return KEY_2;
        case AKEYCODE_3: return KEY_3;
        case AKEYCODE_4: return KEY_4;
        case AKEYCODE_5: return KEY_5;
        case AKEYCODE_6: return KEY_6;
        case AKEYCODE_7: return KEY_7;
        case AKEYCODE_8: return KEY_8;
        case AKEYCODE_9: return KEY_9;
        case AKEYCODE_0: return KEY_0;
        case AKEYCODE_MINUS: return KEY_MINUS;
        case AKEYCODE_EQUALS: return KEY_EQUAL;
        case AKEYCODE_DEL: return KEY_BACKSPACE;
        case AKEYCODE_TAB: return KEY_TAB;
        case AKEYCODE_Q: return KEY_Q;
        case AKEYCODE_W: return KEY_W;
        case AKEYCODE_E: return KEY_E;
        case AKEYCODE_R: return KEY_R;
        case AKEYCODE_T: return KEY_T;
        case AKEYCODE_Y: return KEY_Y;
        case AKEYCODE_U: return KEY_U;
        case AKEYCODE_I: return KEY_I;
        case AKEYCODE_O: return KEY_O;
        case AKEYCODE_P: return KEY_P;
        case AKEYCODE_LEFT_BRACKET: return KEY_LEFTBRACE;
        case AKEYCODE_RIGHT_BRACKET: return KEY_RIGHTBRACE;
        case AKEYCODE_ENTER: return KEY_ENTER;
        case AKEYCODE_A: return KEY_A;
        case AKEYCODE_S: return KEY_S;
        case AKEYCODE_D: return KEY_D;
        case AKEYCODE_F: return KEY_F;
        case AKEYCODE_G: return KEY_G;
        case AKEYCODE_H: return KEY_H;
        case AKEYCODE_J: return KEY_J;
        case AKEYCODE_K: return KEY_K;
        case AKEYCODE_L: return KEY_L;
        case AKEYCODE_SEMICOLON: return KEY_SEMICOLON;
        case AKEYCODE_APOSTROPHE: return KEY_APOSTROPHE;
        case AKEYCODE_GRAVE: return KEY_GRAVE;
        case AKEYCODE_BACKSLASH: return KEY_BACKSLASH;
        case AKEYCODE_Z: return KEY_Z;
        case AKEYCODE_X: return KEY_X;
        case AKEYCODE_C: return KEY_C;
        case AKEYCODE_V: return KEY_V;
        case AKEYCODE_B: return KEY_B;
        case AKEYCODE_N: return KEY_N;
        case AKEYCODE_M: return KEY_M;
        case AKEYCODE_COMMA: return KEY_COMMA;
        case AKEYCODE_PERIOD: return KEY_DOT;
        case AKEYCODE_SLASH: return KEY_SLASH;
        case AKEYCODE_SPACE: return KEY_SPACE;
        case AKEYCODE_SHIFT_LEFT: return KEY_LEFTSHIFT;
        case AKEYCODE_SHIFT_RIGHT: return KEY_RIGHTSHIFT;
        case AKEYCODE_CTRL_LEFT: return KEY_LEFTCTRL;
        case AKEYCODE_CTRL_RIGHT: return KEY_RIGHTCTRL;
        case AKEYCODE_ALT_LEFT: return KEY_LEFTALT;
        case AKEYCODE_ALT_RIGHT: return KEY_RIGHTALT;
        case AKEYCODE_META_LEFT: return KEY_LEFTMETA;
        case AKEYCODE_META_RIGHT: return KEY_RIGHTMETA;
        case AKEYCODE_CAPS_LOCK: return KEY_CAPSLOCK;
        case AKEYCODE_PAGE_UP: return KEY_PAGEUP;
        case AKEYCODE_PAGE_DOWN: return KEY_PAGEDOWN;
        case AKEYCODE_MOVE_HOME: return KEY_HOME;
        case AKEYCODE_MOVE_END: return KEY_END;
        case AKEYCODE_INSERT: return KEY_INSERT;
        case AKEYCODE_DPAD_LEFT: return KEY_LEFT;
        case AKEYCODE_DPAD_RIGHT: return KEY_RIGHT;
        case AKEYCODE_DPAD_UP: return KEY_UP;
        case AKEYCODE_DPAD_DOWN: return KEY_DOWN;
        case AKEYCODE_FORWARD_DEL: return KEY_DELETE;
        case AKEYCODE_F1: return KEY_F1;
        case AKEYCODE_F2: return KEY_F2;
        case AKEYCODE_F3: return KEY_F3;
        case AKEYCODE_F4: return KEY_F4;
        case AKEYCODE_F5: return KEY_F5;
        case AKEYCODE_F6: return KEY_F6;
        case AKEYCODE_F7: return KEY_F7;
        case AKEYCODE_F8: return KEY_F8;
        case AKEYCODE_F9: return KEY_F9;
        case AKEYCODE_F10: return KEY_F10;
        case AKEYCODE_F11: return KEY_F11;
        case AKEYCODE_F12: return KEY_F12;
        default: return -1;
    }
}

}  // namespace dextop::input
