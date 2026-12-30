// What the runtime needs from the system, for Windows. The other files call the functions of Linux and macOS, and get
// these instead. Texts are UTF-8 inside of a program, and UTF-16 when they go to Windows. Only that system reads this file.

#define WIN32_LEAN_AND_MEAN
#define NOMINMAX
#define NOGDI
#include <windows.h>
#include <bcrypt.h>
#include <errno.h>
#include <fcntl.h>
#include <io.h>
#include <malloc.h>
#include <shellapi.h>
#include <sys/stat.h>
#undef near
#undef far

// Texts

// Returns NULL for what isn't UTF-8.
static wchar_t *to_wide(const char *text) {
  int size = MultiByteToWideChar(CP_UTF8, MB_ERR_INVALID_CHARS, text, -1, NULL, 0);
  if (size == 0) return NULL;
  wchar_t *wide = malloc((size_t)size * sizeof *wide);
  if (wide == NULL) out_of_memory();
  MultiByteToWideChar(CP_UTF8, MB_ERR_INVALID_CHARS, text, -1, wide, size);
  return wide;
}

// Names on Windows can have halves of characters, which no UTF-8 has. Such a name becomes a text that isn't UTF-8 either.
static char *from_wide(const wchar_t *wide) {
  int size = WideCharToMultiByte(CP_UTF8, WC_ERR_INVALID_CHARS, wide, -1, NULL, 0, NULL, NULL);
  char *text = malloc(size == 0 ? 2 : (size_t)size);
  if (text == NULL) out_of_memory();
  if (size == 0) memcpy(text, "\xFF", 2);
  else WideCharToMultiByte(CP_UTF8, WC_ERR_INVALID_CHARS, wide, -1, text, size, NULL, NULL);
  return text;
}

// A path as jez shows it.
static char *path_from_wide(const wchar_t *wide) {
  if (wcsncmp(wide, L"\\\\?\\UNC\\", 8) == 0) {
    char *path = path_from_wide(wide + 6);
    path[0] = '/';
    return path;
  }
  char *path = from_wide(wcsncmp(wide, L"\\\\?\\", 4) == 0 ? wide + 4 : wide);
  for (char *at = path; *at != 0; at++)
    if (*at == '\\') *at = '/';
  return path;
}

// Sets `errno` to what the last call of Windows says, and returns -1.
static int win_failed(void) {
  switch (GetLastError()) {
    case ERROR_FILE_NOT_FOUND: case ERROR_PATH_NOT_FOUND: case ERROR_INVALID_NAME: case ERROR_BAD_PATHNAME:
    case ERROR_INVALID_DRIVE: case ERROR_BAD_NETPATH: case ERROR_BAD_NET_NAME: case ERROR_NOT_READY: errno = ENOENT; break;
    case ERROR_ACCESS_DENIED: case ERROR_PRIVILEGE_NOT_HELD: case ERROR_WRITE_PROTECT: errno = EACCES; break;
    case ERROR_SHARING_VIOLATION: case ERROR_LOCK_VIOLATION: case ERROR_USER_MAPPED_FILE: errno = EBUSY; break;
    case ERROR_FILE_EXISTS: case ERROR_ALREADY_EXISTS: errno = EEXIST; break;
    case ERROR_DIR_NOT_EMPTY: errno = ENOTEMPTY; break;
    case ERROR_DIRECTORY: errno = ENOTDIR; break;
    case ERROR_NOT_SAME_DEVICE: errno = EXDEV; break;
    case ERROR_DISK_FULL: case ERROR_HANDLE_DISK_FULL: errno = ENOSPC; break;
    case ERROR_TOO_MANY_OPEN_FILES: errno = EMFILE; break;
    case ERROR_FILENAME_EXCED_RANGE: errno = ENAMETOOLONG; break;
    case ERROR_CANT_RESOLVE_FILENAME: errno = ELOOP; break;
    case ERROR_NOT_ENOUGH_MEMORY: case ERROR_OUTOFMEMORY: errno = ENOMEM; break;
    case ERROR_BROKEN_PIPE: case ERROR_NO_DATA: errno = EPIPE; break;
    default: errno = EIO;
  }
  return -1;
}

// A path for Windows, or NULL. A long one needs a start that turns off the limit of 260 characters.
static wchar_t *wide_path(const char *path) {
  wchar_t *wide = to_wide(strcmp(path, "/dev/null") == 0 ? "NUL" : path);
  if (wide == NULL || *wide == 0) {
    free(wide);
    errno = ENOENT;
    return NULL;
  }
  if (wcslen(wide) < 240 && GetFullPathNameW(wide, 0, NULL, NULL) < 248) return wide;
  DWORD size = GetFullPathNameW(wide, 0, NULL, NULL);
  wchar_t *full = malloc(((size_t)size + 8) * sizeof *full);
  if (full == NULL) out_of_memory();
  GetFullPathNameW(wide, size, full + 8, NULL);
  free(wide);
  wchar_t *start = full + 8;
  bool is_done = wcsncmp(start, L"\\\\?\\", 4) == 0 || wcsncmp(start, L"\\\\.\\", 4) == 0;
  if (!is_done && wcsncmp(start, L"\\\\", 2) == 0) start -= 6, memcpy(start, L"\\\\?\\UNC\\", 8 * sizeof *start);
  else if (!is_done) start -= 4, memcpy(start, L"\\\\?\\", 4 * sizeof *start);
  memmove(full, start, (wcslen(start) + 1) * sizeof *full);
  return full;
}

// The start and the end of the program

static UINT console_before;
static void restore_console(void) { SetConsoleOutputCP(console_before); }

// Bytes go to files and to the console as they are. Otherwise, C would put '\r' before each '\n'.
__attribute__((constructor(102))) static void prepare_output(void) {
  for (int file = 0; file < 3; file++) _setmode(file, _O_BINARY);
  if (!_isatty(1) && !_isatty(2)) return;
  console_before = GetConsoleOutputCP();
  if (console_before == 0 || console_before == CP_UTF8) return;
  SetConsoleOutputCP(CP_UTF8);
  atexit(restore_console);
}

// The arguments in UTF-8. Those that `main` gets have lost some letters.
static char **win_arguments(int32_t *count) {
  int found = 0;
  wchar_t **wide = CommandLineToArgvW(GetCommandLineW(), &found);
  if (wide == NULL) out_of_memory();
  char **all = malloc(((size_t)found + 1) * sizeof *all);
  if (all == NULL) out_of_memory();
  for (int i = 0; i < found; i++) all[i] = from_wide(wide[i]);
  all[found] = NULL;
  LocalFree(wide);
  *count = found;
  return all;
}

// The variables in UTF-8, as they were when the program first asked for one.
static char **variables;
static void read_variables(void) {
  wchar_t *block = GetEnvironmentStringsW();
  if (block == NULL) out_of_memory();
  size_t count = 0, i = 0;
  for (wchar_t *at = block; *at != 0; at += wcslen(at) + 1) count++;
  variables = malloc((count + 1) * sizeof *variables);
  if (variables == NULL) out_of_memory();
  for (wchar_t *at = block; *at != 0; at += wcslen(at) + 1) variables[i++] = from_wide(at);
  variables[count] = NULL;
  FreeEnvironmentStringsW(block);
}

static const char *win_getenv(const char *name) {
  static pthread_once_t once = PTHREAD_ONCE_INIT;
  pthread_once(&once, read_variables);
  size_t length = strlen(name);
  if (length == 0) return NULL;
  for (char **at = variables; *at != NULL; at++)
    if (_strnicmp(*at, name, length) == 0 && (*at)[length] == '=') return *at + length + 1;
  return NULL;
}

// Small things

static int win_getentropy(void *bytes, size_t size) {
  return BCryptGenRandom(NULL, bytes, (ULONG)size, BCRYPT_USE_SYSTEM_PREFERRED_RNG) >= 0 ? 0 : -1;
}

static int win_strerror_r(int error, char *text, size_t size) { return strerror_s(text, size, error); }

static struct tm *win_gmtime_r(const time_t *time, struct tm *to) { return gmtime_s(to, time) == 0 ? to : NULL; }

// Reads a line of what somebody types. The console gives UTF-16, because it has no other letters than ASCII in UTF-8.
static int console_byte(HANDLE console) {
  static char bytes[4096 * 3];
  static int at = 0, end = 0;
  static wchar_t half = 0;
  while (at == end) {
    wchar_t wide[4096];
    DWORD count = 0;
    int kept = half != 0;
    if (kept) wide[0] = half;
    half = 0;
    if (!ReadConsoleW(console, wide + kept, 4096 - 1, &count, NULL) || count == 0) return EOF;
    count += (DWORD)kept;
    // Ctrl+Z at the start of a line ends the input.
    if (wide[kept] == 0x1A) return EOF;
    if (wide[count - 1] >= 0xD800 && wide[count - 1] < 0xDC00) half = wide[--count];
    at = 0;
    end = count == 0 ? 0 : WideCharToMultiByte(CP_UTF8, 0, wide, (int)count, bytes, sizeof bytes, NULL, NULL);
  }
  return (unsigned char)bytes[at++];
}

static ssize_t win_getline(char **line, size_t *capacity, FILE *file) {
  HANDLE console = (HANDLE)_get_osfhandle(_fileno(file));
  DWORD mode;
  bool is_console = GetConsoleMode(console, &mode) != 0;
  size_t length = 0;
  _lock_file(file);
  for (;;) {
    int next = is_console ? console_byte(console) : _fgetc_nolock(file);
    if (next == EOF) break;
    if (length + 1 >= *capacity) {
      *capacity = *capacity < 64 ? 128 : *capacity * 2;
      *line = realloc(*line, *capacity);
      if (*line == NULL) out_of_memory();
    }
    (*line)[length++] = (char)next;
    if (next == '\n') break;
  }
  _unlock_file(file);
  if (length == 0) return -1;
  (*line)[length] = 0;
  return (ssize_t)length;
}

// Files

#ifndef S_IFLNK
#define S_IFLNK 0xA000
#endif
#undef S_ISLNK
#define S_ISLNK(mode) (((mode) & S_IFMT) == S_IFLNK)

struct win_stat {
  uint32_t st_mode;
  int64_t st_size;
  uint64_t st_dev, st_ino;
  struct timespec st_mtim;
};

static int about_handle(HANDLE file, struct win_stat *about) {
  *about = (struct win_stat){0};
  DWORD type = GetFileType(file);
  if (type != FILE_TYPE_DISK) {
    about->st_mode = (type == FILE_TYPE_PIPE ? S_IFIFO : S_IFCHR) | 0666;
    return 0;
  }
  BY_HANDLE_FILE_INFORMATION all;
  if (!GetFileInformationByHandle(file, &all)) return win_failed();
  FILE_ATTRIBUTE_TAG_INFO tag;
  bool is_link = (all.dwFileAttributes & FILE_ATTRIBUTE_REPARSE_POINT) != 0 &&
                 GetFileInformationByHandleEx(file, FileAttributeTagInfo, &tag, sizeof tag) &&
                 (tag.ReparseTag == IO_REPARSE_TAG_SYMLINK || tag.ReparseTag == IO_REPARSE_TAG_MOUNT_POINT);
  bool is_folder = (all.dwFileAttributes & FILE_ATTRIBUTE_DIRECTORY) != 0;
  about->st_mode = (is_link ? S_IFLNK : is_folder ? S_IFDIR | 0111 : S_IFREG) | ((all.dwFileAttributes & FILE_ATTRIBUTE_READONLY) != 0 && !is_folder ? 0444 : 0666);
  about->st_size = is_folder ? 0 : (int64_t)((uint64_t)all.nFileSizeHigh << 32 | all.nFileSizeLow);
  about->st_dev = all.dwVolumeSerialNumber;
  about->st_ino = (uint64_t)all.nFileIndexHigh << 32 | all.nFileIndexLow;
  // Windows counts steps of 100 nanoseconds since 1601.
  int64_t time = (int64_t)((uint64_t)all.ftLastWriteTime.dwHighDateTime << 32 | all.ftLastWriteTime.dwLowDateTime) - 116444736000000000;
  int64_t seconds = time / 10000000 - (time % 10000000 < 0);
  about->st_mtim = (struct timespec){(time_t)seconds, (long)((time - seconds * 10000000) * 100)};
  return 0;
}

// The names that other systems have for what a program reads and prints, or -1.
static int standard_file(const char *path) {
  if (strncmp(path, "/dev/", 5) != 0) return -1;
  return strcmp(path + 5, "stdin") == 0 ? 0 : strcmp(path + 5, "stdout") == 0 ? 1 : strcmp(path + 5, "stderr") == 0 ? 2 : -1;
}

static int about_path(const char *path, struct win_stat *about, bool follows) {
  int standard = standard_file(path);
  if (standard >= 0) return about_handle((HANDLE)_get_osfhandle(standard), about);
  wchar_t *wide = wide_path(path);
  if (wide == NULL) return -1;
  HANDLE file = CreateFileW(wide, FILE_READ_ATTRIBUTES, FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE, NULL, OPEN_EXISTING,
                            FILE_FLAG_BACKUP_SEMANTICS | (follows ? 0 : FILE_FLAG_OPEN_REPARSE_POINT), NULL);
  free(wide);
  if (file == INVALID_HANDLE_VALUE) return win_failed();
  int result = about_handle(file, about);
  int error = errno;
  CloseHandle(file);
  errno = error;
  return result;
}

static int win_stat(const char *path, struct win_stat *about) { return about_path(path, about, true); }
static int win_lstat(const char *path, struct win_stat *about) { return about_path(path, about, false); }
static int win_fstat(int file, struct win_stat *about) { return about_handle((HANDLE)_get_osfhandle(file), about); }

// Others can delete the file or give it another name while it is open, as on other systems.
static int win_open(const char *path, int flags, ...) {
  int standard = standard_file(path);
  if (standard >= 0) return _dup(standard);
  wchar_t *wide = wide_path(path);
  if (wide == NULL) return -1;
  int kind = flags & (_O_RDONLY | _O_WRONLY | _O_RDWR);
  DWORD access = kind == _O_RDONLY ? GENERIC_READ : kind == _O_WRONLY ? GENERIC_WRITE : GENERIC_READ | GENERIC_WRITE;
  if ((flags & _O_APPEND) != 0) access = FILE_APPEND_DATA | SYNCHRONIZE | (kind == _O_RDWR ? GENERIC_READ : 0);
  DWORD how = (flags & _O_CREAT) == 0 ? ((flags & _O_TRUNC) != 0 ? TRUNCATE_EXISTING : OPEN_EXISTING)
              : (flags & _O_EXCL) != 0 ? CREATE_NEW : (flags & _O_TRUNC) != 0 ? CREATE_ALWAYS : OPEN_ALWAYS;
  HANDLE file = CreateFileW(wide, access, FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE, NULL, how, FILE_ATTRIBUTE_NORMAL, NULL);
  DWORD problem = file == INVALID_HANDLE_VALUE ? GetLastError() : 0;
  // Windows doesn't open folders as files, and says that nobody may.
  DWORD attributes = problem == ERROR_ACCESS_DENIED ? GetFileAttributesW(wide) : INVALID_FILE_ATTRIBUTES;
  free(wide);
  if (attributes != INVALID_FILE_ATTRIBUTES && (attributes & FILE_ATTRIBUTE_DIRECTORY) != 0) {
    errno = EISDIR;
    return -1;
  }
  if (problem != 0) {
    SetLastError(problem);
    return win_failed();
  }
  int result = _open_osfhandle((intptr_t)file, (flags & _O_APPEND) | _O_BINARY | _O_NOINHERIT);
  if (result < 0) CloseHandle(file);
  return result;
}

static FILE *win_fopen(const char *path, const char *mode) {
  int flags = mode[0] == 'r' ? _O_RDONLY : _O_WRONLY | _O_CREAT | (mode[0] == 'a' ? _O_APPEND : _O_TRUNC);
  int file = win_open(path, flags);
  if (file < 0) return NULL;
  FILE *result = _fdopen(file, mode);
  if (result == NULL) _close(file);
  return result;
}

static ssize_t win_pread(int file, void *to, size_t size, int64_t at) {
  OVERLAPPED place = {.Offset = (DWORD)(uint64_t)at, .OffsetHigh = (DWORD)((uint64_t)at >> 32)};
  DWORD count = 0;
  if (!ReadFile((HANDLE)_get_osfhandle(file), to, size > 1 << 30 ? 1 << 30 : (DWORD)size, &count, &place) && GetLastError() != ERROR_HANDLE_EOF) return win_failed();
  return (ssize_t)count;
}

static ssize_t win_read(int file, void *to, size_t size) { return _read(file, to, size > 1 << 30 ? 1 << 30 : (unsigned)size); }
static ssize_t win_write(int file, const void *from, size_t size) { return _write(file, from, size > 1 << 30 ? 1 << 30 : (unsigned)size); }

// Files get their permissions from their folder. Only whether one can be written belongs to itself.
static int win_fchmod(int file, uint32_t mode) {
  FILE_BASIC_INFO info;
  HANDLE handle = (HANDLE)_get_osfhandle(file);
  if ((mode & 0222) != 0 || !GetFileInformationByHandleEx(handle, FileBasicInfo, &info, sizeof info)) return 0;
  info.FileAttributes |= FILE_ATTRIBUTE_READONLY;
  return SetFileInformationByHandle(handle, FileBasicInfo, &info, sizeof info) ? 0 : win_failed();
}

static int win_rename(const char *from, const char *to) {
  wchar_t *old = wide_path(from), *new = old == NULL ? NULL : wide_path(to);
  bool is_done = new != NULL && MoveFileExW(old, new, MOVEFILE_REPLACE_EXISTING);
  int error = is_done ? 0 : new == NULL ? errno : (win_failed(), errno);
  free(old);
  free(new);
  errno = error;
  return is_done ? 0 : -1;
}

// Deletes a file or a link, or an empty folder.
static int delete_entry(const char *path, bool is_folder) {
  wchar_t *wide = wide_path(path);
  if (wide == NULL) return -1;
  DWORD attributes = GetFileAttributesW(wide);
  bool is_right = attributes != INVALID_FILE_ATTRIBUTES;
  // A link to a folder is deleted like one.
  bool is_like_folder = is_right && (attributes & FILE_ATTRIBUTE_DIRECTORY) != 0;
  if (is_right && !is_folder && is_like_folder && (attributes & FILE_ATTRIBUTE_REPARSE_POINT) == 0) SetLastError(ERROR_ACCESS_DENIED), is_right = false;
  if (is_right && (attributes & FILE_ATTRIBUTE_READONLY) != 0) SetFileAttributesW(wide, attributes & ~(DWORD)FILE_ATTRIBUTE_READONLY);
  is_right = is_right && (is_like_folder ? RemoveDirectoryW(wide) : DeleteFileW(wide));
  int error = is_right ? 0 : (win_failed(), errno);
  free(wide);
  errno = error;
  return is_right ? 0 : -1;
}

static int win_unlink(const char *path) { return delete_entry(path, false); }
static int win_rmdir(const char *path) { return delete_entry(path, true); }

static int win_mkdir(const char *path, int mode) {
  (void)mode;
  wchar_t *wide = wide_path(path);
  if (wide == NULL) return -1;
  bool is_done = CreateDirectoryW(wide, NULL);
  int error = is_done ? 0 : (win_failed(), errno);
  free(wide);
  errno = error;
  return is_done ? 0 : -1;
}

static char *win_getcwd(char *unused, size_t size) {
  (void)unused, (void)size;
  DWORD room = GetCurrentDirectoryW(0, NULL);
  wchar_t *wide = malloc(((size_t)room + 1) * sizeof *wide);
  if (wide == NULL) out_of_memory();
  if (room == 0 || GetCurrentDirectoryW(room, wide) == 0) {
    free(wide);
    win_failed();
    return NULL;
  }
  char *path = path_from_wide(wide);
  free(wide);
  return path;
}

static char *win_realpath(const char *path, char *unused) {
  (void)unused;
  wchar_t *wide = wide_path(path);
  if (wide == NULL) return NULL;
  HANDLE file = CreateFileW(wide, FILE_READ_ATTRIBUTES, FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE, NULL, OPEN_EXISTING, FILE_FLAG_BACKUP_SEMANTICS, NULL);
  free(wide);
  if (file == INVALID_HANDLE_VALUE) {
    win_failed();
    return NULL;
  }
  wchar_t *full = malloc(32768 * sizeof *full);
  if (full == NULL) out_of_memory();
  DWORD size = GetFinalPathNameByHandleW(file, full, 32768, FILE_NAME_NORMALIZED);
  char *result = size == 0 || size >= 32768 ? NULL : path_from_wide(full);
  if (result == NULL) win_failed();
  free(full);
  CloseHandle(file);
  return result;
}

// Folders

enum { DT_UNKNOWN = 0, DT_DIR = 4, DT_REG = 8, DT_LNK = 10 };
struct dirent {
  unsigned char d_type;
  char *d_name;
};
typedef struct {
  HANDLE search;
  WIN32_FIND_DATAW next;
  bool has_next;
  struct dirent one;
} DIR;

static DIR *opendir(const char *path) {
  size_t length = strlen(path);
  char *pattern = malloc(length + 3);
  if (pattern == NULL) out_of_memory();
  memcpy(pattern, path, length);
  strcpy(pattern + length, length > 0 && (path[length - 1] == '/' || path[length - 1] == '\\') ? "*" : "/*");
  struct win_stat about;
  if (win_stat(path, &about) != 0 || (!S_ISDIR(about.st_mode) && (errno = ENOTDIR))) {
    int error = errno;
    free(pattern);
    errno = error;
    return NULL;
  }
  wchar_t *wide = wide_path(pattern);
  free(pattern);
  if (wide == NULL) return NULL;
  DIR *folder = calloc(1, sizeof *folder);
  if (folder == NULL) out_of_memory();
  folder->search = FindFirstFileW(wide, &folder->next);
  free(wide);
  folder->has_next = folder->search != INVALID_HANDLE_VALUE;
  // An empty drive has not even '.' in it.
  if (!folder->has_next && GetLastError() != ERROR_FILE_NOT_FOUND) {
    win_failed();
    free(folder);
    return NULL;
  }
  return folder;
}

static struct dirent *readdir(DIR *folder) {
  if (!folder->has_next) return NULL;
  WIN32_FIND_DATAW *found = &folder->next;
  bool is_link = (found->dwFileAttributes & FILE_ATTRIBUTE_REPARSE_POINT) != 0 &&
                 (found->dwReserved0 == IO_REPARSE_TAG_SYMLINK || found->dwReserved0 == IO_REPARSE_TAG_MOUNT_POINT);
  free(folder->one.d_name);
  folder->one.d_type = is_link ? DT_LNK : (found->dwFileAttributes & FILE_ATTRIBUTE_DIRECTORY) != 0 ? DT_DIR : DT_REG;
  folder->one.d_name = from_wide(found->cFileName);
  folder->has_next = FindNextFileW(folder->search, found);
  if (!folder->has_next && GetLastError() != ERROR_NO_MORE_FILES) win_failed();
  return &folder->one;
}

static void closedir(DIR *folder) {
  if (folder->search != INVALID_HANDLE_VALUE) FindClose(folder->search);
  free(folder->one.d_name);
  free(folder);
}

static char *joined_path(const char *folder, const char *name) {
  size_t length = strlen(folder), more = strlen(name);
  char *path = malloc(length + more + 2);
  if (path == NULL) out_of_memory();
  memcpy(path, folder, length);
  if (length > 0 && folder[length - 1] != '/' && folder[length - 1] != '\\') path[length++] = '/';
  memcpy(path + length, name, more + 1);
  return path;
}

// A file or a folder that nobody else can guess. The folder for them belongs to the user.
static int make_temporary(char *name, bool is_folder) {
  static const char letters[] = "abcdefghijklmnopqrstuvwxyz0123456789";
  char *end = name + strlen(name) - 6;
  for (int i = 0; i < 100; i++) {
    unsigned char random[6];
    if (win_getentropy(random, sizeof random) != 0) break;
    for (int k = 0; k < 6; k++) end[k] = letters[random[k] % 36];
    int file = is_folder ? win_mkdir(name, 0700) : win_open(name, _O_RDWR | _O_CREAT | _O_EXCL);
    if (file >= 0 || errno != EEXIST) return file;
  }
  return -1;
}
static char *win_mkdtemp(char *name) { return make_temporary(name, true) < 0 ? NULL : name; }
static int win_mkstemp(char *name) { return make_temporary(name, false); }

// Whether a name fits a pattern in which only '*' has a meaning. Windows doesn't tell large letters from small ones.
static bool fits_pattern(const wchar_t *name, const wchar_t *pattern) {
  const wchar_t *star = NULL, *from = NULL;
  while (*name != 0) {
    if (*pattern == L'*') star = pattern++, from = name;
    else if (CompareStringOrdinal(name, 1, pattern, 1, TRUE) == CSTR_EQUAL && *pattern != 0) name++, pattern++;
    else if (star != NULL) pattern = star + 1, name = ++from;
    else return false;
  }
  while (*pattern == L'*') pattern++;
  return *pattern == 0;
}

typedef struct {
  size_t gl_pathc;
  char **gl_pathv;
} glob_t;

static void add_found(glob_t *all, char *path) {
  if ((all->gl_pathc & (all->gl_pathc + 1)) == 0) {
    all->gl_pathv = realloc(all->gl_pathv, (all->gl_pathc + 1) * 2 * sizeof *all->gl_pathv);
    if (all->gl_pathv == NULL) out_of_memory();
  }
  all->gl_pathv[all->gl_pathc++] = path;
}

// `start` is a path without '*', and `rest` what still follows it.
static void find_matches(const char *start, const char *rest, glob_t *all) {
  size_t size = strcspn(rest, "/\\"), gap = strspn(rest + size, "/\\");
  char *part = strdup(rest);
  if (part == NULL) out_of_memory();
  part[size] = 0;
  const char *next = rest + size + gap;
  if (memchr(part, '*', size) == NULL) {
    part[size] = rest[size];
    part[size + gap] = 0;
    size_t length = strlen(start);
    char *path = malloc(length + size + gap + 1);
    if (path == NULL) out_of_memory();
    memcpy(path, start, length);
    memcpy(path + length, part, size + gap + 1);
    struct win_stat about;
    if (*next != 0) find_matches(path, next, all);
    else if (win_lstat(path, &about) == 0) add_found(all, path), path = NULL;
    free(path);
    free(part);
    return;
  }
  wchar_t *pattern = to_wide(part);
  DIR *folder = pattern == NULL ? NULL : opendir(*start == 0 ? "." : start);
  if (folder != NULL) {
    for (struct dirent *one; (one = readdir(folder)) != NULL;) {
      // As on other systems, a '*' at the start doesn't stand for a dot.
      if (one->d_name[0] == '.' && part[0] != '.') continue;
      if (strcmp(one->d_name, ".") == 0 || strcmp(one->d_name, "..") == 0) continue;
      wchar_t *name = to_wide(one->d_name);
      if (name != NULL && fits_pattern(name, pattern)) {
        char *path = joined_path(start, one->d_name);
        if (gap == 0) add_found(all, path);
        else {
          char *inside = joined_path(path, "/");
          inside[strlen(path) + 1] = 0;
          struct win_stat about;
          if (win_stat(path, &about) == 0 && S_ISDIR(about.st_mode)) {
            if (*next != 0) find_matches(inside, next, all);
            else add_found(all, inside), inside = NULL;
          }
          free(inside);
          free(path);
        }
      }
      free(name);
    }
    closedir(folder);
  }
  free(pattern);
  free(part);
}

static int by_path(const void *a, const void *b) { return strcmp(*(char *const *)a, *(char *const *)b); }

static int win_glob(const char *pattern, glob_t *all) {
  *all = (glob_t){0};
  find_matches("", pattern, all);
  if (all->gl_pathc > 1) qsort(all->gl_pathv, all->gl_pathc, sizeof *all->gl_pathv, by_path);
  return all->gl_pathc == 0;
}

static void globfree(glob_t *all) {
  for (size_t i = 0; i < all->gl_pathc; i++) free(all->gl_pathv[i]);
  free(all->gl_pathv);
}

// Closes a connection, of which there are none yet. A type can have room for one in any program.
void jez_net_drop(int64_t id) { (void)id; }

// The names that the other files use

#undef stat
#undef fstat
#undef lstat
#undef strerror_r
#undef gmtime_r
#undef getline
#define stat win_stat
#define fstat win_fstat
#define lstat win_lstat
#define open win_open
#define fopen win_fopen
#define pread win_pread
#define read win_read
#define write win_write
#define fchmod win_fchmod
#define rename win_rename
#define unlink win_unlink
#define rmdir win_rmdir
#define mkdir win_mkdir
#define getcwd win_getcwd
#define realpath win_realpath
#define mkdtemp win_mkdtemp
#define mkstemp win_mkstemp
#define getenv win_getenv
#define getentropy win_getentropy
#define strerror_r win_strerror_r
#define gmtime_r win_gmtime_r
#define getline win_getline
#define flockfile _lock_file
#define funlockfile _unlock_file
#define O_CLOEXEC _O_NOINHERIT
#define SIZE JEZ_SIZE  // a type of Windows
#define CLOCK_BOOTTIME CLOCK_MONOTONIC  // which also counts while the computer sleeps

