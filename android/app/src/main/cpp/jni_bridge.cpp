/*
 * Thin JNI bridge exposing Vdex's privileged input Engine and RawMouseGrabber
 * to moe.n4tsu.dextop.input.PrivilegedInputService.
 */
#include <jni.h>

#include <string>
#include <vector>

#include "input_engine.h"
#include "raw_mouse_grabber.h"

namespace {

using dextop::input::Engine;
using dextop::input::rawMouseGrabber;


std::string jstringText(JNIEnv* env, jstring value) {
    if (value == nullptr) return {};
    const char* chars = env->GetStringUTFChars(value, nullptr);
    std::string result = chars != nullptr ? chars : "";
    if (chars != nullptr) env->ReleaseStringUTFChars(value, chars);
    return result;
}

std::vector<int> jintArrayValues(JNIEnv* env, jintArray array) {
    if (array == nullptr) return {};
    const jsize size = env->GetArrayLength(array);
    if (size <= 0) return {};
    std::vector<int> values(static_cast<size_t>(size));
    env->GetIntArrayRegion(array, 0, size, reinterpret_cast<jint*>(values.data()));
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return {};
    }
    return values;
}

}  // namespace

extern "C" JNIEXPORT jboolean JNICALL
Java_moe_n4tsu_dextop_input_PrivilegedInputService_nativeSetRawMouseGrab(
    JNIEnv* env, jobject service, jboolean grab) {
    JavaVM* vm = nullptr;
    if (env->GetJavaVM(&vm) != JNI_OK || vm == nullptr) return JNI_FALSE;
    if (grab == JNI_TRUE) {
        jobject ref = env->NewGlobalRef(service);
        if (ref == nullptr) return JNI_FALSE;
        return rawMouseGrabber().start(vm, ref) ? JNI_TRUE : JNI_FALSE;
    }
    rawMouseGrabber().stop();
    return JNI_TRUE;
}

extern "C" JNIEXPORT jstring JNICALL
Java_moe_n4tsu_dextop_input_PrivilegedInputService_nativeProbe(
    JNIEnv* env, jobject service) {
    const std::string result = dextop::input::engineFor(env, service)->probe();
    return env->NewStringUTF(result.c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_moe_n4tsu_dextop_input_PrivilegedInputService_nativeConfigure(
    JNIEnv* env, jobject service, jintArray config) {
    dextop::input::engineFor(env, service)->configure(jintArrayValues(env, config));
}

extern "C" JNIEXPORT jboolean JNICALL
Java_moe_n4tsu_dextop_input_PrivilegedInputService_nativeStart(
    JNIEnv* env, jobject service) {
    return dextop::input::engineFor(env, service)->start() ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_moe_n4tsu_dextop_input_PrivilegedInputService_nativeSetOutputReady(
    JNIEnv* env, jobject service, jboolean ready) {
    dextop::input::engineFor(env, service)->setOutputReady(ready == JNI_TRUE);
}

extern "C" JNIEXPORT void JNICALL
Java_moe_n4tsu_dextop_input_PrivilegedInputService_nativeInject(
    JNIEnv* env, jobject service, jintArray events) {
    dextop::input::engineFor(env, service)->inject(jintArrayValues(env, events));
}

extern "C" JNIEXPORT jboolean JNICALL
Java_moe_n4tsu_dextop_input_PrivilegedInputService_nativeInjectKeyboard(
    JNIEnv* env,
    jobject service,
    jint keyCode,
    jint action,
    jint metaState,
    jint repeatCount) {
    return dextop::input::engineFor(env, service)->injectKeyboard(keyCode, action, metaState, repeatCount)
        ? JNI_TRUE
        : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_moe_n4tsu_dextop_input_PrivilegedInputService_nativeSetKeyboardVisible(
    JNIEnv* env, jobject service, jboolean visible) {
    dextop::input::engineFor(env, service)->setKeyboardVisible(visible == JNI_TRUE);
}

extern "C" JNIEXPORT void JNICALL
Java_moe_n4tsu_dextop_input_PrivilegedInputService_nativeSetGamepadVisible(
    JNIEnv* env, jobject service, jboolean visible) {
    dextop::input::engineFor(env, service)->setGamepadVisible(visible == JNI_TRUE);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_moe_n4tsu_dextop_input_PrivilegedInputService_nativeInjectGamepad(
    JNIEnv* env, jobject service, jint code, jint value) {
    return dextop::input::engineFor(env, service)->injectGamepad(code, value) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_moe_n4tsu_dextop_input_PrivilegedInputService_nativeStop(
    JNIEnv* env, jobject service, jstring reason) {
    dextop::input::engineFor(env, service)->stop(jstringText(env, reason));
}
