#include "jez.h"
#include <dlfcn.h>

// The part of zlib's interface that this package uses. It never changes there, so the headers of zlib aren't needed.
typedef struct {
  const unsigned char *next_in;
  unsigned avail_in;
  unsigned long total_in;
  unsigned char *next_out;
  unsigned avail_out;
  unsigned long total_out;
  const char *msg;
  void *state, *(*zalloc)(void *, unsigned, unsigned);
  void (*zfree)(void *, void *);
  void *opaque;
  int data_type;
  unsigned long adler, reserved;
} z_stream;
typedef z_stream *z_streamp;
enum { Z_DEFAULT_STRATEGY = 0, Z_STREAM_END = 1, Z_FINISH = 4, Z_DEFLATED = 8 };
#define ZLIB_VERSION "1" // It compares only the first digit.

static void *libs[6];
static pthread_once_t once = PTHREAD_ONCE_INIT;

static void load_codecs(void) {
  const char *names[] = {"zstd", "z", "brotlienc", "snappy", "lz4", "brotlidec"};
  for (int i = 0; i < 6; ++i) {
    char path[128];
#ifdef __APPLE__
    snprintf(path, sizeof path, "lib%s.dylib", names[i]);
    libs[i] = dlopen(path, RTLD_LOCAL | RTLD_NOW);
    if (!libs[i]) {
      snprintf(path, sizeof path, "/opt/homebrew/lib/lib%s.dylib", names[i]);
      libs[i] = dlopen(path, RTLD_LOCAL | RTLD_NOW);
    }
#else
    snprintf(path, sizeof path, "lib%s.so.1", names[i]);
    libs[i] = dlopen(path, RTLD_LOCAL | RTLD_NOW);
#endif
  }
}

// -1 asks for more room, -2 rejects the data, -3 means a missing library.
#define LOAD(name, type, args) type (*name) args = dlsym(lib, #name); if (!name) return -3
static int gzip_block(void *lib, bool encode, unsigned char *src, int n, unsigned char *dst, int cap) {
  z_stream s = {0};
  s.next_in = src;
  s.avail_in = n;
  unsigned char dummy;
  s.next_out = cap ? dst : &dummy;
  s.avail_out = cap ? cap : 1;
  int status;
  if (encode) {
    LOAD(deflateInit2_, int, (z_streamp,int,int,int,int,int,const char *,int));
    LOAD(deflate, int, (z_streamp,int));
    LOAD(deflateEnd, int, (z_streamp));
    if (deflateInit2_(&s, 6, Z_DEFLATED, 31, 8, Z_DEFAULT_STRATEGY, ZLIB_VERSION, sizeof s)) return -2;
    status = deflate(&s, Z_FINISH);
    deflateEnd(&s);
  } else {
    LOAD(inflateInit2_, int, (z_streamp,int,const char *,int));
    LOAD(inflate, int, (z_streamp,int));
    LOAD(inflateEnd, int, (z_streamp));
    if (inflateInit2_(&s, 31, ZLIB_VERSION, sizeof s)) return -2;
    status = inflate(&s, Z_FINISH);
    inflateEnd(&s);
  }
  if (s.total_out > (size_t)cap || (status != Z_STREAM_END && !s.avail_out)) return -1;
  return status == Z_STREAM_END && !s.avail_in ? (int)s.total_out : -2;
}

int32_t jez_compression_block(int32_t kind, bool encode, const Array *input, Array *output) {
  pthread_once(&once, load_codecs);
  void *lib = libs[kind == 2 && !encode ? 5 : kind];
  if (!lib) return -3;
  void *src = BYTES(input), *dst = BYTES(output);
  int n = input->length, cap = output->length;
  size_t size = cap;
  if (kind == 0) {
    LOAD(ZSTD_compress, size_t, (void *,size_t,const void *,size_t,int));
    LOAD(ZSTD_decompress, size_t, (void *,size_t,const void *,size_t));
    LOAD(ZSTD_isError, unsigned, (size_t));
    LOAD(ZSTD_getErrorCode, int, (size_t));
    size = encode ? ZSTD_compress(dst, cap, src, n, 3) : ZSTD_decompress(dst, cap, src, n);
    if (!ZSTD_isError(size)) return (int)size;
    return ZSTD_getErrorCode(size) == 70 ? -1 : -2; // ZSTD_error_dstSize_tooSmall
  }
  if (kind == 1) return gzip_block(lib, encode, src, n, dst, cap);
  if (kind == 2) {
    if (encode) {
      LOAD(BrotliEncoderCompress, int, (int,int,int,size_t,const void *,size_t *,void *));
      return BrotliEncoderCompress(5, 22, 0, n, src, &size, dst) ? (int)size : -1;
    }
    LOAD(BrotliDecoderCreateInstance, void *, (void *,void *,void *));
    LOAD(BrotliDecoderDestroyInstance, void, (void *));
    LOAD(BrotliDecoderDecompressStream, int, (void *,size_t *,const unsigned char **,size_t *,unsigned char **,size_t *));
    void *state = BrotliDecoderCreateInstance(NULL, NULL, NULL);
    if (!state) return -2;
    size_t left = n;
    const unsigned char *in = src;
    unsigned char *out = dst;
    int status = BrotliDecoderDecompressStream(state, &left, &in, &size, &out, NULL);
    BrotliDecoderDestroyInstance(state);
    return status == 3 ? -1 : status == 1 && !left ? cap - (int)size : -2;
  }
  if (kind == 3) {
    LOAD(snappy_compress, int, (const char *,size_t,char *,size_t *));
    LOAD(snappy_uncompress, int, (const char *,size_t,char *,size_t *));
    int status = (encode ? snappy_compress : snappy_uncompress)(src, n, dst, &size);
    return status == 0 ? (int)size : status == 2 ? -1 : -2;
  }
  LOAD(LZ4_compress_default, int, (const char *,char *,int,int));
  LOAD(LZ4_decompress_safe, int, (const char *,char *,int,int));
  if (encode) {
    int written = LZ4_compress_default(src, dst, n, cap);
    return written ? written : -1;
  }
  int written = LZ4_decompress_safe(src, dst, n, cap);
  // Raw LZ4 has no length field. Never retry beyond its maximum expansion.
  return written >= 0 ? written : cap < (int64_t)n * 255 ? -1 : -2;
}
