// WebSockets, as in RFC 6455: the frames, and what proves that the other side knows them.

// SHA-1 is broken for signatures, but the handshake asks for it, and it protects nothing there.
static uint32_t roll_left(uint32_t x, int count) { return x << count | x >> (32 - count); }

static void sha1_block(uint32_t *state, const unsigned char *bytes) {
  uint32_t words[80];
  for (int i = 0; i < 16; i++)
    words[i] = (uint32_t)bytes[4 * i] << 24 | (uint32_t)bytes[4 * i + 1] << 16 | (uint32_t)bytes[4 * i + 2] << 8 | bytes[4 * i + 3];
  for (int i = 16; i < 80; i++) words[i] = roll_left(words[i - 3] ^ words[i - 8] ^ words[i - 14] ^ words[i - 16], 1);
  uint32_t a = state[0], b = state[1], c = state[2], d = state[3], e = state[4];
  for (int i = 0; i < 80; i++) {
    uint32_t mixed = i < 20 ? ((b & c) | (~b & d)) + 0x5a827999 : i < 40 ? (b ^ c ^ d) + 0x6ed9eba1 : i < 60 ? ((b & c) | (b & d) | (c & d)) + 0x8f1bbcdc : (b ^ c ^ d) + 0xca62c1d6;
    uint32_t next = roll_left(a, 5) + mixed + e + words[i];
    e = d;
    d = c;
    c = roll_left(b, 30);
    b = a;
    a = next;
  }
  state[0] += a;
  state[1] += b;
  state[2] += c;
  state[3] += d;
  state[4] += e;
}

// Writes the 20 bytes that answer a key of 24 characters.
void jez_socket_accept(const Text *key, Array *result) {
  unsigned char blocks[128] = {0};
  memcpy(blocks, key->bytes, 24);
  memcpy(blocks + 24, "258EAFA5-E914-47DA-95CA-C5AB0DC85B11", 36);
  blocks[60] = 0x80;
  blocks[126] = 480 >> 8;
  blocks[127] = 480 & 0xff;
  uint32_t state[5] = {0x67452301, 0xefcdab89, 0x98badcfe, 0x10325476, 0xc3d2e1f0};
  sha1_block(state, blocks);
  sha1_block(state, blocks + 64);
  for (int i = 0; i < 20; i++) BYTES(result)[i] = (unsigned char)(state[i / 4] >> (24 - 8 * (i % 4)));
}

// Bytes that nobody can guess.
void jez_socket_random(Array *result, int32_t count) {
  if (getentropy(BYTES(result), (size_t)count) != 0) {
    static const char message[] = "the system has no random numbers";
    jez_stop(message, sizeof message - 1);
  }
}

// The start of a frame: its kind, whether it is the last of its message, the size of
// its content, and the mask. Returns how many bytes that takes, 0 if some are still
// missing, or a negative code for closing the connection. `from_client` frames need a mask.
int32_t jez_socket_head(const Array *array, int32_t at, int32_t end, bool from_client, Array *result) {
  const unsigned char *bytes = BYTES(array) + at;
  int64_t *numbers = (int64_t *)(result + 1);
  int32_t there = end - at;
  if (there >= 1) {
    int kind = bytes[0] & 15;
    // Nobody has agreed on the three bits in between.
    if ((bytes[0] & 0x70) != 0 || !(kind <= 2 || (kind >= 8 && kind <= 10))) return -1002;
    if (kind >= 8 && (bytes[0] & 0x80) == 0) return -1002;
  }
  if (there < 2) return 0;
  if (((bytes[1] & 0x80) != 0) != from_client) return -1002;
  int short_size = bytes[1] & 0x7f;
  if ((bytes[0] & 8) != 0 && short_size > 125) return -1002;
  int more = short_size == 126 ? 2 : short_size == 127 ? 8 : 0;
  int32_t all = 2 + more + (from_client ? 4 : 0);
  if (there < all) return 0;
  uint64_t size = more == 0 ? (uint64_t)short_size : 0;
  for (int i = 0; i < more; i++) size = size << 8 | bytes[2 + i];
  // Each size has only one right form.
  if ((more == 2 && size < 126) || (more == 8 && (size < 65536 || size >> 63 != 0))) return -1002;
  uint32_t mask = 0;
  if (from_client) memcpy(&mask, bytes + 2 + more, 4);
  numbers[0] = bytes[0] & 15;
  numbers[1] = bytes[0] >> 7;
  numbers[2] = (int64_t)size;
  numbers[3] = (int64_t)mask;
  return all;
}

// `done` is how much of the content came before this.
static void mask_bytes(unsigned char *to, const unsigned char *from, int64_t size, uint32_t mask, int64_t done) {
  unsigned char turned[8];
  for (int i = 0; i < 8; i++) turned[i] = ((const unsigned char *)&mask)[(done + i) & 3];
  uint64_t wide;
  memcpy(&wide, turned, 8);
  int64_t i = 0;
  for (; i + 8 <= size; i += 8) {
    uint64_t word;
    memcpy(&word, from + i, 8);
    word ^= wide;
    memcpy(to + i, &word, 8);
  }
  for (; i < size; i++) to[i] = from[i] ^ turned[i & 7];
}

// Copies a part of a frame's content without its mask.
void jez_socket_take(const Array *from, int32_t start, int32_t end, Array *to, int32_t at, int64_t mask, int64_t done) {
  mask_bytes(BYTES(to) + at, BYTES(from) + start, end - start, (uint32_t)mask, done);
}

// How many bytes a whole frame takes.
int32_t jez_socket_size(int32_t size, bool is_masked) {
  int64_t all = (int64_t)size + (size < 126 ? 2 : size < 65536 ? 4 : 10) + (is_masked ? 4 : 0);
  if (all > INT32_MAX) {
    static const char message[] = "a message for a WebSocket is too large";
    jez_stop(message, sizeof message - 1);
  }
  return (int32_t)all;
}

void jez_socket_frame(Array *result, int32_t kind, const Array *content, int32_t size, bool is_masked) {
  unsigned char *bytes = BYTES(result);
  int more = size < 126 ? 0 : size < 65536 ? 2 : 8;
  bytes[0] = (unsigned char)(0x80 | kind);
  bytes[1] = (unsigned char)((is_masked ? 0x80 : 0) | (more == 0 ? size : more == 2 ? 126 : 127));
  for (int i = 0; i < more; i++) bytes[2 + i] = (unsigned char)((uint64_t)size >> (8 * (more - 1 - i)));
  bytes += 2 + more;
  if (!is_masked) {
    if (size > 0) memcpy(bytes, BYTES(content), (size_t)size);
    return;
  }
  uint32_t mask;
  if (getentropy(&mask, 4) != 0) {
    static const char message[] = "the system has no random numbers";
    jez_stop(message, sizeof message - 1);
  }
  memcpy(bytes, &mask, 4);
  mask_bytes(bytes + 4, BYTES(content), size, mask, 0);
}
