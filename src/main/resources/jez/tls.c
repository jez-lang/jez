// TLS for the sockets in 'net.c', with the OpenSSL 3 of the system. A program loads
// it when it first needs it, so all others work without it.
//
// OpenSSL uses a socket only through `take` and `give` below, which never wait. What
// the system doesn't take at the moment stays in `out`, so that all calls of
// OpenSSL that write succeed at once, and nothing has to be repeated.

#ifndef _WIN32
#include <dlfcn.h>
#include <sys/socket.h>
#endif

// Results below 0, also for 'net.c'. Errors of the system follow after `SYSTEM_ERROR`,
// those of `getaddrinfo` after `NAME_ERROR`, those of certificates after
// `CERTIFICATE_ERROR`, and the others of OpenSSL after `TLS_ERROR`.
enum {
  NOT_YET = -1,
  IS_CLOSED = -2,
  NEEDS_ROOM = -3,  // like NOT_YET, but for writing
  WITHOUT_END = -4,
  NO_OPENSSL = -5,
  IS_BROKEN = -6,
  SYSTEM_ERROR = -1000,
  NAME_ERROR = -100000,
  CERTIFICATE_ERROR = -200000,
  TLS_ERROR = -300000
};

typedef struct ssl_st SSL;
typedef struct ssl_ctx_st SSL_CTX;
typedef struct ssl_method_st SSL_METHOD;
typedef struct bio_st BIO;
typedef struct bio_method_st BIO_METHOD;
typedef struct X509_VERIFY_PARAM_st X509_VERIFY_PARAM;
typedef struct x509_st X509;
typedef struct evp_md_st EVP_MD;

// What this uses of OpenSSL, as its headers say. They don't have to be installed.
#define SSL_FUNCTIONS(F) \
  F(const SSL_METHOD *, TLS_method, void) \
  F(SSL_CTX *, SSL_CTX_new, const SSL_METHOD *) \
  F(void, SSL_CTX_free, SSL_CTX *) \
  F(long, SSL_CTX_ctrl, SSL_CTX *, int, long, void *) \
  F(uint64_t, SSL_CTX_set_options, SSL_CTX *, uint64_t) \
  F(void, SSL_CTX_set_default_passwd_cb, SSL_CTX *, int (*)(char *, int, int, void *)) \
  F(int, SSL_CTX_use_certificate_chain_file, SSL_CTX *, const char *) \
  F(int, SSL_CTX_use_PrivateKey_file, SSL_CTX *, const char *, int) \
  F(int, SSL_CTX_set_default_verify_paths, SSL_CTX *) \
  F(int, SSL_CTX_load_verify_locations, SSL_CTX *, const char *, const char *) \
  F(void *, SSL_CTX_get_cert_store, const SSL_CTX *) \
  F(SSL *, SSL_new, SSL_CTX *) \
  F(void, SSL_free, SSL *) \
  F(long, SSL_ctrl, SSL *, int, long, void *) \
  F(void, SSL_set_verify, SSL *, int, void *) \
  F(int, SSL_set1_host, SSL *, const char *) \
  F(void, SSL_set_hostflags, SSL *, unsigned) \
  F(X509_VERIFY_PARAM *, SSL_get0_param, SSL *) \
  F(long, SSL_get_verify_result, const SSL *) \
  F(void, SSL_set_bio, SSL *, BIO *, BIO *) \
  F(void, SSL_set_accept_state, SSL *) \
  F(void, SSL_set_connect_state, SSL *) \
  F(int, SSL_do_handshake, SSL *) \
  F(int, SSL_read, SSL *, void *, int) \
  F(int, SSL_write, SSL *, const void *, int) \
  F(int, SSL_get_error, const SSL *, int) \
  F(int, SSL_shutdown, SSL *) \
  F(int, SSL_get_shutdown, const SSL *) \
  F(void *, SSL_get_peer_cert_chain, const SSL *) \
  F(BIO *, SSL_get_rbio, const SSL *) \
  F(int, SSL_set_alpn_protos, SSL *, const unsigned char *, unsigned) \
  F(void, SSL_CTX_set_alpn_select_cb, SSL_CTX *, int (*)(SSL *, const unsigned char **, unsigned char *, const unsigned char *, unsigned, void *), void *) \
  F(void, SSL_get0_alpn_selected, const SSL *, const unsigned char **, unsigned *)
#define CRYPTO_FUNCTIONS(F) \
  F(int, OPENSSL_init_crypto, uint64_t, const void *) \
  F(void, ERR_clear_error, void) \
  F(unsigned long, ERR_peek_last_error, void) \
  F(const char *, ERR_reason_error_string, unsigned long) \
  F(const char *, X509_verify_cert_error_string, long) \
  F(int, X509_VERIFY_PARAM_set1_ip_asc, X509_VERIFY_PARAM *, const char *) \
  F(void *, OPENSSL_sk_value, const void *, int) \
  F(X509 *, d2i_X509, X509 **, const unsigned char **, long) \
  F(void, X509_free, X509 *) \
  F(int, X509_STORE_add_cert, void *, X509 *) \
  F(int, X509_get_signature_nid, const X509 *) \
  F(int, X509_digest, const X509 *, const EVP_MD *, unsigned char *, unsigned *) \
  F(int, OBJ_find_sigid_algs, int, int *, int *) \
  F(const char *, OBJ_nid2sn, int) \
  F(const EVP_MD *, EVP_get_digestbyname, const char *) \
  F(int, BIO_get_new_index, void) \
  F(BIO_METHOD *, BIO_meth_new, int, const char *) \
  F(int, BIO_meth_set_read, BIO_METHOD *, int (*)(BIO *, char *, int)) \
  F(int, BIO_meth_set_write, BIO_METHOD *, int (*)(BIO *, const char *, int)) \
  F(int, BIO_meth_set_ctrl, BIO_METHOD *, long (*)(BIO *, int, long, void *)) \
  F(BIO *, BIO_new, const BIO_METHOD *) \
  F(void, BIO_set_data, BIO *, void *) \
  F(void *, BIO_get_data, BIO *) \
  F(void, BIO_set_init, BIO *, int) \
  F(void, BIO_set_flags, BIO *, int) \
  F(void, BIO_clear_flags, BIO *, int)

#define AS_FIELD(result, name, ...) result (*name)(__VA_ARGS__);
static struct {
  pthread_mutex_t lock;  // for the fields up to `method`
  bool is_loaded;
  SSL_CTX *usual;  // of clients that trust what the system trusts
  BIO_METHOD *method;
  SSL_FUNCTIONS(AS_FIELD)
  CRYPTO_FUNCTIONS(AS_FIELD)
} ssl = {.lock = PTHREAD_MUTEX_INITIALIZER};
#undef AS_FIELD

// The numbers in the headers of OpenSSL
enum {
  PEM = 1,
  VERIFY_PEER = 1,
  WANTS_TO_READ = 2,  // SSL_ERROR_WANT_READ
  HAS_ENDED = 2,      // SSL_RECEIVED_SHUTDOWN
  SET_MODE = 33,
  RELEASE_BUFFERS = 0x10,
  SET_READ_AHEAD = 41,
  SET_SESSION_CACHE = 44,
  SET_HOST_NAME = 55,
  SET_LEAST_VERSION = 123,
  TLS_1_2 = 0x0303,
  NO_PARTIAL_WILDCARDS = 4,
  NO_RENEGOTIATION = 1 << 30,
  NO_ATEXIT = 0x80000,
  BIO_SOURCE_SINK = 0x400,
  BIO_ASKS_FOR_END = 2,
  BIO_FLUSH = 11,
  BIO_READS_AGAIN = 0x01 | 0x08,
  BIO_ALL_RETRIES = 0x0f,
  CHOSEN = 0,      // SSL_TLSEXT_ERR_OK
  NOT_CHOSEN = 3,  // SSL_TLSEXT_ERR_NOACK
};

// TLS on one socket. A `Future` can read while another one writes, but OpenSSL
// can't, so each call takes the lock. No call waits while it has it.
typedef struct {
  pthread_mutex_t lock;
  SSL *state;
  int file;
  int protocols;     // which of `known_protocols` this side speaks, or 0 if it says nothing about that
  bool is_ready;     // The other side is known.
  bool is_finished;  // Nothing more goes out.
  bool at_end;       // The other side has closed its socket.
  int32_t failed;    // the first error, after which nothing works any more
  int32_t unsent;    // the first error of sending, after which reading still works
  char *out;         // what the system hasn't taken yet: `out_size` bytes from `out_from`
  size_t out_from, out_size, out_capacity;
} Tls;

static int32_t system_error(int error) { return SYSTEM_ERROR - error; }

static bool is_too_early(int error) { return error == EAGAIN || error == EWOULDBLOCK; }

// Sends without waiting. Returns how many bytes, or -1 with `errno`.
static ssize_t send_now(int file, const char *bytes, size_t size) {
  ssize_t count;
#ifdef MSG_NOSIGNAL
  do count = send(file, bytes, size, MSG_NOSIGNAL);
#else
  do count = send(file, bytes, size, 0);
#endif
  while (count < 0 && errno == EINTR);
  return count;
}

// How OpenSSL uses the socket

static int take(BIO *bio, char *to, int size) {
  Tls *tls = ssl.BIO_get_data(bio);
  ssl.BIO_clear_flags(bio, BIO_ALL_RETRIES);
  ssize_t count;
  do count = recv(tls->file, to, (size_t)size, 0);
  while (count < 0 && errno == EINTR);
  if (count > 0) return (int)count;
  if (count == 0) tls->at_end = true;
  else if (is_too_early(errno)) ssl.BIO_set_flags(bio, BIO_READS_AGAIN);
  else if (tls->failed == 0) tls->failed = system_error(errno);
  return count == 0 ? 0 : -1;
}

static int give(BIO *bio, const char *bytes, int size) {
  Tls *tls = ssl.BIO_get_data(bio);
  ssl.BIO_clear_flags(bio, BIO_ALL_RETRIES);
  if (tls->unsent != 0) return size;
  size_t sent = 0;
  if (tls->out_size == 0) {
    ssize_t count = send_now(tls->file, bytes, (size_t)size);
    if (count >= 0) sent = (size_t)count;
    else if (!is_too_early(errno)) {
      tls->unsent = system_error(errno);
      return size;
    }
  }
  size_t left = (size_t)size - sent;
  if (left == 0) return size;
  if (tls->out_from + tls->out_size + left > tls->out_capacity) {
    size_t capacity = (tls->out_size + left) * 2;
    char *more = malloc(capacity);
    if (more == NULL) out_of_memory();
    if (tls->out_size > 0) memcpy(more, tls->out + tls->out_from, tls->out_size);
    free(tls->out);
    tls->out = more;
    tls->out_from = 0;
    tls->out_capacity = capacity;
  }
  memcpy(tls->out + tls->out_from + tls->out_size, bytes + sent, left);
  tls->out_size += left;
  return size;
}

static long control(BIO *bio, int what, long number, void *data) {
  (void)number, (void)data;
  if (what == BIO_ASKS_FOR_END) return ((Tls *)ssl.BIO_get_data(bio))->at_end;
  return what == BIO_FLUSH;
}

// Sends what is left. Returns 0, NOT_YET, or an error. Needs the lock, as all functions below with a `Tls`.
static int32_t flush_tls(Tls *tls) {
  if (tls->unsent != 0) return tls->unsent;
  while (tls->out_size > 0) {
    ssize_t count = send_now(tls->file, tls->out + tls->out_from, tls->out_size);
    if (count < 0) {
      if (is_too_early(errno)) return NOT_YET;
      return tls->unsent = system_error(errno);
    }
    tls->out_from += (size_t)count;
    tls->out_size -= (size_t)count;
  }
  // A connection that waits needs no memory for this.
  free(tls->out);
  tls->out = NULL;
  tls->out_from = tls->out_capacity = 0;
  return 0;
}

// Loading

// No answer to the question for a password, which OpenSSL would ask in the terminal otherwise.
static int no_password(char *to, int size, int writes, void *data) {
  (void)to, (void)size, (void)writes, (void)data;
  return -1;
}

#ifdef _WIN32
#include <wincrypt.h>
#define dlopen(name, flags) load_library(name)
#define dlsym(library, name) jez_library_find(library, name)

// OpenSSL doesn't know where Windows keeps the certificates that it trusts.
static bool trust_system(SSL_CTX *context) {
  // This only finds those that the variables of OpenSSL name.
  ssl.SSL_CTX_set_default_verify_paths(context);
  HCERTSTORE all = CertOpenSystemStoreW(0, L"ROOT");
  if (all == NULL) return false;
  void *store = ssl.SSL_CTX_get_cert_store(context);
  for (const CERT_CONTEXT *one = NULL; (one = CertEnumCertificatesInStore(all, one)) != NULL;) {
    const unsigned char *bytes = one->pbCertEncoded;
    X509 *read = ssl.d2i_X509(NULL, &bytes, (long)one->cbCertEncoded);
    if (read == NULL) continue;
    ssl.X509_STORE_add_cert(store, read);
    ssl.X509_free(read);
  }
  CertCloseStore(all, 0);
  ssl.ERR_clear_error();
  return true;
}
#else
static bool trust_system(SSL_CTX *context) { return ssl.SSL_CTX_set_default_verify_paths(context) == 1; }
#endif

static bool load_from(const char *crypto_name, const char *ssl_name) {
  void *crypto = dlopen(crypto_name, RTLD_NOW | RTLD_LOCAL);
  if (crypto == NULL) return false;
  void *tls = dlopen(ssl_name, RTLD_NOW | RTLD_LOCAL);
  if (tls == NULL) return false;
#define LOAD(library, name) \
  *(void **)&ssl.name = dlsym(library, #name); \
  if (ssl.name == NULL) return false;
#define LOAD_SSL(result, name, ...) LOAD(tls, name)
#define LOAD_CRYPTO(result, name, ...) LOAD(crypto, name)
  SSL_FUNCTIONS(LOAD_SSL)
  CRYPTO_FUNCTIONS(LOAD_CRYPTO)
#undef LOAD
#undef LOAD_SSL
#undef LOAD_CRYPTO
  return true;
}

// Needs the lock of `ssl`.
static bool load_openssl(void) {
  if (ssl.is_loaded) return true;
  bool is_there = false;
#ifdef __APPLE__
  // Homebrew on both kinds of Macs, and MacPorts
  static const char *const names[][2] = {
      {"/opt/homebrew/opt/openssl@3/lib/libcrypto.3.dylib", "/opt/homebrew/opt/openssl@3/lib/libssl.3.dylib"},
      {"/usr/local/opt/openssl@3/lib/libcrypto.3.dylib", "/usr/local/opt/openssl@3/lib/libssl.3.dylib"},
      {"/opt/local/libexec/openssl3/lib/libcrypto.3.dylib", "/opt/local/libexec/openssl3/lib/libssl.3.dylib"}};
#elif defined _WIN32
  // The usual folder of the installer, and Git, which most who program have
  static const char *const names[][2] = {
      {"libcrypto-3-x64.dll", "libssl-3-x64.dll"},
      {"C:\\Program Files\\OpenSSL-Win64\\bin\\libcrypto-3-x64.dll", "C:\\Program Files\\OpenSSL-Win64\\bin\\libssl-3-x64.dll"},
      {"C:\\Program Files\\Git\\mingw64\\bin\\libcrypto-3-x64.dll", "C:\\Program Files\\Git\\mingw64\\bin\\libssl-3-x64.dll"}};
#else
  static const char *const names[][2] = {{"libcrypto.so.3", "libssl.so.3"}};
#endif
  for (size_t i = 0; !is_there && i < sizeof names / sizeof *names; i++) is_there = load_from(names[i][0], names[i][1]);
  // Other threads can still use OpenSSL while the program ends, so it must not clean up then.
  if (!is_there || ssl.OPENSSL_init_crypto(NO_ATEXIT, NULL) != 1) return false;
  ssl.method = ssl.BIO_meth_new(ssl.BIO_get_new_index() | BIO_SOURCE_SINK, "jez");
  if (ssl.method == NULL) return false;
  ssl.BIO_meth_set_read(ssl.method, take);
  ssl.BIO_meth_set_write(ssl.method, give);
  ssl.BIO_meth_set_ctrl(ssl.method, control);
  ssl.is_loaded = true;
  return true;
}

// The last error of OpenSSL on this thread.
static int32_t openssl_error(void) {
  unsigned long error = ssl.ERR_peek_last_error();
  // Larger ones are those of the system, or of a part that isn't used here.
  return error == 0 || error > INT32_MAX + (long)TLS_ERROR ? IS_BROKEN : TLS_ERROR - (int32_t)error;
}

// What both sides can speak over TLS, the best one first: a length and a name for each.
static const unsigned char known_protocols[] = "\2h2\10http/1.1";
enum { ONLY_HTTP1 = 1, BOTH_HTTP = 2, H2_SIZE = 3, HTTP1_SIZE = 9 };

// A server chooses the first one that the client knows too.
static int choose_protocol(SSL *state, const unsigned char **chosen, unsigned char *size, const unsigned char *offered, unsigned offered_size, void *unused) {
  (void)unused;
  const Tls *tls = ssl.BIO_get_data(ssl.SSL_get_rbio(state));
  if (tls->protocols == 0) return NOT_CHOSEN;
  for (int i = tls->protocols == BOTH_HTTP ? 0 : 1; i < 2; i++) {
    const unsigned char *known = known_protocols + (i == 0 ? 0 : H2_SIZE);
    for (unsigned at = 0; at < offered_size; at += 1u + offered[at])
      if (offered[at] == known[0] && at + 1u + offered[at] <= offered_size && memcmp(offered + at + 1, known + 1, known[0]) == 0) {
        *chosen = known + 1;
        *size = known[0];
        return CHOSEN;
      }
  }
  return NOT_CHOSEN;
}

static bool speaks_h2(Tls *tls) {
  const unsigned char *chosen = NULL;
  unsigned size = 0;
  ssl.SSL_get0_alpn_selected(tls->state, &chosen, &size);
  return size == 2 && memcmp(chosen, "h2", 2) == 0;
}

// Settings for connections. With `key`, for a server with the certificates in
// `file`. Otherwise for a client, which trusts those in `file` too, if there is one.
static int32_t make_context(const char *file, const char *key, SSL_CTX **result) {
  ssl.ERR_clear_error();
  SSL_CTX *context = ssl.SSL_CTX_new(ssl.TLS_method());
  if (context == NULL) return openssl_error();
  ssl.SSL_CTX_ctrl(context, SET_LEAST_VERSION, TLS_1_2, NULL);
  ssl.SSL_CTX_ctrl(context, SET_MODE, RELEASE_BUFFERS, NULL);
  ssl.SSL_CTX_ctrl(context, SET_READ_AHEAD, 1, NULL);
  ssl.SSL_CTX_ctrl(context, SET_SESSION_CACHE, 0, NULL);
  ssl.SSL_CTX_set_options(context, NO_RENEGOTIATION);
  ssl.SSL_CTX_set_default_passwd_cb(context, no_password);
  if (key != NULL) ssl.SSL_CTX_set_alpn_select_cb(context, choose_protocol, NULL);
  bool is_right;
  if (key != NULL) is_right = ssl.SSL_CTX_use_certificate_chain_file(context, file) == 1 && ssl.SSL_CTX_use_PrivateKey_file(context, key, PEM) == 1;
  else is_right = trust_system(context) && (file == NULL || ssl.SSL_CTX_load_verify_locations(context, file, NULL) == 1);
  if (is_right) {
    *result = context;
    return 0;
  }
  int32_t error = openssl_error();
  ssl.SSL_CTX_free(context);
  return error;
}

static int32_t load_context(const char *file, const char *key, SSL_CTX **result) {
  pthread_mutex_lock(&ssl.lock);
  bool is_there = load_openssl();
  pthread_mutex_unlock(&ssl.lock);
  return is_there ? make_context(file, key, result) : NO_OPENSSL;
}

static int32_t usual_context(SSL_CTX **result) {
  pthread_mutex_lock(&ssl.lock);
  int32_t error = !load_openssl() ? NO_OPENSSL : ssl.usual == NULL ? make_context(NULL, NULL, &ssl.usual) : 0;
  *result = ssl.usual;
  pthread_mutex_unlock(&ssl.lock);
  return error;
}

// Connections

static void free_tls(Tls *tls) {
  if (tls->state != NULL) {
    if (tls->is_ready && !tls->is_finished && tls->failed == 0 && tls->out_size == 0) {
      ssl.ERR_clear_error();
      ssl.SSL_shutdown(tls->state);
    }
    ssl.SSL_free(tls->state);
  }
  pthread_mutex_destroy(&tls->lock);
  free(tls->out);
  free(tls);
}

// For a client, `host` is the name or address that the certificate has to be for.
// For a server, it is NULL. Returns NULL with an error.
static Tls *new_tls(SSL_CTX *context, int file, const char *host, int protocols, int32_t *error) {
  Tls *tls = calloc(1, sizeof *tls);
  if (tls == NULL) out_of_memory();
  pthread_mutex_init(&tls->lock, NULL);
  tls->file = file;
  tls->protocols = protocols;
  ssl.ERR_clear_error();
  tls->state = ssl.SSL_new(context);
  BIO *bio = tls->state == NULL ? NULL : ssl.BIO_new(ssl.method);
  bool is_right = bio != NULL;
  if (is_right) {
    ssl.BIO_set_data(bio, tls);
    ssl.BIO_set_init(bio, 1);
    ssl.SSL_set_bio(tls->state, bio, bio);
    if (host == NULL) ssl.SSL_set_accept_state(tls->state);
    else {
      ssl.SSL_set_connect_state(tls->state);
      ssl.SSL_set_verify(tls->state, VERIFY_PEER, NULL);
      ssl.SSL_set_hostflags(tls->state, NO_PARTIAL_WILDCARDS);
      // Certificates have addresses in another place than names, and only names are sent.
      if (ssl.X509_VERIFY_PARAM_set1_ip_asc(ssl.SSL_get0_param(tls->state), host) != 1)
        is_right = host[0] != 0 && ssl.SSL_set1_host(tls->state, host) == 1 && ssl.SSL_ctrl(tls->state, SET_HOST_NAME, 0, (void *)host) == 1;
      ssl.ERR_clear_error();
      // This one gives back 0 for a success.
      if (is_right && protocols != 0) is_right = ssl.SSL_set_alpn_protos(tls->state, known_protocols + (protocols == BOTH_HTTP ? 0 : H2_SIZE), protocols == BOTH_HTTP ? H2_SIZE + HTTP1_SIZE : HTTP1_SIZE) == 0;
    }
  }
  if (is_right) return tls;
  *error = openssl_error();
  free_tls(tls);
  return NULL;
}

// What a result of OpenSSL that isn't a success means.
static int32_t tls_problem(Tls *tls, int result) {
  int kind = ssl.SSL_get_error(tls->state, result);
  if (tls->failed == 0 && kind == WANTS_TO_READ) return NOT_YET;
  if (tls->failed == 0) {
    long wrong = tls->is_ready ? 0 : ssl.SSL_get_verify_result(tls->state);
    tls->failed = wrong != 0 ? CERTIFICATE_ERROR - (int32_t)wrong : tls->at_end ? WITHOUT_END : openssl_error();
  }
  return tls->failed;
}

// Agrees on keys. Returns 0, NOT_YET, NEEDS_ROOM, or an error.
static int32_t greet(Tls *tls) {
  if (tls->failed != 0) return tls->failed;
  int32_t flushed = flush_tls(tls);
  if (flushed != 0) return flushed == NOT_YET ? NEEDS_ROOM : flushed;
  if (tls->is_ready) return 0;
  ssl.ERR_clear_error();
  int done = ssl.SSL_do_handshake(tls->state);
  int32_t result = done == 1 ? 0 : tls_problem(tls, done);
  if (done == 1) tls->is_ready = true;
  return (result == 0 || result == NOT_YET) && tls->out_size > 0 ? NEEDS_ROOM : result;
}

// Returns how many bytes, 0 at the end, NOT_YET, or an error.
static int32_t read_tls(Tls *tls, char *to, int32_t most) {
  if (tls->failed != 0) return tls->failed;
  if (!tls->is_ready) return IS_BROKEN;
  flush_tls(tls);
  ssl.ERR_clear_error();
  int count = ssl.SSL_read(tls->state, to, most);
  if (count > 0) return count;
  // SSL_get_error doesn't always see the end. Java also says "user canceled" there with TLS 1.3.
  if ((ssl.SSL_get_shutdown(tls->state) & HAS_ENDED) && ssl.ERR_peek_last_error() == 0) return 0;
  return tls_problem(tls, count);
}

// Returns how many bytes OpenSSL has taken, NOT_YET, or an error. `flush_tls` says when they are gone.
static int32_t write_tls(Tls *tls, const char *bytes, int32_t size) {
  if (tls->failed != 0) return tls->failed;
  if (!tls->is_ready) return IS_BROKEN;
  if (tls->is_finished) return system_error(EPIPE);
  int32_t flushed = flush_tls(tls);
  if (flushed != 0) return flushed;
  int32_t done = 0;
  while (done < size && tls->out_size == 0) {
    ssl.ERR_clear_error();
    int count = ssl.SSL_write(tls->state, bytes + done, size - done < 16384 ? size - done : 16384);
    if (count <= 0) {
      int32_t problem = tls_problem(tls, count);
      return problem == NOT_YET ? IS_BROKEN : problem;
    }
    if (tls->unsent != 0) return tls->unsent;
    done += count;
  }
  return done;
}

// Tells the other side that nothing more comes. Returns 0, NOT_YET, or an error.
static int32_t finish_tls(Tls *tls) {
  if (tls->failed != 0) return tls->failed;
  if (tls->is_ready && !tls->is_finished) {
    tls->is_finished = true;
    ssl.ERR_clear_error();
    ssl.SSL_shutdown(tls->state);
  }
  return flush_tls(tls);
}

static Text *tls_reason(int32_t error) {
  const char *reason;
  char text[300];
  if (error == NO_OPENSSL) {
#ifdef __APPLE__
    reason = "this needs OpenSSL 3, which 'brew install openssl@3' installs";
#elif defined _WIN32
    reason = "this needs OpenSSL 3. Put 'libssl-3-x64.dll' and 'libcrypto-3-x64.dll' next to the program, or install Git for Windows, which has them";
#else
    reason = "this needs OpenSSL 3, but there is no 'libssl.so.3'";
#endif
  } else if (error == WITHOUT_END) reason = "the connection ended without a word";
  else if (error == IS_BROKEN) reason = "TLS doesn't work on this connection";
  else {
    bool is_certificate = error > TLS_ERROR;
    const char *found = is_certificate ? ssl.X509_verify_cert_error_string(CERTIFICATE_ERROR - error) : ssl.ERR_reason_error_string((unsigned long)(TLS_ERROR - error));
    snprintf(text, sizeof text, is_certificate ? "the certificate can't be trusted: %s" : "OpenSSL says '%s'", found == NULL ? "unknown" : found);
    reason = text;
  }
  return text_of(reason, (int64_t)strlen(reason));
}

// The hash of the certificate that the other side has shown, as RFC 5929 says for
// 'tls-server-end-point'. A password that is proven together with it is of no use to
// anybody between the two sides. Returns its size, or 0 if there is none. `to` needs 64 bytes.
static int32_t certificate_hash(Tls *tls, unsigned char *to) {
  void *chain = ssl.SSL_get_peer_cert_chain(tls->state);
  const X509 *first = chain == NULL ? NULL : ssl.OPENSSL_sk_value(chain, 0);
  int digest = 0;
  if (first == NULL || ssl.OBJ_find_sigid_algs(ssl.X509_get_signature_nid(first), &digest, NULL) != 1 || digest == 0) return 0;
  const char *name = ssl.OBJ_nid2sn(digest);
  if (name == NULL) return 0;
  // The RFC doesn't allow the two that are broken.
  const EVP_MD *method = ssl.EVP_get_digestbyname(strcmp(name, "MD5") == 0 || strcmp(name, "SHA1") == 0 ? "SHA256" : name);
  unsigned size = 0;
  bool is_right = method != NULL && ssl.X509_digest(first, method, to, &size) == 1;
  ssl.ERR_clear_error();
  return is_right ? (int32_t)size : 0;
}
