// What a native package needs to load a library while the program runs, for Windows, where C has no such header.
// Each file in C of a package includes this before anything else, so it also has what else is missing there.

#pragma once

#ifndef _FILE_OFFSET_BITS
#define _FILE_OFFSET_BITS 64
#endif
#include <fcntl.h>
#ifndef O_CLOEXEC
#define O_CLOEXEC _O_NOINHERIT
#endif

#define RTLD_LAZY 1
#define RTLD_NOW 2
#define RTLD_LOCAL 0
#define RTLD_GLOBAL 0

// Finds a library also by its name on Linux: `libcurl.so.4` is `libcurl-4.dll`, `libcurl.dll`, `curl.dll` or `libcurl-x64.dll`.
void *jez_library_open(const char *name);
void *jez_library_find(void *library, const char *name);
int jez_library_close(void *library);

// Like `open`, but others can delete the file in the meantime, as on other systems.
int jez_open_shared(const char *path, int flags, int mode);

static inline void *dlopen(const char *name, int flags) {
  (void)flags;
  return jez_library_open(name);
}
static inline void *dlsym(void *library, const char *name) { return jez_library_find(library, name); }
static inline int dlclose(void *library) { return jez_library_close(library); }
