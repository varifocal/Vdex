/*
 * Privileged evdev/uinput touch, trackpad, keyboard, and gamepad engine.
 * Owns the background epoll loop that translates host touchscreen gestures into
 * virtual uinput devices.
 */
#pragma once

#include <jni.h>

#include <memory>
#include <string>
#include <vector>

namespace dextop::input {

class Engine {
public:
    Engine(JavaVM* vm, JNIEnv* env, jobject service);
    ~Engine();

    Engine(const Engine&) = delete;
    Engine& operator=(const Engine&) = delete;

    void configure(const std::vector<int>& values);
    bool start();
    void stop(const std::string& reason);
    void setOutputReady(bool ready);
    void inject(const std::vector<int>& triples);
    bool injectKeyboard(int keyCode, int action, int metaState, int repeatCount);
    void setKeyboardVisible(bool visible);
    void setGamepadVisible(bool visible);
    bool injectGamepad(int code, int value);
    std::string probe() const;

private:
    struct Impl;
    std::unique_ptr<Impl> impl_;
};

Engine* engineFor(JNIEnv* env, jobject service);

}  // namespace dextop::input
