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
#include <utility>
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
//                   "printTimeS":num,"filamentMm":num,"filamentG":num,"layerCount":int,
//                   "cost":num,"filamentType":str,"layerHeight":num}
//   SettingDefs:   {"ok":true,"settings":[{"key":str,"label":str,"category":str,"tooltip":str,
//                   "type":str,"unit":str,"part":str,"mode":str,"enumValues":[str],
//                   "enumLabels":[str],"min":num?,"max":num?}]}   (Engine::setting_defs)
//   Message:       {"severity":"info"|"warning"|"error","text":str,"optionKey":str}
// A number that is not finite is written as null.
std::string to_json(const LoadResult &result);
std::string to_json(const ProfileResult &result);
std::string to_json(const ProfileInfo &info);
std::string to_json(const std::vector<std::string> &strings);
std::string to_json(const SliceResult &result);
std::string to_json(const std::vector<SettingDef> &defs);
std::string to_json(const std::vector<Message> &messages);

// Setting changes cross JNI as one text, a line per setting: "key=value\n".
// Keys hold no '=' and OrcaSlicer's text format puts no raw line break in a
// value (string settings escape theirs), so the split is unambiguous. Lines
// without '=' are skipped; an empty text means no changes.
using OptionList = std::vector<std::pair<std::string, std::string>>;
OptionList parse_options(const std::string &text);

// Replaces every earlier set_option() change of `engine` with `text`'s
// (parse_options). All or nothing: on a bad key or value, every change is
// dropped again and the profile's own values apply.
//   {"ok":bool,"error":str,"optionKey":str}   optionKey names the rejected setting
std::string set_options(Engine &engine, const std::string &text);

// The profile's own values (Engine::get_profile_option) of the settings named
// in `keys` (one per line), as
//   {"ok":true,"values":{key:str,...}}
// An unknown key gets "".
std::string get_profile_options(const Engine &engine, const std::string &keys);

// The loaded model's plates and the selected plate's objects (Engine::plates,
// Engine::objects), as
//   {"ok":true,"selected":int,"plates":[{"index":int,"name":str,"objectCount":int}],
//    "objects":[{"name":str,"sizeX":num,"sizeY":num,"sizeZ":num,"instances":int,
//                "parts":int,"negativeVolumes":int,"fits":bool}],
//    "fitScale":num}   the factor at which the plate's objects fit (Engine::fit_scale)
std::string model_info(const Engine &engine);

// Chooses the plate to slice, then applies the model tools in this order: lay
// flat (if `lay_flat`), scale by `scale` (1 = unchanged), and centre on the
// bed (if `center`; nothing to do on an empty plate), then the 3D view's
// per-copy `edits`: ';'-separated, each ','-separated fields (object and copy
// as Engine::lay_on_face takes them):
//   "f,object,copy,nx,ny,nz"  lay the face with this outward normal on the bed
//   "r,object,copy,degrees"   turn about the vertical through the copy's middle
//   "m,object,copy,dx,dy"     move by mm
// An edit that is malformed or names no copy fails the call.
//   {"ok":bool,"error":str}
std::string place_model(Engine &engine, int plate, bool lay_flat, double scale, bool center,
                        const std::string &edits = std::string());

// Writes the selected plate for the app's 3D viewer (Engine::write_preview).
//   {"ok":bool,"error":str}
std::string write_preview(const Engine &engine, const std::string &path);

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
