#pragma once

#include <string>
#include <vector>

namespace reader {

// 极简 JSON 构建工具（无第三方依赖），供 C 接口序列化输出。
// 只支持构建，不支持解析；输入字符串自动转义。
class JsonBuilder {
public:
    JsonBuilder();

    JsonBuilder& beginObject();
    JsonBuilder& endObject();
    JsonBuilder& beginArray();
    JsonBuilder& endArray();

    // 在对象中写键值对
    JsonBuilder& key(const std::string& name);
    JsonBuilder& value(const std::string& str);
    JsonBuilder& value(int v);
    JsonBuilder& value(size_t v);
    JsonBuilder& value(float v);
    JsonBuilder& value(bool v);
    JsonBuilder& null();

    // 便捷方法：直接写完整键值对
    JsonBuilder& kv(const std::string& name, const std::string& str);
    JsonBuilder& kv(const std::string& name, const char* str);
    JsonBuilder& kv(const std::string& name, int v);
    JsonBuilder& kv(const std::string& name, size_t v);
    JsonBuilder& kv(const std::string& name, float v);
    JsonBuilder& kv(const std::string& name, bool v);

    std::string str() const;

private:
    void prepareValue();

    std::string out_;
    std::vector<char> stack_;  // '{' 或 '['
    bool expectValue_ = false;
    bool first_ = true;
};

// 字符串转义为 JSON 字符串内容（不含引号）。
std::string jsonEscape(const std::string& s);

}  // namespace reader
