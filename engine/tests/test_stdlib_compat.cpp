// Tests for engine/compat/pocketslicer/stdlib_compat.hpp: the helpers must give
// libstdc++'s results on every platform. The reference values below were taken
// from libstdc++ (GCC 13); built against libstdc++, the tests also compare with
// the real distribution and container on random input.
#include "pocketslicer/stdlib_compat.hpp"

#include <catch2/catch_test_macros.hpp>

#include <algorithm>
#include <functional>
#include <numeric>
#include <random>
#include <unordered_map>
#include <vector>

using pocketslicer::compat::libstdcxx_bucket_counts;
using pocketslicer::compat::libstdcxx_iteration_order;
using pocketslicer::compat::uniform_index;

TEST_CASE("shuffle permutes as libstdc++'s std::shuffle does", "[compat]")
{
    std::mt19937_64  rng(27644437); // ShortEdgeCollapse's seed
    std::vector<int> even(10), odd(7);
    std::iota(even.begin(), even.end(), 0);
    std::iota(odd.begin(), odd.end(), 0);
    pocketslicer::compat::shuffle(even.begin(), even.end(), rng);
    pocketslicer::compat::shuffle(odd.begin(), odd.end(), rng);
    CHECK(even == std::vector<int>{0, 9, 1, 4, 6, 2, 7, 3, 8, 5});
    CHECK(odd == std::vector<int>{3, 4, 0, 5, 6, 2, 1});
    CHECK(rng() == 8891978737137317195ull);
    std::vector<int> empty;
    pocketslicer::compat::shuffle(empty.begin(), empty.end(), rng); // no-op
}

TEST_CASE("uniform_index draws what libstdc++'s uniform_int_distribution draws", "[compat]")
{
    std::mt19937_64  rng(42);
    std::vector<int> got;
    for (int i = 0; i < 12; ++i)
        got.push_back(uniform_index(rng, i % 4 == 0 ? 1 : i * 7 + 3));
    CHECK(got == std::vector<int>{0, 6, 12, 3, 0, 3, 25, 19, 0, 25, 0, 41});
    // A one-value range still consumes one draw, as in libstdc++ (libc++ skips it).
    CHECK(rng() == 12641024047231570392ull);
}

TEST_CASE("libstdcxx_iteration_order matches libstdc++'s unordered_map", "[compat]")
{
    std::vector<long>   keys;
    std::vector<size_t> hashes;
    for (long i = 0; i < 40; ++i) {
        keys.push_back(i * i * 37 - 500 + (i % 3) * 13);
        hashes.push_back(std::hash<long>()(keys.back()));
    }
    // 40 keys: two rehashes (13 -> 29 -> 59 buckets) and shared buckets.
    const std::vector<size_t> expected{38, 35, 30, 39, 29, 11, 7,  14, 37, 36, 22, 6,  8,  5,  9,  4,  12, 31, 28, 3,
                                       33, 1,  10, 32, 19, 2,  0,  13, 15, 16, 17, 23, 18, 26, 20, 21, 24, 34, 25, 27};
    CHECK(libstdcxx_iteration_order(hashes) == expected);
    CHECK(libstdcxx_iteration_order({}).empty());
    CHECK(libstdcxx_iteration_order({5}) == std::vector<size_t>{0});
}

#if defined(__GLIBCXX__)
TEST_CASE("bucket table is the one libstdc++ grows through", "[compat]")
{
    // Same rule as libstdcxx_iteration_order: grow when the size would exceed
    // the bucket count. Only libstdc++ has this (internal) policy class.
    std::__detail::_Prime_rehash_policy policy;
    std::vector<size_t>                 real;
    size_t                              bkt = 1;
    // Up to 3.5 billion buckets, beyond what a phone can hold.
    for (size_t n = 0; real.empty() || real.back() < size_t(3000000000u); n = std::max(n + 1, bkt)) {
        const auto grow = policy._M_need_rehash(bkt, n, 1);
        if (grow.first)
            real.push_back(bkt = grow.second);
    }
    CHECK(real == libstdcxx_bucket_counts());
}

TEST_CASE("compat helpers agree with libstdc++ on random input", "[compat]")
{
    std::mt19937_64 gen(5);
    for (int trial = 0; trial < 2000; ++trial) {
        const int                     count = trial % 10 == 0 ? 1 + int(gen() % 3000) : 1 + int(gen() % 40);
        const long                    mod   = trial % 3 == 0 ? 50 : 1000000000;
        std::unordered_map<long, int> map;
        std::vector<long>             keys;
        std::vector<size_t>           hashes;
        for (int i = 0; i < count * 2; ++i) {
            const long key = long(gen() % mod) - mod / 2;
            if (map.emplace(key, i).second) {
                keys.push_back(key);
                hashes.push_back(std::hash<long>()(key));
            }
        }
        std::vector<long> real, emulated;
        for (const auto &kv : map)
            real.push_back(kv.first);
        for (size_t idx : libstdcxx_iteration_order(hashes))
            emulated.push_back(keys[idx]);
        REQUIRE(real == emulated);
    }

    std::mt19937_64 a(7), b(7);
    for (int i = 0; i < 100000; ++i) {
        const int n = 1 + i % 37 + (i % 1000 == 0 ? 1000000 : 0);
        REQUIRE(std::uniform_int_distribution<>(0, n - 1)(a) == uniform_index(b, n));
    }
    CHECK(a() == b());

    for (size_t n : {1, 2, 3, 16, 17, 1001, 100000}) {
        std::vector<size_t> x(n), y(n);
        std::iota(x.begin(), x.end(), 0);
        y = x;
        std::mt19937_64 rx(n), ry(n);
        std::shuffle(x.begin(), x.end(), rx);
        pocketslicer::compat::shuffle(y.begin(), y.end(), ry);
        REQUIRE(x == y);
        REQUIRE(rx() == ry());
    }
}
#endif
