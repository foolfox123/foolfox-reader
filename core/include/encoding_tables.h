#pragma once

#include <cstddef>
#include <cstdint>

namespace reader {

// GBK: index = (lead - 0x81) * 256 + trail
extern const uint16_t kGbkTable[];
extern const size_t kGbkTableSize;
constexpr uint8_t kGbkLeadMin = 0x81;
constexpr uint8_t kGbkLeadMax = 0xFE;

// BIG5: index = (lead - 0xA1) * 256 + trail
extern const uint16_t kBig5Table[];
extern const size_t kBig5TableSize;
constexpr uint8_t kBig5LeadMin = 0xA1;
constexpr uint8_t kBig5LeadMax = 0xF9;

}  // namespace reader
