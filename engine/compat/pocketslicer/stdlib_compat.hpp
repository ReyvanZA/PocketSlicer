// Standard-library behaviour that libslic3r's output depends on, written out so
// every build (Android's libc++, Linux's libstdc++, desktop OrcaSlicer's MSVC)
// slices the same G-code. Used by the patches in engine/patches/.
//
// Both helpers reproduce what libstdc++ does. The desktop G-code (MSVC) matches
// libstdc++ builds on every golden model, and the engine tests check these
// helpers against the real libstdc++ containers and distributions.
#pragma once

#include <cstddef>
#include <cstdint>
#include <random>
#include <stdexcept>
#include <vector>

namespace pocketslicer::compat {

// A value in [0, range) drawn as libstdc++'s uniform_int_distribution draws it
// from a 64-bit engine (Lemire's method). range must be at least 1.
inline uint64_t uniform_below(std::mt19937_64 &rng, uint64_t range)
{
    static_assert(std::mt19937_64::min() == 0 && std::mt19937_64::max() == UINT64_MAX, "64-bit engine expected");
    unsigned __int128 prod = (unsigned __int128) rng() * range;
    uint64_t          low  = uint64_t(prod);
    if (low < range) {
        const uint64_t threshold = (0 - range) % range;
        while (low < threshold) {
            prod = (unsigned __int128) rng() * range;
            low  = uint64_t(prod);
        }
    }
    return uint64_t(prod >> 64);
}

// std::uniform_int_distribution<int>(0, count - 1)(rng) as libstdc++ computes it.
// The distribution's algorithm is implementation-defined: libc++ returns other
// values for the same seed and does not call the engine at all when count is 1.
// count must be at least 1.
inline int uniform_index(std::mt19937_64 &rng, int count) { return int(uniform_below(rng, uint64_t(count))); }

// std::shuffle(first, last, rng) as libstdc++ does it: for ranges small enough it
// draws the swap positions of two elements with one random number. Other
// libraries shuffle differently from the same seed.
template<typename RandomIt> void shuffle(RandomIt first, RandomIt last, std::mt19937_64 &rng)
{
    using std::swap;
    if (first == last)
        return;
    const uint64_t n = uint64_t(last - first);
    RandomIt       i = first + 1;
    if (UINT64_MAX / n >= n) {
        if (n % 2 == 0) {
            swap(*i, *(first + uniform_below(rng, 2)));
            ++i;
        }
        while (i != last) {
            const uint64_t b0 = uint64_t(i - first) + 1, b1 = b0 + 1;
            const uint64_t x  = uniform_below(rng, b0 * b1);
            swap(*i, *(first + x / b1));
            ++i;
            swap(*i, *(first + x % b1));
            ++i;
        }
        return;
    }
    for (; i != last; ++i)
        swap(*i, *(first + uniform_below(rng, uint64_t(i - first) + 1)));
}

// Bucket counts libstdc++'s unordered containers grow through when keys are
// inserted one at a time: 13 buckets from the first key, then the next count once
// the size would exceed the current one (std::__detail::_Prime_rehash_policy,
// maximum load factor 1). The last entry holds more keys than a phone has memory.
inline const std::vector<size_t> &libstdcxx_bucket_counts()
{
    static const std::vector<size_t> counts{
        13,       29,       59,        127,       257,       541,       1109,       2357,       5087,
        10273,    20753,    42043,     85229,     172933,    351061,    712697,     1447153,    2938679,
        5967347,  12117689, 24607243,  49969847,  101473717, 206062531, 418451333,  849749479,  1725587117,
        size_t(3504151727u)};
    return counts;
}

// The order in which a libstdc++ std::unordered_map or unordered_set iterates
// distinct keys whose hash codes are `hashes`, listed in the order the keys were
// first inserted (no erasures). Returns indices into `hashes`. Iteration order of
// unordered containers is unspecified, and libc++ and libstdc++ differ.
inline std::vector<size_t> libstdcxx_iteration_order(const std::vector<size_t> &hashes)
{
    // A singly linked list of nodes with, per bucket, the node before the
    // bucket's first node (BEFORE_BEGIN for the list head), as in hashtable.h.
    constexpr size_t NONE = SIZE_MAX, BEFORE_BEGIN = SIZE_MAX - 1;
    std::vector<size_t> next(hashes.size(), NONE);
    std::vector<size_t> buckets;
    size_t              first = NONE; // before_begin._M_nxt
    size_t              count_idx = 0;
    const auto         &counts    = libstdcxx_bucket_counts();

    auto rehash = [&](size_t n) {
        std::vector<size_t> nb(n, NONE);
        size_t              p = first, bbegin_bkt = 0;
        first = NONE;
        while (p != NONE) {
            const size_t nxt = next[p], bkt = hashes[p] % n;
            if (nb[bkt] == NONE) {
                next[p] = first;
                first   = p;
                nb[bkt] = BEFORE_BEGIN;
                if (next[p] != NONE)
                    nb[bbegin_bkt] = p;
                bbegin_bkt = bkt;
            } else {
                const size_t before = nb[bkt];
                next[p]             = before == BEFORE_BEGIN ? first : next[before];
                (before == BEFORE_BEGIN ? first : next[before]) = p;
            }
            p = nxt;
        }
        buckets.swap(nb);
    };

    for (size_t i = 0; i < hashes.size(); ++i) {
        // Grow before inserting key i when the size would exceed the bucket count.
        if (buckets.empty() || i + 1 > buckets.size()) {
            if (!buckets.empty() && ++count_idx == counts.size())
                throw std::length_error("libstdcxx_iteration_order: more keys than the bucket table covers");
            rehash(counts[count_idx]);
        }
        const size_t bkt = hashes[i] % buckets.size();
        if (buckets[bkt] != NONE) {
            const size_t before = buckets[bkt];
            next[i]             = before == BEFORE_BEGIN ? first : next[before];
            (before == BEFORE_BEGIN ? first : next[before]) = i;
        } else {
            next[i] = first;
            first   = i;
            if (next[i] != NONE)
                buckets[hashes[next[i]] % buckets.size()] = i;
            buckets[bkt] = BEFORE_BEGIN;
        }
    }

    std::vector<size_t> order;
    order.reserve(hashes.size());
    for (size_t p = first; p != NONE; p = next[p])
        order.push_back(p);
    return order;
}

} // namespace pocketslicer::compat
