#pragma once

#include <map>
#include <string>
#include <vector>

namespace reader {

// 极简 JSON 解析结果（无第三方依赖）。
struct JsonValue {
    enum Type { Null, Bool, Number, String, Array, Object } type = Null;
    bool boolValue = false;
    double numberValue = 0.0;
    std::string stringValue;
    std::vector<JsonValue> arrayValue;
    std::map<std::string, JsonValue> objectValue;

    const JsonValue* get(const std::string& key) const;
    std::string asString(const std::string& def = "") const;
    int asInt(int def = 0) const;
    float asFloat(float def = 0.0f) const;
    bool asBool(bool def = false) const;
};

// 解析 JSON 字符串，失败返回 false。
bool parseJson(const std::string& text, JsonValue& out);

}  // namespace reader
