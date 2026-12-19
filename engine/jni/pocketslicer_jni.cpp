// JNI entry points for the Android app's NativeEngine class
// (android/app/src/main/java/io/github/reyvanza/pocketslicer/engine/NativeEngine.kt).
//
// This file only moves strings across JNI; everything with logic in it is in
// bridge.cpp, which is unit-tested on Linux. Rules kept here:
//   - no C++ exception crosses into the JVM (bridge::guarded);
//   - strings cross as UTF-16 (see bridge.h);
//   - no call back into the JVM: libslic3r may report progress from worker
//     threads, so progress is stored and polled (nativeProgress);
//   - a Session is used from one thread at a time, except nativeCancel() and
//     nativeProgress(), which may run on any thread during nativeSlice().
#include "bridge.h"

#include "pocketslicer/engine.h"

#include <jni.h>

#include <string>

namespace bridge = pocketslicer::bridge;

namespace {

struct Session
{
    pocketslicer::Engine engine;
    bridge::ProgressBox  progress;
};

std::string from_java(JNIEnv *env, jstring text)
{
    if (text == nullptr)
        return {};
    const jsize    len = env->GetStringLength(text);
    std::u16string utf16(size_t(len), u'\0');
    env->GetStringRegion(text, 0, len, reinterpret_cast<jchar *>(utf16.data()));
    return bridge::utf16_to_utf8(utf16);
}

jstring to_java(JNIEnv *env, const std::string &utf8)
{
    const std::u16string utf16 = bridge::utf8_to_utf16(utf8);
    return env->NewString(reinterpret_cast<const jchar *>(utf16.data()), jsize(utf16.size()));
}

Session *session_of(jlong handle) { return reinterpret_cast<Session *>(handle); }

} // namespace

extern "C" {

JNIEXPORT jstring JNICALL Java_io_github_reyvanza_pocketslicer_engine_NativeEngine_nativeEngineVersion(JNIEnv *env, jclass)
{
    return to_java(env, pocketslicer::engine_version());
}

JNIEXPORT void JNICALL Java_io_github_reyvanza_pocketslicer_engine_NativeEngine_nativeSetDirs(JNIEnv *env, jclass,
                                                                                               jstring resources,
                                                                                               jstring temporary)
{
    const std::string res = from_java(env, resources), tmp = from_java(env, temporary);
    bridge::guarded([&] {
        pocketslicer::set_resources_dir(res);
        pocketslicer::set_temporary_dir(tmp);
        return std::string();
    });
}

JNIEXPORT jlong JNICALL Java_io_github_reyvanza_pocketslicer_engine_NativeEngine_nativeCreate(JNIEnv *, jclass)
{
    try {
        return reinterpret_cast<jlong>(new Session());
    } catch (...) {
        return 0; // NativeEngine turns 0 into an exception
    }
}

JNIEXPORT void JNICALL Java_io_github_reyvanza_pocketslicer_engine_NativeEngine_nativeDestroy(JNIEnv *, jclass, jlong handle)
{
    delete session_of(handle);
}

JNIEXPORT jstring JNICALL Java_io_github_reyvanza_pocketslicer_engine_NativeEngine_nativeLoadProfile(JNIEnv *env, jclass,
                                                                                                    jlong   handle,
                                                                                                    jstring path)
{
    const std::string p = from_java(env, path);
    return to_java(env, bridge::guarded([&] { return bridge::to_json(session_of(handle)->engine.load_profile(p)); }));
}

JNIEXPORT jstring JNICALL Java_io_github_reyvanza_pocketslicer_engine_NativeEngine_nativeSaveProfile(JNIEnv *env, jclass,
                                                                                                    jlong   handle,
                                                                                                    jstring path)
{
    const std::string p = from_java(env, path);
    return to_java(env, bridge::guarded([&] {
                       std::string error;
                       const bool  ok = session_of(handle)->engine.save_profile(p, &error);
                       return "{\"ok\":" + std::string(ok ? "true" : "false") + ",\"error\":" + bridge::json_string(error) + "}";
                   }));
}

JNIEXPORT jstring JNICALL Java_io_github_reyvanza_pocketslicer_engine_NativeEngine_nativeLoadModel(JNIEnv *env, jclass,
                                                                                                  jlong   handle,
                                                                                                  jstring path)
{
    const std::string p = from_java(env, path);
    // A new job starts with a model load: clear the last job's progress now, so
    // a progress poll before nativeSlice() starts does not show the old 100%.
    session_of(handle)->progress.reset();
    return to_java(env, bridge::guarded([&] { return bridge::to_json(session_of(handle)->engine.load_model(p)); }));
}

JNIEXPORT jstring JNICALL Java_io_github_reyvanza_pocketslicer_engine_NativeEngine_nativeSettingDefs(JNIEnv *env, jclass)
{
    return to_java(env, bridge::guarded([] { return bridge::to_json(pocketslicer::Engine::setting_defs()); }));
}

JNIEXPORT jstring JNICALL Java_io_github_reyvanza_pocketslicer_engine_NativeEngine_nativeModelInfo(JNIEnv *env, jclass,
                                                                                                  jlong handle)
{
    return to_java(env, bridge::guarded([&] { return bridge::model_info(session_of(handle)->engine); }));
}

JNIEXPORT jstring JNICALL Java_io_github_reyvanza_pocketslicer_engine_NativeEngine_nativePlaceModel(JNIEnv *env, jclass,
                                                                                                   jlong    handle,
                                                                                                   jint     plate,
                                                                                                   jboolean lay_flat,
                                                                                                   jdouble  scale,
                                                                                                   jboolean center,
                                                                                                   jstring  edits)
{
    const std::string edit_list = from_java(env, edits);
    return to_java(env, bridge::guarded([&] {
                       return bridge::place_model(session_of(handle)->engine, int(plate), lay_flat == JNI_TRUE, double(scale),
                                                  center == JNI_TRUE, edit_list);
                   }));
}

JNIEXPORT jstring JNICALL Java_io_github_reyvanza_pocketslicer_engine_NativeEngine_nativeWritePreview(JNIEnv *env, jclass,
                                                                                                     jlong   handle,
                                                                                                     jstring path)
{
    const std::string p = from_java(env, path);
    return to_java(env, bridge::guarded([&] { return bridge::write_preview(session_of(handle)->engine, p); }));
}

JNIEXPORT jstring JNICALL Java_io_github_reyvanza_pocketslicer_engine_NativeEngine_nativeSetOptions(JNIEnv *env, jclass,
                                                                                                   jlong   handle,
                                                                                                   jstring options)
{
    const std::string text = from_java(env, options);
    return to_java(env, bridge::guarded([&] { return bridge::set_options(session_of(handle)->engine, text); }));
}

JNIEXPORT jstring JNICALL Java_io_github_reyvanza_pocketslicer_engine_NativeEngine_nativeGetProfileOptions(JNIEnv *env, jclass,
                                                                                                   jlong   handle,
                                                                                                   jstring keys)
{
    const std::string text = from_java(env, keys);
    return to_java(env, bridge::guarded([&] { return bridge::get_profile_options(session_of(handle)->engine, text); }));
}

JNIEXPORT jstring JNICALL Java_io_github_reyvanza_pocketslicer_engine_NativeEngine_nativeValidate(JNIEnv *env, jclass,
                                                                                                 jlong handle)
{
    // The array is wrapped so that guarded()'s {"ok":false,...} shape also fits.
    return to_java(env, bridge::guarded([&] {
                       return "{\"ok\":true,\"messages\":" + bridge::to_json(session_of(handle)->engine.validate()) + "}";
                   }));
}

JNIEXPORT jstring JNICALL Java_io_github_reyvanza_pocketslicer_engine_NativeEngine_nativeSlice(JNIEnv *env, jclass,
                                                                                              jlong   handle,
                                                                                              jstring gcode_path)
{
    const std::string out     = from_java(env, gcode_path);
    Session          *session = session_of(handle);
    session->progress.reset();
    return to_java(env, bridge::guarded([&] {
                       return bridge::to_json(session->engine.slice_to_file(out, session->progress.callback()));
                   }));
}

JNIEXPORT jstring JNICALL Java_io_github_reyvanza_pocketslicer_engine_NativeEngine_nativeProgress(JNIEnv *env, jclass,
                                                                                                 jlong handle)
{
    return to_java(env, bridge::guarded([&] { return session_of(handle)->progress.json(); }));
}

JNIEXPORT void JNICALL Java_io_github_reyvanza_pocketslicer_engine_NativeEngine_nativeCancel(JNIEnv *, jclass, jlong handle)
{
    session_of(handle)->engine.cancel();
}

} // extern "C"
