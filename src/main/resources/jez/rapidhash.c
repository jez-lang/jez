/*
 * A shorter version of rapidhash V3 ("nano"), https://github.com/Nicoshev/rapidhash,
 * which gives the same results.
 *
 * Based on 'wyhash', by Wang Yi <godspeed_china@yeah.net>
 * 
 * Copyright (C) 2025 Nicolas De Carli
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */

#include <stdint.h>
#include <string.h>

static const uint64_t hash_secret[4] = {0x2d358dccaa6c78a5u, 0x8bb84b93962eacc9u, 0x4b33a62ed433d4a3u, 0xaaaaaaaaaaaaaaaau};

static inline uint64_t read_8(const char *bytes) {
  uint64_t value;
  memcpy(&value, bytes, 8);
  return value;
}

static inline uint32_t read_4(const char *bytes) {
  uint32_t value;
  memcpy(&value, bytes, 4);
  return value;
}

// Every bit of the result depends on all bits of both numbers.
static inline uint64_t mixed(uint64_t a, uint64_t b) {
  unsigned __int128 product = (unsigned __int128)a * b;
  return (uint64_t)product ^ (uint64_t)(product >> 64);
}

static inline uint64_t hash_bytes(const char *bytes, uint64_t length, uint64_t seed) {
  uint64_t a = 0, b = 0;
  uint64_t left = length;
  seed ^= mixed(seed ^ hash_secret[2], hash_secret[1]);
  // The parts can overlap, which is faster than reading the last bytes one by one.
  if (length > 16) {
    if (left > 48) {
      uint64_t second = seed, third = seed;
      do {
        seed = mixed(read_8(bytes) ^ hash_secret[0], read_8(bytes + 8) ^ seed);
        second = mixed(read_8(bytes + 16) ^ hash_secret[1], read_8(bytes + 24) ^ second);
        third = mixed(read_8(bytes + 32) ^ hash_secret[2], read_8(bytes + 40) ^ third);
        bytes += 48;
        left -= 48;
      } while (left > 48);
      seed ^= second ^ third;
    }
    if (left > 16) seed = mixed(read_8(bytes) ^ hash_secret[2], read_8(bytes + 8) ^ seed);
    if (left > 32) seed = mixed(read_8(bytes + 16) ^ hash_secret[2], read_8(bytes + 24) ^ seed);
    a = read_8(bytes + left - 16) ^ left;
    b = read_8(bytes + left - 8);
  } else if (length >= 8) {
    seed ^= length;
    a = read_8(bytes);
    b = read_8(bytes + length - 8);
  } else if (length >= 4) {
    seed ^= length;
    a = read_4(bytes);
    b = read_4(bytes + length - 4);
  } else if (length > 0) {
    a = (uint64_t)(unsigned char)bytes[0] << 45 | (unsigned char)bytes[length - 1];
    b = (unsigned char)bytes[length >> 1];
  }
  unsigned __int128 product = (unsigned __int128)(a ^ hash_secret[1]) * (b ^ seed);
  return mixed((uint64_t)product ^ hash_secret[3], (uint64_t)(product >> 64) ^ hash_secret[1] ^ left);
}
