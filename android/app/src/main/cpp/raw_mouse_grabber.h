/*
 * Exclusive kernel EVIOCGRAB reader for physical mice during Vdex Book Game
 * Capture. Streams coalesced relative deltas and mouse button transitions back
 * to PrivilegedInputService with zero heap allocations in the hot loop.
 */
#pragma once

#include <jni.h>

#include <atomic>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

#include "input_types.h"

namespace dextop::input {

class RawMouseGrabber {
public:
    ~RawMouseGrabber();

    bool start(JavaVM* vm, jobject serviceGlobalRef);
    void stop();

private:
    static bool isPhysicalMouse(int fd, std::string& outName);
    static std::vector<int> openAndGrabPhysicalMice();
    static void releaseFds(std::vector<int>& fds) noexcept;

    void stopLocked();
    void runLoop();

    std::mutex mutex_;
    std::atomic<bool> running_{false};
    JavaVM* vm_ = nullptr;
    jobject serviceRef_ = nullptr;
    std::vector<int> mouseFds_;
    UniqueFd wakeFd_;
    UniqueFd epollFd_;
    std::thread worker_;
};

RawMouseGrabber& rawMouseGrabber();

}  // namespace dextop::input
