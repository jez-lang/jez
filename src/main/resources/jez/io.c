// Reads and writes files.

#include <errno.h>
#include <fcntl.h>
#ifndef _WIN32  // where 'windows.c' has all of this
#include <dirent.h>
#include <glob.h>
#include <pwd.h>
#include <sys/file.h>
#include <sys/stat.h>
#endif

// The number of the output that a path names, or -1. Linux would open the file behind it once more, with a place of its
// own, so that what the program prints and what it writes there would replace each other.
static int output_of(const char *name) {
  if (strcmp(name, "/dev/stdout") == 0 || strcmp(name, "/dev/fd/1") == 0) return STDOUT_FILENO;
  return strcmp(name, "/dev/stderr") == 0 || strcmp(name, "/dev/fd/2") == 0 ? STDERR_FILENO : -1;
}

// Returns NULL and sets `errno` if that fails.
static FILE *open_file(const Text *path, const char *mode) {
  char *name = copy_of(path);
  int output = mode[0] != 'r' && strlen(name) == (size_t)path->length ? output_of(name) : -1;
  if (output >= 0) {
    free(name);
    // What the program has printed before comes first.
    fflush(stdout);
    int same = dup(output);
    FILE *file = same < 0 ? NULL : fdopen(same, "wb");
    if (file == NULL && same >= 0) close(same);
    return file;
  }
  // A 0 inside the name would cut it short and could open another file.
  FILE *file = strlen(name) == (size_t)path->length ? fopen(name, mode) : (errno = ENOENT, NULL);
  int error = errno;
  free(name);
  errno = error;
  return file;
}

// Reads all that is left of a file, whose bytes the caller has to free. Returns 0, or the error.
static int read_rest(FILE *file, char **result, size_t *result_size) {
  size_t size = 0, capacity = 1 << 16;
  // One byte more than the file has, so that reading sees its end at once.
  struct stat about;
  if (fstat(fileno(file), &about) == 0 && S_ISREG(about.st_mode) && about.st_size > 0) capacity = (size_t)about.st_size + 1;
  char *bytes = malloc(capacity);
  if (bytes == NULL) out_of_memory();
  size_t count;
  while ((count = fread(bytes + size, 1, capacity - size, file)) > 0) {
    size += count;
    if (size == capacity) {
      capacity *= 2;
      bytes = realloc(bytes, capacity);
      if (bytes == NULL) out_of_memory();
    }
  }
  int error = ferror(file) ? errno : 0;
  if (error != 0) {
    free(bytes);
    return error;
  }
  *result = bytes;
  *result_size = size;
  return 0;
}

static int read_file(const Text *path, char **result, size_t *result_size) {
  FILE *file = open_file(path, "rb");
  if (file == NULL) return errno;
  int error = read_rest(file, result, result_size);
  fclose(file);
  return error;
}

static Text *reason_of(int error) {
  char reason[256];
  if (strerror_r(error, reason, sizeof reason) != 0) snprintf(reason, sizeof reason, "error %d", error);
  return text_of(reason, (int64_t)strlen(reason));
}

typedef struct {
  const Text *path;
  char *bytes;
  size_t size;
  int error;
} Reading;

static void do_read(void *data) {
  Reading *reading = data;
  reading->error = read_file(reading->path, &reading->bytes, &reading->size);
}

typedef struct {
  const Text *path;
  const char *bytes;
  size_t size;
  bool adds;
  int error;
} Writing;

static void do_write(void *data) {
  Writing *writing = data;
  FILE *file = open_file(writing->path, writing->adds ? "ab" : "wb");
  if (file == NULL) {
    writing->error = errno;
    return;
  }
  writing->error = fwrite(writing->bytes, 1, writing->size, file) < writing->size ? errno : 0;
  // The last part is only written now, so this can fail too.
  if (fclose(file) != 0 && writing->error == 0) writing->error = errno;
}

// These two return an empty text, or what went wrong.

Text *jez_file_write_bytes(const Text *path, const Array *bytes, bool adds) {
  Writing writing = {path, (const char *)(bytes + 1), (size_t)bytes->length, adds, 0};
  block(do_write, &writing);
  return writing.error == 0 ? text_of("", 0) : reason_of(writing.error);
}

// What has been read stays in `read_bytes` until `jez_file_text` or `jez_file_bytes` takes it.
Text *jez_file_read(const Text *path, bool is_text) {
  Reading reading = {.path = path};
  block(do_read, &reading);
  if (reading.error != 0) return reason_of(reading.error);
  Own *mine = own;
  mine->read_bytes = reading.bytes;
  mine->read_size = reading.size;
  const char *problem = mine->read_size > INT32_MAX ? "it has more than 2147483647 bytes"
                        : is_text && !is_utf8((const unsigned char *)mine->read_bytes, (int32_t)mine->read_size) ? "it is not text in UTF-8" : "";
  if (*problem != 0) free(mine->read_bytes);
  return text_of(problem, (int64_t)strlen(problem));
}

Text *jez_file_write(const Text *path, const Text *text, bool adds) {
  Writing writing = {path, text->bytes, (size_t)text->length, adds, 0};
  block(do_write, &writing);
  return writing.error == 0 ? text_of("", 0) : reason_of(writing.error);
}

int32_t jez_file_size(void) { return (int32_t)own->read_size; }

void jez_file_bytes(Array *to) {
  Own *mine = own;
  memcpy(to + 1, mine->read_bytes, mine->read_size);
  free(mine->read_bytes);
  mine->read_bytes = NULL;
}

Text *jez_file_text(void) {
  Own *mine = own;
  Text *text = text_of(mine->read_bytes, (int64_t)mine->read_size);
  free(mine->read_bytes);
  mine->read_bytes = NULL;
  return text;
}

// Reading in parts. Each call opens the file and closes it again, so nothing has
// to be cleaned up if the work ends early.

// Lies in an Array[Long] of 'library.jez'.
typedef struct {
  int64_t device, node;  // tell whether it is still the same file
  int64_t size, at;
  int64_t is_whole;      // all of it waits in `read_bytes`, because it is small or no file on a disk
} Source;

typedef struct {
  const Text *path;
  Source *source;
  char *to;     // for a whole file, `do_open` makes it
  size_t size;
  int error;
  const char *problem;
  bool in_parts;
} PartReading;

static void do_open(void *data) {
  PartReading *reading = data;
  FILE *file = open_file(reading->path, "rb");
  struct stat about;
  if (file == NULL || fstat(fileno(file), &about) != 0) reading->error = errno;
  else if (S_ISDIR(about.st_mode)) reading->error = EISDIR;
  else if (reading->in_parts && !S_ISREG(about.st_mode)) reading->problem = "only a file on a disk can be read in chunks";
  else {
    bool is_whole = !S_ISREG(about.st_mode) || about.st_size <= 1 << 18;
    *reading->source = (Source){(int64_t)about.st_dev, (int64_t)about.st_ino, (int64_t)about.st_size, 0, is_whole};
    if (is_whole) reading->error = read_rest(file, &reading->to, &reading->size);
  }
  if (file != NULL) fclose(file);
}

static void do_read_part(void *data) {
  PartReading *reading = data;
  Source *source = reading->source;
  FILE *file = open_file(reading->path, "rb");
  struct stat about;
  if (file == NULL || fstat(fileno(file), &about) != 0) {
    reading->error = errno;
    if (file != NULL) fclose(file);
    return;
  }
  if (source->device != (int64_t)about.st_dev || source->node != (int64_t)about.st_ino) {
    reading->problem = "another file has replaced it in the meantime";
  } else {
    size_t done = 0;
    while (done < reading->size) {
      ssize_t count = pread(fileno(file), reading->to + done, reading->size - done, (off_t)(source->at + (int64_t)done));
      if (count < 0 && errno == EINTR) continue;
      if (count < 0) reading->error = errno;
      if (count == 0) reading->problem = "it has become shorter in the meantime";
      if (count <= 0) break;
      done += (size_t)count;
    }
    source->at += (int64_t)done;
  }
  fclose(file);
}

static Text *problem_of(const PartReading *reading) {
  if (reading->error != 0) return reason_of(reading->error);
  return reading->problem != NULL ? text_of(reading->problem, (int64_t)strlen(reading->problem)) : text_of("", 0);
}

// These two return an empty text, or what went wrong.

// `in_parts` rejects what can only be read at once.
Text *jez_file_open(const Text *path, bool in_parts, Array *state) {
  Source *source = (Source *)(state + 1);
  PartReading opening = {.path = path, .source = source, .in_parts = in_parts};
  block(do_open, &opening);
  if (opening.error != 0 || opening.problem != NULL || !source->is_whole) return problem_of(&opening);
  if (opening.size > INT32_MAX) {
    free(opening.to);
    opening.problem = "it has more than 2147483647 bytes, and is not a file on a disk";
    return problem_of(&opening);
  }
  Own *mine = own;
  mine->read_bytes = opening.to;
  mine->read_size = opening.size;
  source->size = source->at = (int64_t)opening.size;
  return problem_of(&opening);
}

// Fills an array with `kept` bytes from another one and the next bytes of the file.
Text *jez_file_part(const Text *path, Array *state, const Array *from, int32_t start, int32_t kept, Array *to) {
  char *bytes = (char *)(to + 1);
  memcpy(bytes, (const char *)(from + 1) + start, (size_t)kept);
  PartReading reading = {.path = path, .source = (Source *)(state + 1), .to = bytes + kept, .size = (size_t)(to->length - kept)};
  if (reading.size > 0) block(do_read_part, &reading);
  return problem_of(&reading);
}

// Writing a file that only gets its name once all of it is there.

enum { DRAFT_ENDING = 14 };

// The files that are not complete yet. If the work that writes one is cancelled, or
// the program stops, they are deleted. `writer` is a `Fiber`, or NULL outside of one.
typedef struct Draft {
  struct Draft *next;
  const void *writer;
  char *path;
  bool is_folder;
} Draft;

static pthread_mutex_t drafts_lock = PTHREAD_MUTEX_INITIALIZER;
static Draft *_Atomic drafts;

static const void *this_writer(void) {
#ifdef JEZ_THREADS
  return own->worker == NULL ? NULL : own->worker->current;
#else
  return NULL;
#endif
}

// Deletes a folder with everything in it. `parent` is an open folder, or AT_FDCWD. Links are only deleted
// themselves, also if something puts them there in the meantime. Returns 0, or the first error.
#ifdef _WIN32
#define AT_FDCWD -1
static int delete_folder(int parent, const char *name) {
  struct stat about;
  if (lstat(name, &about) != 0) return errno;
  if (!S_ISDIR(about.st_mode)) return ENOTDIR;
  DIR *folder = opendir(name);
  if (folder == NULL) return errno;
  int first = 0;
  for (struct dirent *one; first == 0 && (one = readdir(folder)) != NULL;) {
    if (strcmp(one->d_name, ".") == 0 || strcmp(one->d_name, "..") == 0) continue;
    char *path = joined_path(name, one->d_name);
    int error = one->d_type == DT_DIR ? delete_folder(parent, path) : unlink(path) != 0 ? errno : 0;
    if (error != 0 && error != ENOENT) first = error;
    free(path);
  }
  closedir(folder);
  if (first == 0 && rmdir(name) != 0) first = errno;
  return first;
}
#else
static int delete_folder(int parent, const char *name) {
  int file = openat(parent, name, O_RDONLY | O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC);
  if (file < 0) return errno;
  DIR *folder = fdopendir(file);
  if (folder == NULL) {
    int error = errno;
    close(file);
    return error;
  }
  int first = 0;
  bool goes_on = true;
  // Some systems skip names while others are deleted, so this starts again until nothing is left.
  while (goes_on && first == 0) {
    goes_on = false;
    rewinddir(folder);
    for (struct dirent *one; first == 0 && (one = readdir(folder)) != NULL;) {
      if (strcmp(one->d_name, ".") == 0 || strcmp(one->d_name, "..") == 0) continue;
      struct stat about;
      int error = fstatat(dirfd(folder), one->d_name, &about, AT_SYMLINK_NOFOLLOW) != 0 ? errno
                  : S_ISDIR(about.st_mode) ? delete_folder(dirfd(folder), one->d_name)
                  : unlinkat(dirfd(folder), one->d_name, 0) != 0 ? errno : 0;
      // Somebody else can have deleted it.
      if (error != 0 && error != ENOENT) first = error;
      goes_on = true;
    }
  }
  closedir(folder);
  if (first == 0 && unlinkat(parent, name, AT_REMOVEDIR) != 0) first = errno;
  return first;
}
#endif

static void delete_draft(const Draft *draft) {
  if (draft->is_folder) delete_folder(AT_FDCWD, draft->path);
  else unlink(draft->path);
}

static void delete_all_drafts(void) {
  pthread_mutex_lock(&drafts_lock);
  for (Draft *draft = drafts; draft != NULL; draft = draft->next) delete_draft(draft);
  pthread_mutex_unlock(&drafts_lock);
}

static void remember_draft(const char *path, bool is_folder) {
  Draft *draft = malloc(sizeof *draft);
  if (draft == NULL) out_of_memory();
  *draft = (Draft){.writer = this_writer(), .path = strdup(path), .is_folder = is_folder};
  if (draft->path == NULL) out_of_memory();
  static bool is_ready = false;
  pthread_mutex_lock(&drafts_lock);
  if (!is_ready) atexit(delete_all_drafts);
  is_ready = true;
  draft->next = drafts;
  drafts = draft;
  pthread_mutex_unlock(&drafts_lock);
}

// Forgets the one with this path, or deletes all of a writer if `path` is NULL.
static void end_drafts(const void *writer, const char *path) {
  pthread_mutex_lock(&drafts_lock);
  Draft *kept = NULL, *next;
  for (Draft *draft = drafts; draft != NULL; draft = next) {
    next = draft->next;
    if (path != NULL ? strcmp(draft->path, path) == 0 : draft->writer == writer) {
      if (path == NULL) delete_draft(draft);
      free(draft->path);
      free(draft);
    } else {
      draft->next = kept;
      kept = draft;
    }
  }
  drafts = kept;
  pthread_mutex_unlock(&drafts_lock);
}

#ifdef JEZ_THREADS
static void delete_drafts(const void *writer) {
  if (drafts != NULL) end_drafts(writer, NULL);
}
#endif

// Creates an empty file next to the one that it will replace, and returns its
// path, or what went wrong. `state` has the error, and 1 or 2 to write to the path itself.
// With 1, that has to happen at once, because whoever reads it sees an end after each time.
Text *jez_file_draft(const Text *path, Array *state) {
  int64_t *result = (int64_t *)(state + 1);
  result[0] = result[1] = 0;
  char *name = copy_of(path);
  struct stat about;
  bool exists = strlen(name) == (size_t)path->length && stat(name, &about) == 0;
  if (strlen(name) != (size_t)path->length) result[0] = ENOENT;
  else if (exists && S_ISDIR(about.st_mode)) result[0] = EISDIR;
  else if (exists && strncmp(name, "/dev/", 5) == 0) result[1] = 2;
  else if (exists && !S_ISREG(about.st_mode)) result[1] = 1;
  if (result[0] != 0 || result[1] != 0) {
    free(name);
    // What the program has printed before comes first, if this is the same place.
    if (result[1] != 0) fflush(stdout);
    return result[0] != 0 ? reason_of((int)result[0]) : text_of(path->bytes, path->length);
  }
  // A link stays, and the file that it leads to is replaced.
  struct stat link;
  if (exists && lstat(name, &link) == 0 && S_ISLNK(link.st_mode)) {
    char *real = realpath(name, NULL);
    if (real != NULL && is_utf8((const unsigned char *)real, (int32_t)strlen(real))) {
      free(name);
      name = real;
    } else free(real);
  }
  size_t length = strlen(name);
  char *draft = malloc(length + DRAFT_ENDING + 1);
  if (draft == NULL) out_of_memory();
  memcpy(draft, name, length);
  struct timespec now;
  clock_gettime(CLOCK_REALTIME, &now);
  uint32_t number = (uint32_t)now.tv_nsec ^ (uint32_t)getpid() << 12 ^ (uint32_t)(uintptr_t)own;
  int file;
  do snprintf(draft + length, DRAFT_ENDING + 1, ".part-%08x", number++);
  while ((file = open(draft, O_WRONLY | O_CREAT | O_EXCL | O_CLOEXEC, 0666)) < 0 && errno == EEXIST);
  if (file < 0) result[0] = errno;
  else {
    if (exists) fchmod(file, about.st_mode & 07777);
    close(file);
    remember_draft(draft, false);
  }
  Text *made = file < 0 ? reason_of((int)result[0]) : text_of(draft, (int64_t)(length + DRAFT_ENDING));
  free(draft);
  free(name);
  return made;
}

// Gives the file its name, or deletes it. Returns an empty text, or what went wrong.
Text *jez_file_finish(const Text *draft, bool is_right) {
  char *from = copy_of(draft), *to = copy_of(draft);
  to[draft->length - DRAFT_ENDING] = 0;
  int error = is_right && rename(from, to) != 0 ? errno : 0;
  if (!is_right || error != 0) unlink(from);
  end_drafts(NULL, from);
  free(from);
  free(to);
  return error == 0 ? text_of("", 0) : reason_of(error);
}

typedef struct {
  const Text *path;
  const Array *texts;
  int error;
} TextsWriting;

static void do_write_texts(void *data) {
  TextsWriting *writing = data;
  FILE *file = open_file(writing->path, "ab");
  if (file == NULL) {
    writing->error = errno;
    return;
  }
  Text *const *texts = (Text *const *)(writing->texts + 1);
  for (int32_t i = 0; i < writing->texts->length && writing->error == 0; i++)
    if (fwrite(texts[i]->bytes, 1, (size_t)texts[i]->length, file) < (size_t)texts[i]->length) writing->error = errno;
  if (fclose(file) != 0 && writing->error == 0) writing->error = errno;
}

// Adds texts to the end of a file.
Text *jez_file_write_texts(const Text *path, const Array *texts) {
  TextsWriting writing = {path, texts, 0};
  block(do_write_texts, &writing);
  return writing.error == 0 ? text_of("", 0) : reason_of(writing.error);
}

// Finds the files that a path with '*' stands for.

typedef struct {
  const Text *path;
  int64_t *state;  // the paths, how many there are, and whether all of them are texts
} Matching;

static void do_match(void *data) {
  Matching *matching = data;
  char *path = copy_of(matching->path), **found = NULL;
  size_t count = 0;
  struct stat about;
  if (strchr(path, '*') == NULL || stat(path, &about) == 0) {
    found = malloc(sizeof *found);
    if (found == NULL) out_of_memory();
    found[count++] = path;
  } else {
#ifdef _WIN32
    glob_t all;
    if (win_glob(path, &all) == 0) {
#else
    // Only '*' has a meaning.
    char *pattern = malloc(strlen(path) * 2 + 1), *to = pattern;
    if (pattern == NULL) out_of_memory();
    for (const char *at = path; *at != 0; at++) {
      if (*at == '?' || *at == '[' || *at == '\\') *to++ = '\\';
      *to++ = *at;
    }
    *to = 0;
    glob_t all;
    int status = glob(pattern, 0, NULL, &all);
    free(pattern);
    if (status == 0) {
#endif
      found = malloc((all.gl_pathc + 1) * sizeof *found);
      if (found == NULL) out_of_memory();
      for (; count < all.gl_pathc; count++) {
        found[count] = strdup(all.gl_pathv[count]);
        if (found[count] == NULL) out_of_memory();
        if (!is_utf8((const unsigned char *)found[count], (int32_t)strlen(found[count]))) matching->state[2] = 0;
      }
    }
    globfree(&all);
    free(path);
  }
  matching->state[0] = (int64_t)(intptr_t)found;
  matching->state[1] = (int64_t)count;
}

// Returns how many there are, or -1 if one of them has a name that isn't a text.
int32_t jez_file_match(const Text *path, Array *state) {
  Matching matching = {path, (int64_t *)(state + 1)};
  matching.state[2] = 1;
  block(do_match, &matching);
  return matching.state[2] ? (int32_t)matching.state[1] : -1;
}

Text *jez_file_matched(Array *state, int32_t index) {
  char **found = (char **)(intptr_t)((int64_t *)(state + 1))[0];
  return text_of(found[index], (int64_t)strlen(found[index]));
}

void jez_file_match_end(Array *state) {
  int64_t *all = (int64_t *)(state + 1);
  char **found = (char **)(intptr_t)all[0];
  for (int64_t i = 0; i < all[1]; i++) free(found[i]);
  free(found);
}

// Paths and folders

// Returns NULL and sets `errno` if the path has a 0 in it, which would cut it short.
static char *name_of(const Text *path) {
  char *name = copy_of(path);
  if (strlen(name) == (size_t)path->length) return name;
  free(name);
  errno = ENOENT;
  return NULL;
}

static Text *result_of(int error) { return error == 0 ? text_of("", 0) : reason_of(error); }

// Puts '/' where Windows has '\'.
static void make_plain(char *path, size_t length) {
#ifdef _WIN32
  for (size_t i = 0; i < length; i++)
    if (path[i] == '\\') path[i] = '/';
#else
  (void)path, (void)length;
#endif
}

// How many bytes at the start of a path say where it counts from, and not which names it has.
static int32_t path_start(const Text *path) {
  const char *at = path->bytes;
#ifdef _WIN32
#define IS_GAP(c) ((c) == '/' || (c) == '\\')
  if (path->length >= 2 && at[1] == ':' && ((at[0] | 32) >= 'a' && (at[0] | 32) <= 'z')) return path->length > 2 && IS_GAP(at[2]) ? 3 : 2;
  // Another computer and one of its folders, as in '//server/files'.
  if (path->length > 2 && IS_GAP(at[0]) && IS_GAP(at[1]) && !IS_GAP(at[2])) {
    int32_t end = 2;
    while (end < path->length && !IS_GAP(at[end])) end++;
    if (end < path->length) end++;
    while (end < path->length && !IS_GAP(at[end])) end++;
    return end < path->length ? end + 1 : end;
  }
  return path->length > 0 && IS_GAP(at[0]);
#else
  return path->length > 0 && at[0] == '/';
#endif
}

// A part of a path as jez writes it.
static Text *plain_path(const char *bytes, int32_t length) {
  Text *text = text_of(bytes, length);
  make_plain(text->bytes, (size_t)length);
  return text;
}

Text *jez_path_start(const Text *path) {
  Text *start = plain_path(path->bytes, path_start(path));
#ifdef _WIN32
  if (start->length >= 2 && start->bytes[1] == ':' && start->bytes[0] >= 'a') start->bytes[0] = (char)(start->bytes[0] - 32);
#endif
  return start;
}

Text *jez_path_rest(const Text *path) {
  int32_t start = path_start(path);
  return plain_path(path->bytes + start, path->length - start);
}

Text *jez_path_known(bool is_home, Array *found) {
  char *text = NULL;
  errno = ENOENT;
  if (is_home) {
#ifdef _WIN32
    const char *home = getenv("USERPROFILE");
#else
    const char *home = getenv("HOME");
    struct passwd user, *known = NULL;
    char space[4096];
    if ((home == NULL || *home == 0) && getpwuid_r(getuid(), &user, space, sizeof space, &known) == 0 && known != NULL) home = known->pw_dir;
#endif
    if (home != NULL && *home != 0) text = strdup(home);
    if (text != NULL) make_plain(text, strlen(text));
  } else text = getcwd(NULL, 0);
  int error = text == NULL ? errno : is_utf8((const unsigned char *)text, (int32_t)strlen(text)) ? 0 : EILSEQ;
  *(int64_t *)(found + 1) = error;
  Text *result = error == 0 ? text_of(text, (int64_t)strlen(text)) : reason_of(error);
  free(text);
  return result;
}

enum { IS_FILE = 0, IS_FOLDER = 1, IS_LINK = 2, IS_OTHER = 3 };
static char kind_of(mode_t mode) { return S_ISREG(mode) ? IS_FILE : S_ISDIR(mode) ? IS_FOLDER : S_ISLNK(mode) ? IS_LINK : IS_OTHER; }

// What the functions below need and give, for `block`.
typedef struct {
  char *name, *other;
  bool is_folder, is_deep;
  int error;
  struct stat about;
  char **names;  // each with its kind in front
  size_t count;
  bool is_text, was_reading;
} PathWork;

static void do_info(void *data) {
  PathWork *work = data;
  if ((work->is_deep ? stat(work->name, &work->about) : lstat(work->name, &work->about)) != 0) work->error = errno;
}

Text *jez_path_info(const Text *path, bool follows, Array *to) {
  PathWork work = {.name = name_of(path), .is_deep = follows};
  if (work.name == NULL) return reason_of(ENOENT);
  block(do_info, &work);
  free(work.name);
  if (work.error != 0) return reason_of(work.error);
#ifdef __APPLE__
  struct timespec time = work.about.st_mtimespec;
#else
  struct timespec time = work.about.st_mtim;
#endif
  int64_t *all = (int64_t *)(to + 1);
  all[0] = kind_of(work.about.st_mode);
  all[1] = (int64_t)work.about.st_size;
  all[2] = (int64_t)time.tv_sec;
  all[3] = (int64_t)time.tv_nsec;
  all[4] = work.about.st_mode & 07777;
  return text_of("", 0);
}

static void do_delete(void *data) {
  PathWork *work = data;
  struct stat about;
  if (lstat(work->name, &about) != 0) work->error = errno;
  else if (!work->is_folder) work->error = S_ISDIR(about.st_mode) ? EISDIR : unlink(work->name) != 0 ? errno : 0;
  else if (!S_ISDIR(about.st_mode)) work->error = ENOTDIR;
  else if (work->is_deep) work->error = delete_folder(AT_FDCWD, work->name);
  else if (rmdir(work->name) != 0) work->error = errno;
}

Text *jez_path_delete(const Text *path, bool is_folder, bool is_deep) {
  PathWork work = {.name = name_of(path), .is_folder = is_folder, .is_deep = is_deep};
  if (work.name == NULL) return reason_of(ENOENT);
  block(do_delete, &work);
  free(work.name);
  return result_of(work.error);
}

static void do_allow(void *data) {
  PathWork *work = data;
  if (chmod(work->name, (mode_t)work->count) != 0) work->error = errno;
}

Text *jez_path_allow(const Text *path, int32_t permissions) {
  PathWork work = {.name = name_of(path), .count = (size_t)permissions};
  if (work.name == NULL) return reason_of(ENOENT);
  block(do_allow, &work);
  free(work.name);
  return result_of(work.error);
}

// A lock belongs to an open file, so two `Future`s can't have the same one either. `count` gets the file plus 1, or 0
// if something else has the lock.
static void do_lock(void *data) {
  PathWork *work = data;
  int file = open(work->name, O_RDWR | O_CREAT | O_CLOEXEC, 0666);
  // Whoever can only read the file can still lock it.
  if (file < 0 && (errno == EACCES || errno == EROFS)) file = open(work->name, O_RDONLY | O_CLOEXEC);
  if (file < 0) {
    work->error = errno;
    return;
  }
  int result;
  do result = flock(file, LOCK_EX | LOCK_NB);
  while (result != 0 && errno == EINTR);
  if (result == 0) work->count = (size_t)file + 1;
  else {
    if (errno != EWOULDBLOCK) work->error = errno;
    close(file);
  }
}

Text *jez_file_lock(const Text *path, Array *state) {
  PathWork work = {.name = name_of(path)};
  if (work.name == NULL) return reason_of(ENOENT);
  block(do_lock, &work);
  free(work.name);
  *(int64_t *)(state + 1) = (int64_t)work.count - 1;
  return result_of(work.error);
}

void jez_file_unlock(int64_t id) { close((int)id); }

static void do_move(void *data) {
  PathWork *work = data;
  struct stat about;
  if (lstat(work->name, &about) != 0) work->error = errno;
  else if (S_ISDIR(about.st_mode) != work->is_folder) work->error = work->is_folder ? ENOTDIR : EISDIR;
  else if (rename(work->name, work->other) != 0) work->error = errno;
}

Text *jez_path_move(const Text *from, const Text *to, bool is_folder) {
  PathWork work = {.name = name_of(from), .other = name_of(to), .is_folder = is_folder, .error = ENOENT};
  if (work.name != NULL && work.other != NULL) {
    work.error = 0;
    block(do_move, &work);
  }
  free(work.name);
  free(work.other);
  return result_of(work.error);
}

static void do_create_folder(void *data) {
  PathWork *work = data;
  struct stat about;
  // The ones above it first. Each of them can exist, also if somebody else creates it now.
  for (char *at = work->name + (*work->name == '/'); work->error == 0; at++) {
    if (*at != '/' && *at != 0) continue;
    char end = *at;
    *at = 0;
    if (*work->name != 0 && mkdir(work->name, 0777) != 0) {
      int error = errno;
      if (stat(work->name, &about) != 0) work->error = error;
      else if (!S_ISDIR(about.st_mode)) work->error = end == 0 ? EEXIST : ENOTDIR;
    }
    *at = end;
    if (end == 0) break;
  }
}

Text *jez_folder_create(const Text *path) {
  PathWork work = {.name = name_of(path)};
  if (work.name == NULL || *work.name == 0) {
    free(work.name);
    return reason_of(ENOENT);
  }
  block(do_create_folder, &work);
  free(work.name);
  return result_of(work.error);
}

static int by_name(const void *a, const void *b) { return strcmp(*(char *const *)a + 1, *(char *const *)b + 1); }

static void do_read_folder(void *data) {
  PathWork *work = data;
  DIR *folder = opendir(*work->name == 0 ? "." : work->name);
  if (folder == NULL) {
    work->error = errno;
    return;
  }
  size_t room = 0;
  for (;;) {
    errno = 0;
    struct dirent *one = readdir(folder);
    if (one == NULL) {
      work->error = errno;
      break;
    }
    if (strcmp(one->d_name, ".") == 0 || strcmp(one->d_name, "..") == 0) continue;
    size_t length = strlen(one->d_name);
    char kind = one->d_type == DT_REG ? IS_FILE : one->d_type == DT_DIR ? IS_FOLDER : one->d_type == DT_LNK ? IS_LINK : IS_OTHER;
#ifndef _WIN32
    if (one->d_type == DT_UNKNOWN) {
      struct stat about;
      if (fstatat(dirfd(folder), one->d_name, &about, AT_SYMLINK_NOFOLLOW) != 0) continue;
      kind = kind_of(about.st_mode);
    }
#endif
    if (work->count == room) {
      room = room == 0 ? 16 : room * 2;
      work->names = realloc(work->names, room * sizeof *work->names);
      if (work->names == NULL) out_of_memory();
    }
    char *name = malloc(length + 2);
    if (name == NULL) out_of_memory();
    name[0] = kind;
    memcpy(name + 1, one->d_name, length + 1);
    work->names[work->count++] = name;
    if (!is_utf8((const unsigned char *)one->d_name, (int32_t)length)) work->is_text = false;
  }
  closedir(folder);
  if (work->count > 1) qsort(work->names, work->count, sizeof *work->names, by_name);
}

static void free_names(char **names, size_t count) {
  for (size_t i = 0; i < count; i++) free(names[i]);
  free(names);
}

Text *jez_folder_read(const Text *path, Array *found) {
  PathWork work = {.name = name_of(path), .is_text = true};
  if (work.name == NULL) return reason_of(ENOENT);
  if (*work.name == 0) work.error = ENOENT;
  else block(do_read_folder, &work);
  free(work.name);
  const char *problem = work.count > INT32_MAX ? "it has too many entries" : !work.is_text ? "a name in it is not text in UTF-8" : NULL;
  if (work.error != 0 || problem != NULL) {
    free_names(work.names, work.count);
    return work.error != 0 ? reason_of(work.error) : text_of(problem, (int64_t)strlen(problem));
  }
  int64_t *state = (int64_t *)(found + 1);
  state[0] = (int64_t)(intptr_t)work.names;
  state[1] = (int64_t)work.count;
  return text_of("", 0);
}

static const char *name_at(const Array *found, int32_t index) { return ((char **)(intptr_t)*(const int64_t *)(found + 1))[index]; }

Text *jez_folder_name(const Array *found, int32_t index) {
  const char *name = name_at(found, index) + 1;
  return text_of(name, (int64_t)strlen(name));
}

int64_t jez_folder_kind(const Array *found, int32_t index) { return name_at(found, index)[0]; }

void jez_folder_end(Array *found) {
  int64_t *state = (int64_t *)(found + 1);
  free_names((char **)(intptr_t)state[0], (size_t)state[1]);
  state[0] = state[1] = 0;
}

// Creates a file or a folder that only this user can read. It is deleted like a draft.
Text *jez_path_temporary(bool is_folder, Array *state) {
#ifdef _WIN32
  const char *place = getenv("TEMP");
#else
  const char *place = getenv("TMPDIR");
#endif
  if (place == NULL || *place == 0 || !is_utf8((const unsigned char *)place, (int32_t)strlen(place))) place = "/tmp";
  size_t length = strlen(place);
  char *name = malloc(length + 16);
  if (name == NULL) out_of_memory();
  snprintf(name, length + 16, "%s%sjez-XXXXXX", place, place[length - 1] == '/' ? "" : "/");
  make_plain(name, strlen(name));
  int file = is_folder ? (mkdtemp(name) == NULL ? -1 : 0) : mkstemp(name);
  int error = file < 0 ? errno : 0;
  if (error == 0) {
    if (!is_folder) close(file);
    remember_draft(name, is_folder);
  }
  *(int64_t *)(state + 1) = error;
  Text *made = error == 0 ? text_of(name, (int64_t)strlen(name)) : reason_of(error);
  free(name);
  return made;
}

static void do_forget(void *data) {
  PathWork *work = data;
  // The work can have replaced one by the other.
  if (unlink(work->name) != 0) delete_folder(AT_FDCWD, work->name);
#ifdef _WIN32
  // A scanner for viruses can still read a new file. Until it is done, the file stays, and so does its folder.
  struct stat about;
  for (int i = 0; i < 100 && lstat(work->name, &about) == 0; i++) {
    Sleep(20);
    if (unlink(work->name) != 0) delete_folder(AT_FDCWD, work->name);
  }
#endif
}

void jez_path_forget(const Text *path) {
  PathWork work = {.name = copy_of(path)};
  block(do_forget, &work);
  end_drafts(NULL, work.name);
  free(work.name);
}

static void do_copy(void *data) {
  PathWork *work = data;
  int from = open(work->name, O_RDONLY | O_CLOEXEC);
  struct stat about;
  work->was_reading = true;
  if (from < 0 || fstat(from, &about) != 0) work->error = errno;
  else if (S_ISDIR(about.st_mode)) work->error = EISDIR;
  if (work->error == 0) {
    char *bytes = malloc(1 << 17);
    if (bytes == NULL) out_of_memory();
    int to = open(work->other, O_WRONLY | O_CLOEXEC);
    if (to < 0) {
      work->error = errno;
      work->was_reading = false;
    }
    while (work->error == 0) {
      ssize_t count = read(from, bytes, 1 << 17);
      if (count < 0 && errno == EINTR) continue;
      if (count < 0) work->error = errno;
      if (count <= 0) break;
      for (ssize_t done = 0; done < count && work->error == 0;) {
        ssize_t written = write(to, bytes + done, (size_t)(count - done));
        if (written >= 0) done += written;
        else if (errno != EINTR) {
          work->error = errno;
          work->was_reading = false;
        }
      }
    }
    if (to >= 0 && work->error == 0 && S_ISREG(about.st_mode) && work->is_deep) fchmod(to, about.st_mode & 07777);
    if (to >= 0 && close(to) != 0 && work->error == 0) {
      work->error = errno;
      work->was_reading = false;
    }
    free(bytes);
  }
  if (from >= 0) close(from);
}

Text *jez_file_copy(const Text *from, const Text *to, Array *state) {
  // The permissions only count for a real file, and not for something like /dev/stdout.
  PathWork work = {.name = name_of(from), .other = copy_of(to), .is_deep = to->length < 5 || memcmp(to->bytes, "/dev/", 5) != 0};
  if (work.name == NULL) {
    work.error = ENOENT;
    work.was_reading = true;
  } else block(do_copy, &work);
  free(work.name);
  free(work.other);
  if (work.error != 0 && work.was_reading) *(int64_t *)(state + 1) = 1;
  return result_of(work.error);
}
