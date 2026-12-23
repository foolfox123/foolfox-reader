// ============================================================
// json_builder.cpp —— 极简 JSON 序列化工具
// ============================================================

#include "json_builder.h"

#include <cstdio>
#include <sstream>

namespace reader {

std::string jsonEscape(const std::string& s) {
    std::string out;
    out.reserve(s.size() + 8);
    for (unsigned char c : s) {
        switch (c) {
            case '"': out += "\\\""; break;
            case '\\': out += "\\\\"; break;
            case '\b': out += "\\b"; break;
            case '\f': out += "\\f"; break;
            case '\n': out += "\\n"; break;
            case '\r': out += "\\r"; break;
            case '\t': out += "\\t"; break;
            default:
                if (c < 0x20) {
                    char buf[8];
                    std::snprintf(buf, sizeof(buf), "\\u%04x", c);
                    out += buf;
                } else {
                    out.push_back(static_cast<char>(c));
                }
        }
    }
    return out;
}

JsonBuilder::JsonBuilder() {
    out_.reserve(256);
}

void JsonBuilder::prepareValue() {
    if (!stack_.empty() && stack_.back() == '{' && expectValue_) {
        // 值已在 key() 时写入冒号，无需额外处理
        expectValue_ = false;
    } else if (!stack_.empty() && !first_) {
        out_ += ',';
    }
    first_ = false;
}

JsonBuilder& JsonBuilder::beginObject() {
    prepareValue();
    out_ += '{';
    stack_.push_back('{');
    first_ = true;
    return *this;
}

JsonBuilder& JsonBuilder::endObject() {
    out_ += '}';
    if (!stack_.empty()) stack_.pop_back();
    first_ = false;
    return *this;
}

JsonBuilder& JsonBuilder::beginArray() {
    prepareValue();
    out_ += '[';
    stack_.push_back('[');
    first_ = true;
    return *this;
}

JsonBuilder& JsonBuilder::endArray() {
    out_ += ']';
    if (!stack_.empty()) stack_.pop_back();
    first_ = false;
    return *this;
}

JsonBuilder& JsonBuilder::key(const std::string& name) {
    if (!first_) out_ += ',';
    out_ += '"';
    out_ += jsonEscape(name);
    out_ += "\":";
    first_ = false;
    expectValue_ = true;
    return *this;
}

JsonBuilder& JsonBuilder::value(const std::string& str) {
    if (!expectValue_) prepareValue();
    out_ += '"';
    out_ += jsonEscape(str);
    out_ += '"';
    expectValue_ = false;
    return *this;
}

JsonBuilder& JsonBuilder::value(int v) {
    if (!expectValue_) prepareValue();
    out_ += std::to_string(v);
    expectValue_ = false;
    return *this;
}

JsonBuilder& JsonBuilder::value(size_t v) {
    if (!expectValue_) prepareValue();
    out_ += std::to_string(v);
    expectValue_ = false;
    return *this;
}

JsonBuilder& JsonBuilder::value(float v) {
    if (!expectValue_) prepareValue();
    std::ostringstream oss;
    oss << v;
    out_ += oss.str();
    expectValue_ = false;
    return *this;
}

JsonBuilder& JsonBuilder::value(bool v) {
    if (!expectValue_) prepareValue();
    out_ += (v ? "true" : "false");
    expectValue_ = false;
    return *this;
}

JsonBuilder& JsonBuilder::null() {
    if (!expectValue_) prepareValue();
    out_ += "null";
    expectValue_ = false;
    return *this;
}

JsonBuilder& JsonBuilder::kv(const std::string& name, const std::string& str) {
    return key(name).value(str);
}

JsonBuilder& JsonBuilder::kv(const std::string& name, const char* str) {
    return key(name).value(std::string(str != nullptr ? str : ""));
}

JsonBuilder& JsonBuilder::kv(const std::string& name, int v) {
    return key(name).value(v);
}

JsonBuilder& JsonBuilder::kv(const std::string& name, size_t v) {
    return key(name).value(v);
}

JsonBuilder& JsonBuilder::kv(const std::string& name, float v) {
    return key(name).value(v);
}

JsonBuilder& JsonBuilder::kv(const std::string& name, bool v) {
    return key(name).value(v);
}

std::string JsonBuilder::str() const {
    return out_;
}

}  // namespace reader
