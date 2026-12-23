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
              std::vector<ManifestItem>& manifest) {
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
    for (pugi::xml_node itemref = spineNode.child("itemref"); itemref;
         itemref = itemref.next_sibling("itemref")) {
        const char* idref = itemref.attribute("idref").value();
        if (idref[0] != '\0') {
            spineIdRefs.push_back(idref);
        }
    }
    return true;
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
