// Helpers between the engine API and the Android app's JNI layer
// (engine/jni/pocketslicer_jni.cpp). Nothing here needs JNI or libslic3r, so the
// same code is unit-tested on Linux, under AddressSanitizer, in engine_tests.
//
// Results cross JNI as one JSON string each, so the Kotlin side needs no JNI
// object construction. Strings cross as UTF-16: JNI's NewStringUTF() takes
// "modified UTF-8" and aborts on 4-byte sequences or invalid bytes, which file
// names and error texts can contain.
#pragma once

#include "pocketslicer/engine.h"

#include <functional>
#include <mutex>
#include <string>
#include <vector>

namespace pocketslicer::bridge {

// UTF-8 to UTF-16. Invalid or truncated sequences, overlong forms and encoded
// surrogates each become U+FFFD, so any byte string converts.
std::u16string utf8_to_utf16(const std::string &utf8);
// UTF-16 to UTF-8. An unpaired surrogate becomes U+FFFD.
std::string utf16_to_utf8(const std::u16string &utf16);

// JSON string literal, quotes included. Control characters are escaped; other
// bytes pass through (callers convert the whole document with utf8_to_utf16).
std::string json_string(const std::string &text);

// The JSON documents the app parses (app/.../engine/EngineJson.kt).
//   LoadResult:    {"ok":bool,"error":str,"hasEmbeddedProfile":bool,"notices":[Message]}
//   ProfileResult: {"ok":bool,"error":str,"substitutedKeys":[str],"unknownKeys":[str],
//                   "info":ProfileInfo,"problems":[Message]}
//   ProfileInfo:   {"printerName":str,"filamentName":str,"processName":str,"source":str,
//                   "printerKeys":int,"filamentKeys":int,"processKeys":int}
//   SliceResult:   {"ok":bool,"canceled":bool,"error":str,"warnings":[Message],
//                   "printTimeS":num,"filamentMm":num,"filamentG":num,"layerCount":int}
//   Message:       {"severity":"info"|"warning"|"error","text":str,"optionKey":str}
// A number that is not finite is written as null.
std::string to_json(const LoadResult &result);
std::string to_json(const ProfileResult &result);
std::string to_json(const ProfileInfo &info);
std::string to_json(const std::vector<std::string> &strings);
std::string to_json(const SliceResult &result);
std::string to_json(const std::vector<Message> &messages);

// Latest progress of a running slice. libslic3r may report progress from its
// worker threads, where no JNIEnv exists, so the engine's callback only stores
// it here and the app polls with the native progress call. Thread-safe.
class ProgressBox
{
public:
    void        reset();                                      // before a slice: percent -1, no stage
    void        set(int percent, const std::string &stage);   // ignores a percent lower than the last one
    std::string json() const;                                 // {"percent":int,"stage":str}
    ProgressFn  callback();                                   // for Engine::slice_to_file(); valid while this lives

private:
    mutable std::mutex m_mutex;
    int                m_percent = -1;
    std::string        m_stage;
};

// Runs `call` and returns its JSON. A C++ exception must never cross into the
// JVM (it would abort the process), so one becomes {"ok":false,"error":...}.
std::string guarded(const std::function<std::string()> &call);

} // namespace pocketslicer::bridge
