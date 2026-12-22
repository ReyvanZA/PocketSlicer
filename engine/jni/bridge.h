#pragma once

#include "pocketslicer/engine.h"

#include <functional>
#include <mutex>
#include <string>
#include <utility>
#include <vector>

namespace pocketslicer::bridge {

std::u16string utf8_to_utf16(const std::string &utf8);
std::string utf16_to_utf8(const std::u16string &utf16);

std::string json_string(const std::string &text);

std::string to_json(const LoadResult &result);
std::string to_json(const ProfileResult &result);
std::string to_json(const ProfileInfo &info);
std::string to_json(const std::vector<std::string> &strings);
std::string to_json(const SliceResult &result);
std::string to_json(const std::vector<SettingDef> &defs);
std::string to_json(const std::vector<Message> &messages);
std::string to_json(const std::vector<ObjectSetting> &settings);

using OptionList = std::vector<std::pair<std::string, std::string>>;
OptionList parse_options(const std::string &text);

std::string set_options(Engine &engine, const std::string &text);

std::string get_profile_options(const Engine &engine, const std::string &keys);

std::string model_info(const Engine &engine);

// object_settings: whether the slice uses the settings the project's objects carry themselves.
std::string place_model(Engine &engine, int plate, bool lay_flat, double scale, bool center,
                        const std::string &edits = std::string(), bool object_settings = true);

std::string write_preview(const Engine &engine, const std::string &path);

class ProgressBox
{
public:
    void        reset();
    void        set(int percent, const std::string &stage);
    std::string json() const;
    ProgressFn  callback();

private:
    mutable std::mutex m_mutex;
    int                m_percent = -1;
    std::string        m_stage;
};

std::string guarded(const std::function<std::string()> &call);

}
