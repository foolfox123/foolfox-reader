// ============================================================
// json_parser.cpp —— 极简 JSON 解析工具
// 支持对象/数组/字符串/数字/bool/null，供 C 接口解析输入。
// ============================================================

#include "json_parser.h"

#include <cctype>
#include <cstdlib>

namespace reader {

namespace {

class Parser {
public:
    explicit Parser(const std::string& s) : s_(s) {}

    bool parse(JsonValue& out) {
        skipWs();
        if (!parseValue(out)) {
            return false;
        }
        skipWs();
        return pos_ == s_.size();
    }

private:
    const std::string& s_;
    size_t pos_ = 0;

    void skipWs() {
        while (pos_ < s_.size() && std::isspace(static_cast<unsigned char>(s_[pos_]))) {
            ++pos_;
        }
    }

    bool parseValue(JsonValue& out) {
        skipWs();
        if (pos_ >= s_.size()) return false;
        char c = s_[pos_];
        if (c == '{') return parseObject(out);
        if (c == '[') return parseArray(out);
        if (c == '"') {
            out.type = JsonValue::String;
            return parseString(out.stringValue);
        }
        if (c == 't') return parseLiteral("true", out, JsonValue::Bool, true);
        if (c == 'f') return parseLiteral("false", out, JsonValue::Bool, false);
        if (c == 'n') return parseLiteral("null", out, JsonValue::Null, false);
        return parseNumber(out);
    }

    bool parseLiteral(const char* lit, JsonValue& out, JsonValue::Type type, bool bv) {
        size_t n = std::string(lit).size();
        if (s_.compare(pos_, n, lit) != 0) return false;
        pos_ += n;
        out.type = type;
        out.boolValue = bv;
        return true;
    }

    bool parseString(std::string& out) {
        if (pos_ >= s_.size() || s_[pos_] != '"') return false;
        ++pos_;
        out.clear();
        while (pos_ < s_.size()) {
            char c = s_[pos_++];
            if (c == '"') return true;
            if (c == '\\') {
                if (pos_ >= s_.size()) return false;
                char e = s_[pos_++];
                switch (e) {
                    case '"': out += '"'; break;
                    case '\\': out += '\\'; break;
                    case '/': out += '/'; break;
                    case 'b': out += '\b'; break;
                    case 'f': out += '\f'; break;
                    case 'n': out += '\n'; break;
                    case 'r': out += '\r'; break;
                    case 't': out += '\t'; break;
                    case 'u': {
                        if (pos_ + 4 > s_.size()) return false;
                        unsigned int cp = 0;
                        for (int i = 0; i < 4; ++i) {
                            char h = s_[pos_++];
                            cp <<= 4;
                            if (h >= '0' && h <= '9') cp |= (h - '0');
                            else if (h >= 'a' && h <= 'f') cp |= (h - 'a' + 10);
                            else if (h >= 'A' && h <= 'F') cp |= (h - 'A' + 10);
                            else return false;
                        }
                        // 仅处理 BMP（代理对暂不合并，够用）
                        if (cp <= 0x7F) {
                            out += static_cast<char>(cp);
                        } else if (cp <= 0x7FF) {
                            out += static_cast<char>(0xC0 | (cp >> 6));
                            out += static_cast<char>(0x80 | (cp & 0x3F));
                        } else {
                            out += static_cast<char>(0xE0 | (cp >> 12));
                            out += static_cast<char>(0x80 | ((cp >> 6) & 0x3F));
                            out += static_cast<char>(0x80 | (cp & 0x3F));
                        }
                        break;
                    }
                    default: return false;
                }
            } else {
                out += c;
            }
        }
        return false;
    }

    bool parseNumber(JsonValue& out) {
        size_t start = pos_;
        if (pos_ < s_.size() && (s_[pos_] == '-' || s_[pos_] == '+')) ++pos_;
        bool digits = false;
        while (pos_ < s_.size() && std::isdigit(static_cast<unsigned char>(s_[pos_]))) {
            ++pos_;
            digits = true;
        }
        if (pos_ < s_.size() && s_[pos_] == '.') {
            ++pos_;
            while (pos_ < s_.size() && std::isdigit(static_cast<unsigned char>(s_[pos_]))) {
                ++pos_;
                digits = true;
            }
        }
        if (!digits) return false;
        out.type = JsonValue::Number;
        out.numberValue = std::strtod(s_.substr(start, pos_ - start).c_str(), nullptr);
        return true;
    }

    bool parseObject(JsonValue& out) {
        out.type = JsonValue::Object;
        ++pos_;  // {
        skipWs();
        if (pos_ < s_.size() && s_[pos_] == '}') {
            ++pos_;
            return true;
        }
        while (pos_ < s_.size()) {
            skipWs();
            std::string key;
            if (!parseString(key)) return false;
            skipWs();
            if (pos_ >= s_.size() || s_[pos_] != ':') return false;
            ++pos_;
            JsonValue val;
            if (!parseValue(val)) return false;
            out.objectValue[key] = val;
            skipWs();
            if (pos_ < s_.size() && s_[pos_] == ',') {
                ++pos_;
                continue;
            }
            if (pos_ < s_.size() && s_[pos_] == '}') {
                ++pos_;
                return true;
            }
            return false;
        }
        return false;
    }

    bool parseArray(JsonValue& out) {
        out.type = JsonValue::Array;
        ++pos_;  // [
        skipWs();
        if (pos_ < s_.size() && s_[pos_] == ']') {
            ++pos_;
            return true;
        }
        while (pos_ < s_.size()) {
            JsonValue val;
            if (!parseValue(val)) return false;
            out.arrayValue.push_back(val);
            skipWs();
            if (pos_ < s_.size() && s_[pos_] == ',') {
                ++pos_;
                continue;
            }
            if (pos_ < s_.size() && s_[pos_] == ']') {
                ++pos_;
                return true;
            }
            return false;
        }
        return false;
    }
};

}  // namespace

const JsonValue* JsonValue::get(const std::string& key) const {
    if (type != Object) return nullptr;
    auto it = objectValue.find(key);
    return (it != objectValue.end()) ? &it->second : nullptr;
}

std::string JsonValue::asString(const std::string& def) const {
    return (type == String) ? stringValue : def;
}

int JsonValue::asInt(int def) const {
    return (type == Number) ? static_cast<int>(numberValue) : def;
}

float JsonValue::asFloat(float def) const {
    return (type == Number) ? static_cast<float>(numberValue) : def;
}

bool JsonValue::asBool(bool def) const {
    return (type == Bool) ? boolValue : def;
}

bool parseJson(const std::string& text, JsonValue& out) {
    Parser parser(text);
    return parser.parse(out);
}

}  // namespace reader
