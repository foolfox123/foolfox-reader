// ============================================================
// xml_util.cpp —— XML/OPF 解析（pugixml）
// ============================================================

#include "xml_util.h"

#include "pugixml.hpp"

#include <cctype>
#include <cstdlib>

namespace reader {

namespace {

// 去掉路径前的 "./" 等前缀，规范化为 ZIP 内路径。
std::string normalizeHref(const std::string& baseDir, const std::string& href) {
    std::string h = href;
    const size_t hash = h.find('#');
    if (hash != std::string::npos) {
        h.resize(hash);
    }
    while (!h.empty() && h[0] == '/') {
        h.erase(h.begin());
    }
    while (h.size() >= 2 && h[0] == '.' && h[1] == '/') {
        h.erase(0, 2);
    }
    if (baseDir.empty()) {
        return h;
    }
    return baseDir + "/" + h;
}

std::string baseDirOf(const std::string& path) {
    const size_t slash = path.find_last_of('/');
    return (slash == std::string::npos) ? std::string() : path.substr(0, slash);
}

// 去掉 href 的 #锚点、./ 前缀与查询串，并解码 %XX。
std::string cleanHref(const std::string& raw) {
    std::string h = raw;
    const size_t hash = h.find('#');
    if (hash != std::string::npos) h.resize(hash);
    const size_t q = h.find('?');
    if (q != std::string::npos) h.resize(q);
    std::string dec;
    dec.reserve(h.size());
    for (size_t i = 0; i < h.size(); ++i) {
        if (h[i] == '%' && i + 2 < h.size() &&
            std::isxdigit(static_cast<unsigned char>(h[i + 1])) &&
            std::isxdigit(static_cast<unsigned char>(h[i + 2]))) {
            const auto hexVal = [](char c) -> int {
                return (c >= '0' && c <= '9') ? c - '0'
                     : (c >= 'a' && c <= 'f') ? c - 'a' + 10
                     : c - 'A' + 10;
            };
            dec.push_back(static_cast<char>(hexVal(h[i + 1]) * 16 + hexVal(h[i + 2])));
            i += 2;
        } else {
            dec.push_back(h[i]);
        }
    }
    while (!dec.empty() && dec[0] == '/') dec.erase(dec.begin());
    while (dec.size() >= 2 && dec[0] == '.' && dec[1] == '/') dec.erase(0, 2);
    return dec;
}

bool isSpaceByte(char c) {
    return c == ' ' || c == '\t' || c == '\r' || c == '\n';
}

// 全角空格 U+3000 的 UTF-8 三字节：E3 80 80。
bool isFullWidthSpaceAt(const std::string& s, size_t i) {
    return i + 2 < s.size() &&
           static_cast<unsigned char>(s[i]) == 0xE3 &&
           static_cast<unsigned char>(s[i + 1]) == 0x80 &&
           static_cast<unsigned char>(s[i + 2]) == 0x80;
}

// 解码实体、压缩连续空白（含全角空格）、去首尾空白。
std::string cleanTitleText(const std::string& raw) {
    const std::string decoded = decodeHtmlEntities(raw);
    std::string out;
    out.reserve(decoded.size());
    bool pendingSpace = false;
    for (size_t i = 0; i < decoded.size();) {
        if (isSpaceByte(decoded[i])) {
            pendingSpace = true;
            ++i;
        } else if (isFullWidthSpaceAt(decoded, i)) {
            pendingSpace = true;
            i += 3;
        } else {
            if (pendingSpace && !out.empty()) out.push_back(' ');
            pendingSpace = false;
            out.push_back(decoded[i++]);
        }
    }
    while (!out.empty() && out.back() == ' ') out.pop_back();
    return out;
}

// 收集节点下所有文本（含CDATA），不做空白压缩。
void collectNodeText(pugi::xml_node node, std::string& out) {
    for (pugi::xml_node child = node.first_child(); child; child = child.next_sibling()) {
        if (child.type() == pugi::node_element) {
            if (std::string(child.name()) == "script" || std::string(child.name()) == "style") continue;
            collectNodeText(child, out);
        } else if (child.type() == pugi::node_pcdata || child.type() == pugi::node_cdata) {
            out += child.value();
        }
    }
}

}  // namespace

std::string decodeHtmlEntities(const std::string& text) {
    std::string out;
    out.reserve(text.size());
    size_t i = 0;
    while (i < text.size()) {
        if (text[i] != '&') {
            out.push_back(text[i++]);
            continue;
        }
        const size_t semi = text.find(';', i + 1);
        if (semi == std::string::npos || semi - i > 12) {
            out.push_back(text[i++]);
            continue;
        }
        const std::string ent = text.substr(i + 1, semi - i - 1);
        if (ent == "amp") {
            out.push_back('&');
        } else if (ent == "lt") {
            out.push_back('<');
        } else if (ent == "gt") {
            out.push_back('>');
        } else if (ent == "quot") {
            out.push_back('"');
        } else if (ent == "apos") {
            out.push_back('\'');
        } else if (ent == "nbsp") {
            out.push_back(' ');
        } else if (!ent.empty() && ent[0] == '#') {
            unsigned long cp = 0;
            try {
                if (ent.size() > 1 && (ent[1] == 'x' || ent[1] == 'X')) {
                    cp = std::strtoul(ent.c_str() + 2, nullptr, 16);
                } else {
                    cp = std::strtoul(ent.c_str() + 1, nullptr, 10);
                }
            } catch (...) {
                cp = 0;
            }
            // 将码点编码为 UTF-8
            if (cp <= 0x7F) {
                out.push_back(static_cast<char>(cp));
            } else if (cp <= 0x7FF) {
                out.push_back(static_cast<char>(0xC0 | (cp >> 6)));
                out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
            } else if (cp <= 0xFFFF) {
                out.push_back(static_cast<char>(0xE0 | (cp >> 12)));
                out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F)));
                out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
            } else if (cp <= 0x10FFFF) {
                out.push_back(static_cast<char>(0xF0 | (cp >> 18)));
                out.push_back(static_cast<char>(0x80 | ((cp >> 12) & 0x3F)));
                out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F)));
                out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
            }
        } else {
            // 未知实体：原样保留
            out.append(text, i, semi - i + 1);
        }
        i = semi + 1;
    }
    return out;
}

bool parseContainerOpfPath(const uint8_t* data, size_t len, std::string& out) {
    pugi::xml_document doc;
    if (!doc.load_buffer(data, len)) {
        return false;
    }
    pugi::xml_node root = doc.child("container");
    if (!root) {
        return false;
    }
    pugi::xml_node rootfile = root.child("rootfiles").child("rootfile");
    if (!rootfile) {
        return false;
    }
    const char* path = rootfile.attribute("full-path").value();
    if (path[0] == '\0') {
        return false;
    }
    out = path;
    return true;
}

bool parseOpf(const uint8_t* data, size_t len,
              std::vector<std::string>& spineIdRefs,
              std::vector<ManifestItem>& manifest,
              std::string* tocIdOut) {
    pugi::xml_document doc;
    if (!doc.load_buffer(data, len)) {
        return false;
    }
    pugi::xml_node pkg = doc.child("package");
    if (!pkg) {
        return false;
    }

    pugi::xml_node manifestNode = pkg.child("manifest");
    for (pugi::xml_node item = manifestNode.child("item"); item; item = item.next_sibling("item")) {
        ManifestItem mi;
        mi.id = item.attribute("id").value();
        mi.href = item.attribute("href").value();
        mi.mediaType = item.attribute("media-type").value();
        if (!mi.id.empty()) {
            manifest.push_back(mi);
        }
    }

    pugi::xml_node spineNode = pkg.child("spine");
    if (tocIdOut != nullptr) {
        *tocIdOut = spineNode.attribute("toc").value();
    }
    for (pugi::xml_node itemref = spineNode.child("itemref"); itemref;
         itemref = itemref.next_sibling("itemref")) {
        const char* idref = itemref.attribute("idref").value();
        if (idref[0] != '\0') {
            spineIdRefs.push_back(idref);
        }
    }
    return true;
}

std::vector<NcxNavPoint> parseNcxNavPoints(const uint8_t* data, size_t len) {
    pugi::xml_document doc;
    if (!doc.load_buffer(data, len)) {
        return {};
    }
    std::vector<NcxNavPoint> points;
    pugi::xpath_node_set nodes = doc.select_nodes("//navPoint");
    for (const pugi::xpath_node& xn : nodes) {
        pugi::xml_node np = xn.node();
        const std::string src = cleanHref(np.child("content").attribute("src").value());
        std::string label;
        collectNodeText(np.child("navLabel"), label);
        const std::string title = cleanTitleText(label);
        if (!src.empty() || !title.empty()) {
            points.push_back({src, title});
        }
    }
    return points;
}

// 按文档顺序找首个 h1~h6（跳过 head/script/style）。
bool findFirstHeading(pugi::xml_node node, std::string& out) {
    for (pugi::xml_node child = node.first_child(); child; child = child.next_sibling()) {
        if (child.type() != pugi::node_element) continue;
        const std::string name = child.name();
        if (name == "script" || name == "style" || name == "head") continue;
        if (name.size() == 2 && name[0] == 'h' && name[1] >= '1' && name[1] <= '6') {
            collectNodeText(child, out);
            return true;
        }
        if (findFirstHeading(child, out)) return true;
    }
    return false;
}

std::string extractXhtmlTitle(const uint8_t* data, size_t len) {
    pugi::xml_document doc;
    if (!doc.load_buffer(data, len, pugi::parse_default | pugi::parse_ws_pcdata)) {
        return {};
    }
    std::string raw;
    pugi::xml_node body = doc.select_node("//body").node();
    if (body) {
        findFirstHeading(body, raw);
    }
    if (raw.empty()) {
        pugi::xml_node titleNode = doc.select_node("//title").node();
        if (titleNode) collectNodeText(titleNode, raw);
    }
    return cleanTitleText(raw);
}

void parseOpfMetadata(const uint8_t* data, size_t len, std::string& title, std::string& author) {
    pugi::xml_document doc;
    if (!doc.load_buffer(data, len)) {
        return;
    }
    pugi::xml_node pkg = doc.child("package");
    if (!pkg) {
        return;
    }
    pugi::xml_node meta = pkg.child("metadata");
    if (meta.child("dc:title")) {
        title = decodeHtmlEntities(meta.child("dc:title").text().get());
    }
    if (meta.child("dc:creator")) {
        author = decodeHtmlEntities(meta.child("dc:creator").text().get());
    }
}

std::string extractXhtmlText(const uint8_t* data, size_t len) {
    pugi::xml_document doc;
    if (!doc.load_buffer(data, len, pugi::parse_default | pugi::parse_ws_pcdata)) {
        return {};
    }

    std::string out;
    // 简单遍历：遇到块级元素插入换行，收集文本节点。
    struct Collector {
        std::string& out;
        void walk(pugi::xml_node node) {
            for (pugi::xml_node child = node.first_child(); child; child = child.next_sibling()) {
                if (child.type() == pugi::node_element) {
                    const std::string name = child.name();
                    if (name == "script" || name == "style" || name == "head") {
                        continue;
                    }
                    if (name == "p" || name == "div" || name == "br" || name == "h1" ||
                        name == "h2" || name == "h3" || name == "h4" || name == "li") {
                        if (!out.empty() && out.back() != '\n') {
                            out.push_back('\n');
                        }
                    }
                    walk(child);
                } else if (child.type() == pugi::node_pcdata || child.type() == pugi::node_cdata) {
                    out += decodeHtmlEntities(child.value());
                }
            }
        }
    };

    Collector collector{out};
    pugi::xml_node body = doc.select_node("//body").node();
    if (body) {
        collector.walk(body);
    } else {
        collector.walk(doc);
    }
    return out;
}

}  // namespace reader
