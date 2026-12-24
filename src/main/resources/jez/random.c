// The generator of 'jez.random': ChaCha8Rand, as c2sp.org/chacha8rand and Go
// have it. It gives the same numbers on every system.
//
// The key is in the last four numbers of the array. This fills the array with
// 16 blocks of ChaCha with 8 rounds. The last four numbers are the next key, so
// only the 124 before them can be used. Like Go, this assumes that the lowest
// byte of a number comes first in memory.

// The same number of 8 blocks. Clang makes instructions of it that any processor has.
typedef uint32_t Lanes __attribute__((vector_size(32)));

#define ALL(x) ((Lanes){x, x, x, x, x, x, x, x})

// Adds the second row to the first, mixes the result into the third, and turns that by some bits.
#define MIX(a, b, c, turn)                       \
  for (int i = 0; i < 4; i++) a[i] += b[i];      \
  for (int i = 0; i < 4; i++) c[i] ^= a[i];      \
  for (int i = 0; i < 4; i++) c[i] = c[i] << turn | c[i] >> (32 - turn);

#define ROUND(a, b, c, d) MIX(a, b, d, 16) MIX(c, d, b, 12) MIX(a, b, d, 8) MIX(c, d, b, 7)

static inline __attribute__((always_inline)) void turn_row(Lanes *row, int by) {
  Lanes old[4] = {row[0], row[1], row[2], row[3]};
  for (int i = 0; i < 4; i++) row[i] = old[(i + by) % 4];
}

int32_t jez_random_fill(Array *numbers) {
  uint64_t *output = (uint64_t *)(numbers + 1);
  uint32_t key[8];
  memcpy(key, output + 124, sizeof key);
  for (uint32_t first = 0; first < 16; first += 8) {
    Lanes a[4] = {ALL(0x61707865), ALL(0x3320646e), ALL(0x79622d32), ALL(0x6b206574)};
    Lanes b[4], c[4], d[4] = {{first, first + 1, first + 2, first + 3, first + 4, first + 5, first + 6, first + 7}};
    for (int i = 0; i < 4; i++) b[i] = ALL(key[i]), c[i] = ALL(key[i + 4]);
    for (int round = 0; round < 8; round += 2) {
      ROUND(a, b, c, d)
      turn_row(b, 1), turn_row(c, 2), turn_row(d, 3);
      ROUND(a, b, c, d)
      turn_row(b, 3), turn_row(c, 2), turn_row(d, 1);
    }
    for (int i = 0; i < 4; i++) b[i] += ALL(key[i]), c[i] += ALL(key[i + 4]);
    // Four blocks at a time: their first numbers, then their second ones, and so on.
    char *place = (char *)output + first * 64;
    Lanes *rows[4] = {a, b, c, d};
    for (int i = 0; i < 16; i++) {
      memcpy(place + i * 16, &rows[i / 4][i % 4], 16);
      memcpy(place + 256 + i * 16, (char *)&rows[i / 4][i % 4] + 16, 16);
    }
  }
  return 0;
}

// Fills the key with random bits of the system.
int32_t jez_random_key(Array *numbers) {
  if (getentropy((uint64_t *)(numbers + 1) + 124, 32) != 0) {
    fputs("the system has no random numbers\n", stderr);
    exit(1);
  }
  return 0;
}
