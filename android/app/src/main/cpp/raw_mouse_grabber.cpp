/*
 * Exclusive kernel EVIOCGRAB reader for physical mice during Vdex Book Game
 * Capture. Uses batched evdev reads (up to 32 events per syscall) and epoll so
 * 1000 Hz gaming mice run with minimal syscall and JNI overhead.
 */
#include "raw_mouse_grabber.h"

#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <linux/input.h>
#include <sys/epoll.h>
#include <sys/eventfd.h>
#include <sys/ioctl.h>
#include <unistd.h>

#include <array>
#include <cstdint>
#include <algorithm>
#include <cstring>
#include <unordered_map>

namespace dextop::input {

namespace {
constexpr size_t kEventBatchSize = 32;
}  // namespace

RawMouseGrabber::~RawMouseGrabber() {
    stop();
}

bool RawMouseGrabber::start(JavaVM* vm, jobject serviceGlobalRef) {
    std::lock_guard<std::mutex> lock(mutex_);
    stopLocked();
    auto deleteRefOnFail = [vm, serviceGlobalRef]() {
        if (vm == nullptr || serviceGlobalRef == nullptr) return;
        JNIEnv* env = nullptr;
        if (vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) == JNI_OK && env != nullptr) {
            env->DeleteGlobalRef(serviceGlobalRef);
        }
    };
    if (vm == nullptr || serviceGlobalRef == nullptr) {
        deleteRefOnFail();
        return false;
    }

    std::vector<int> fds = openAndGrabPhysicalMice();
    if (fds.empty()) {
        LOGW("RawMouseGrabber: no physical mouse devices available to grab");
        deleteRefOnFail();
        return false;
    }

    UniqueFd wake(::eventfd(0, EFD_NONBLOCK | EFD_CLOEXEC));
    UniqueFd ep(::epoll_create1(EPOLL_CLOEXEC));
    if (!wake || !ep) {
        releaseFds(fds);
        deleteRefOnFail();
        return false;
    }

    struct epoll_event ev{};
    ev.events = EPOLLIN;
    ev.data.fd = wake.get();
    if (::epoll_ctl(ep.get(), EPOLL_CTL_ADD, wake.get(), &ev) < 0) {
        releaseFds(fds);
        deleteRefOnFail();
        return false;
    }
    for (int fd : fds) {
        ev.events = EPOLLIN | EPOLLERR | EPOLLHUP;
        ev.data.fd = fd;
        ::epoll_ctl(ep.get(), EPOLL_CTL_ADD, fd, &ev);
    }

    vm_ = vm;
    serviceRef_ = serviceGlobalRef;
    mouseFds_ = std::move(fds);
    wakeFd_ = std::move(wake);
    epollFd_ = std::move(ep);
    running_.store(true, std::memory_order_release);
    worker_ = std::thread([this]() { runLoop(); });
    LOGI("RawMouseGrabber: grabbed %zu physical mouse device(s)", mouseFds_.size());
    return true;
}

void RawMouseGrabber::stop() {
    std::lock_guard<std::mutex> lock(mutex_);
    stopLocked();
}

bool RawMouseGrabber::isPhysicalMouse(int fd, std::string& outName) {
    char nameBuf[128] = {0};
    if (::ioctl(fd, EVIOCGNAME(sizeof(nameBuf) - 1), nameBuf) >= 0) {
        outName = nameBuf;
    }
    if (outName.find("Dextop") != std::string::npos ||
        outName.find("Vdex") != std::string::npos ||
        outName.find("Virtual") != std::string::npos) {
        return false;
    }

    std::array<unsigned long, (EV_MAX / (sizeof(unsigned long) * 8)) + 1> evBits{};
    std::array<unsigned long, (REL_MAX / (sizeof(unsigned long) * 8)) + 1> relBits{};
    std::array<unsigned long, (KEY_MAX / (sizeof(unsigned long) * 8)) + 1> keyBits{};
    if (::ioctl(fd, EVIOCGBIT(0, sizeof(evBits)), evBits.data()) < 0) return false;
    if (!testBit(evBits, EV_REL) || !testBit(evBits, EV_KEY)) return false;
    if (::ioctl(fd, EVIOCGBIT(EV_REL, sizeof(relBits)), relBits.data()) < 0) return false;
    if (::ioctl(fd, EVIOCGBIT(EV_KEY, sizeof(keyBits)), keyBits.data()) < 0) return false;
    return testBit(relBits, REL_X) && testBit(relBits, REL_Y) && testBit(keyBits, BTN_LEFT);
}

std::vector<int> RawMouseGrabber::openAndGrabPhysicalMice() {
    std::vector<int> grabbed;
    DIR* dir = ::opendir("/dev/input");
    if (dir == nullptr) return grabbed;

    while (struct dirent* ent = ::readdir(dir)) {
        if (std::strncmp(ent->d_name, "event", 5) != 0) continue;
        std::string path = std::string("/dev/input/") + ent->d_name;
        int fd = ::open(path.c_str(), O_RDONLY | O_NONBLOCK | O_CLOEXEC);
        if (fd < 0) continue;

        std::string name;
        if (!isPhysicalMouse(fd, name)) {
            ::close(fd);
            continue;
        }
        if (::ioctl(fd, EVIOCGRAB, 1) < 0) {
            LOGW("RawMouseGrabber: EVIOCGRAB failed for %s (%s): %s",
                 path.c_str(), name.c_str(), std::strerror(errno));
            ::close(fd);
            continue;
        }
        LOGI("RawMouseGrabber: grabbed %s (%s)", path.c_str(), name.c_str());
        grabbed.push_back(fd);
    }
    ::closedir(dir);
    return grabbed;
}

void RawMouseGrabber::releaseFds(std::vector<int>& fds) noexcept {
    for (int fd : fds) {
        if (fd >= 0) {
            ::ioctl(fd, EVIOCGRAB, 0);
            ::close(fd);
        }
    }
    fds.clear();
}

void RawMouseGrabber::stopLocked() {
    running_.store(false, std::memory_order_release);
    if (wakeFd_) {
        const uint64_t one = 1;
        const ssize_t ignored = ::write(wakeFd_.get(), &one, sizeof(one));
        (void)ignored;
    }
    if (worker_.joinable()) worker_.join();
    epollFd_.reset();
    wakeFd_.reset();
    releaseFds(mouseFds_);
    if (serviceRef_ != nullptr && vm_ != nullptr) {
        JNIEnv* env = nullptr;
        bool attached = false;
        if (vm_->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) != JNI_OK) {
            if (vm_->AttachCurrentThread(&env, nullptr) == JNI_OK) attached = true;
        }
        if (env != nullptr) env->DeleteGlobalRef(serviceRef_);
        if (attached) vm_->DetachCurrentThread();
        serviceRef_ = nullptr;
    }
    vm_ = nullptr;
}

void RawMouseGrabber::runLoop() {
    JNIEnv* env = nullptr;
    bool attached = false;
    if (vm_->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) != JNI_OK) {
        if (vm_->AttachCurrentThread(&env, nullptr) != JNI_OK) return;
        attached = true;
    }

    jclass cls = env->GetObjectClass(serviceRef_);
    jmethodID onRawMouse = cls != nullptr
        ? env->GetMethodID(cls, "onNativeRawMouseEvent", "(IIII)V")
        : nullptr;
    if (cls != nullptr) env->DeleteLocalRef(cls);
    if (onRawMouse == nullptr) {
        if (env->ExceptionCheck()) env->ExceptionClear();
        if (attached) vm_->DetachCurrentThread();
        return;
    }

    struct PendingDelta { int64_t dx = 0; int64_t dy = 0; };
    struct epoll_event events[8];
    struct input_event batch[kEventBatchSize];
    std::unordered_map<int, PendingDelta> deltas;

    auto dropDevice = [&](int fd) {
        ::epoll_ctl(epollFd_.get(), EPOLL_CTL_DEL, fd, nullptr);
        ::ioctl(fd, EVIOCGRAB, 0);
        ::close(fd);
        deltas.erase(fd);
        std::lock_guard<std::mutex> lock(mutex_);
        auto it = std::find(mouseFds_.begin(), mouseFds_.end(), fd);
        if (it != mouseFds_.end()) *it = -1;
    };

    while (running_.load(std::memory_order_relaxed)) {
        const int n = ::epoll_wait(epollFd_.get(), events, 8, -1);
        if (n < 0) {
            if (errno == EINTR) continue;
            break;
        }

        for (int i = 0; i < n; ++i) {
            const int fd = events[i].data.fd;
            if (fd == wakeFd_.get()) {
                uint64_t drain = 0;
                const ssize_t ignored = ::read(wakeFd_.get(), &drain, sizeof(drain));
                (void)ignored;
                continue;
            }
            if ((events[i].events & (EPOLLERR | EPOLLHUP)) != 0) {
                LOGW("RawMouseGrabber: fd=%d unplugged (epoll 0x%x)", fd, events[i].events);
                dropDevice(fd);
                continue;
            }

            bool disconnected = false;
            while (true) {
                const ssize_t bytes = ::read(fd, batch, sizeof(batch));
                if (bytes <= 0) {
                    if (bytes < 0 && errno == EINTR) continue;
                    if (bytes == 0 || (bytes < 0 && errno == ENODEV)) disconnected = true;
                    break;
                }
                PendingDelta& delta = deltas[fd];
                const size_t count = static_cast<size_t>(bytes) / sizeof(struct input_event);
                for (size_t k = 0; k < count; ++k) {
                    const struct input_event& ie = batch[k];
                    if (ie.type == EV_REL) {
                        if (ie.code == REL_X) delta.dx += ie.value;
                        else if (ie.code == REL_Y) delta.dy += ie.value;
                    } else if (ie.type == EV_KEY &&
                               (ie.code == BTN_LEFT || ie.code == BTN_RIGHT || ie.code == BTN_MIDDLE) &&
                               (ie.value == 0 || ie.value == 1)) {
                        env->CallVoidMethod(serviceRef_, onRawMouse, 0, 0,
                                            static_cast<jint>(ie.code), static_cast<jint>(ie.value));
                        if (env->ExceptionCheck()) env->ExceptionClear();
                    } else if (ie.type == EV_SYN && ie.code == SYN_REPORT) {
                        if (delta.dx != 0 || delta.dy != 0) {
                            const jint clampedDx = static_cast<jint>(
                                std::clamp<int64_t>(delta.dx, INT32_MIN, INT32_MAX));
                            const jint clampedDy = static_cast<jint>(
                                std::clamp<int64_t>(delta.dy, INT32_MIN, INT32_MAX));
                            env->CallVoidMethod(serviceRef_, onRawMouse, clampedDx, clampedDy, 0, 0);
                            if (env->ExceptionCheck()) env->ExceptionClear();
                            delta.dx = 0;
                            delta.dy = 0;
                        }
                    }
                }
            }
            if (disconnected) {
                LOGW("RawMouseGrabber: fd=%d disconnected (ENODEV/EOF)", fd);
                dropDevice(fd);
            }
        }
    }
    if (attached) vm_->DetachCurrentThread();
}

RawMouseGrabber& rawMouseGrabber() {
    static RawMouseGrabber instance;
    return instance;
}

}  // namespace dextop::input
