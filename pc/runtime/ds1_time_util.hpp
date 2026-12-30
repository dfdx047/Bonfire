#pragma once

// FILETIME (100 ns desde 1601-01-01 UTC) <-> SYSTEMTIME, sem depender do fuso do aparelho.

#include <cstdint>

namespace ds1::wintime {

struct SystemTime {
    uint16_t year = 0, month = 0, day_of_week = 0, day = 0, hour = 0, minute = 0, second = 0, ms = 0;
};

constexpr uint64_t kTicksPerMs = 10000ull;
constexpr uint64_t kTicksPerDay = 864000000000ull;
constexpr uint64_t kUnixEpoch = 116444736000000000ull; // 1970-01-01 em FILETIME

// Dias desde 1970-01-01 (calendario gregoriano), e a volta.
constexpr int64_t days_from_civil(int64_t y, uint32_t m, uint32_t d) {
    y -= m <= 2;
    const int64_t era = (y >= 0 ? y : y - 399) / 400;
    const uint32_t yoe = static_cast<uint32_t>(y - era * 400);
    const uint32_t doy = (153u * (m > 2 ? m - 3 : m + 9) + 2u) / 5u + d - 1u;
    const uint32_t doe = yoe * 365u + yoe / 4u - yoe / 100u + doy;
    return era * 146097 + static_cast<int64_t>(doe) - 719468;
}

constexpr uint32_t days_in_month(int64_t y, uint32_t m) {
    constexpr uint32_t n[12] = {31, 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31};
    return m == 2 && ((y % 4 == 0 && y % 100 != 0) || y % 400 == 0) ? 29u : n[m - 1];
}

// false acima de 0x7FFF... como no Windows.
constexpr bool to_system(uint64_t ft, SystemTime& st) {
    if (ft >> 63) return false;
    const int64_t days1601 = static_cast<int64_t>(ft / kTicksPerDay);
    const uint64_t rest = (ft % kTicksPerDay) / kTicksPerMs;
    int64_t z = days1601 - 134774 + 719468; // 1601-01-01 fica 134774 dias antes de 1970
    const int64_t era = z / 146097;
    const uint32_t doe = static_cast<uint32_t>(z - era * 146097);
    const uint32_t yoe = (doe - doe / 1460u + doe / 36524u - doe / 146096u) / 365u;
    const uint32_t doy = doe - (365u * yoe + yoe / 4u - yoe / 100u);
    const uint32_t mp = (5u * doy + 2u) / 153u;
    const uint32_t m = mp < 10 ? mp + 3 : mp - 9;
    st.year = static_cast<uint16_t>(static_cast<int64_t>(yoe) + era * 400 + (m <= 2));
    st.month = static_cast<uint16_t>(m);
    st.day = static_cast<uint16_t>(doy - (153u * mp + 2u) / 5u + 1u);
    st.day_of_week = static_cast<uint16_t>((days1601 + 1) % 7); // 1601-01-01 foi segunda-feira
    st.hour = static_cast<uint16_t>(rest / 3600000u);
    st.minute = static_cast<uint16_t>(rest / 60000u % 60u);
    st.second = static_cast<uint16_t>(rest / 1000u % 60u);
    st.ms = static_cast<uint16_t>(rest % 1000u);
    return true;
}

// O Windows ignora o dia da semana e recusa campo fora da faixa.
constexpr bool to_file(const SystemTime& st, uint64_t& ft) {
    if (st.year < 1601 || st.year > 30827 || st.month < 1 || st.month > 12 || st.day < 1 ||
        st.day > days_in_month(st.year, st.month) || st.hour > 23 || st.minute > 59 || st.second > 59 || st.ms > 999)
        return false;
    const int64_t days = days_from_civil(st.year, st.month, st.day) + 134774;
    const uint64_t ms = ((st.hour * 60ull + st.minute) * 60ull + st.second) * 1000ull + st.ms;
    ft = static_cast<uint64_t>(days) * kTicksPerDay + ms * kTicksPerMs;
    return true;
}

constexpr uint64_t from_unix(int64_t sec, int64_t nsec) {
    return static_cast<uint64_t>(sec * 10000000ll + nsec / 100ll) + kUnixEpoch;
}

} // namespace ds1::wintime
