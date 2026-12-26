// Runs other programs, for 'process.jez'.

#include <spawn.h>
#include <sys/wait.h>

extern char **environ;

#ifndef __APPLE__
// The headers only have these with _GNU_SOURCE.
int pipe2(int files[2], int flags);
int posix_spawn_file_actions_addchdir_np(posix_spawn_file_actions_t *files, const char *folder);
#endif

struct Child {
  Child *next;        // of those that still run
  pid_t pid;
  int users;          // the socket, and the thread that waits for the end
  bool is_done;       // Then the number can belong to another process.
  int32_t status;     // or the number of the signal that ended it, below 0
  int end;            // is closed when it is done, so that who reads the other side sees that
};

static struct {
  pthread_mutex_t lock;
  Child *first;
  bool is_ready;
} children = {.lock = PTHREAD_MUTEX_INITIALIZER};

static void kill_children(void) {
  pthread_mutex_lock(&children.lock);
  for (Child *child = children.first; child != NULL; child = child->next)
    if (!child->is_done) kill(child->pid, SIGKILL);
  pthread_mutex_unlock(&children.lock);
}

// Needs the lock.
static void end_child_use(Child *child) {
  if (--child->users == 0) free(child);
}

static void leave_child(Child *child) {
  pthread_mutex_lock(&children.lock);
  if (!child->is_done) kill(child->pid, SIGKILL);
  end_child_use(child);
  pthread_mutex_unlock(&children.lock);
}

static void *wait_for_child(void *data) {
  Child *child = data;
  siginfo_t info;
  // Until `waitpid`, the number belongs to this process, so that nothing kills another one.
  while (waitid(P_PID, (id_t)child->pid, &info, WEXITED | WNOWAIT) != 0 && errno == EINTR);
  pthread_mutex_lock(&children.lock);
  int status = 0;
  pid_t found;
  do found = waitpid(child->pid, &status, 0);
  while (found < 0 && errno == EINTR);
  child->is_done = true;
  child->status = found < 0 ? 127 : WIFSIGNALED(status) ? -WTERMSIG(status) : WEXITSTATUS(status);
  Child **at = &children.first;
  while (*at != child) at = &(*at)->next;
  *at = child->next;
  int end = child->end;
  end_child_use(child);
  pthread_mutex_unlock(&children.lock);
  close(end);
  return NULL;
}

// Two ends of a pipe that other programs don't get, and that are none of the first three files.
static int new_pipe(int files[2]) {
#ifdef __APPLE__
  if (pipe(files) != 0) return errno;
#else
  if (pipe2(files, O_CLOEXEC) != 0) return errno;
#endif
  int error = 0;
  for (int i = 0; i < 2; i++) {
    if (files[i] < 3) {
      int other = fcntl(files[i], F_DUPFD_CLOEXEC, 3);
      if (other < 0) error = errno;
      else {
        close(files[i]);
        files[i] = other;
      }
    }
    fcntl(files[i], F_SETFD, FD_CLOEXEC);
#ifdef __APPLE__
    fcntl(files[i], F_SETNOSIGPIPE, 1);
#endif
  }
  if (error != 0) {
    close(files[0]);
    close(files[1]);
  }
  return error;
}

enum { SHOWS = 1, HAS_INPUT = 2 };

typedef struct {
  char **arguments, **variables;
  char *folder;
  int32_t kind;
  pid_t pid;
  int ours[3], theirs[3];  // the input, the output and the errors, or -1
  int error;
  bool is_folder;  // the error is about it
} Starting;

static void do_start(void *data) {
  Starting *start = data;
  struct stat about;
  if (*start->folder != 0 && (stat(start->folder, &about) != 0 || !S_ISDIR(about.st_mode))) {
    start->error = ENOENT;
    start->is_folder = true;
    return;
  }
  for (int i = 0; i < 3 && start->error == 0; i++) {
    if ((start->kind & SHOWS) != 0 || (i == 0 && (start->kind & HAS_INPUT) == 0)) continue;
    int files[2];
    start->error = new_pipe(files);
    if (start->error != 0) break;
    start->ours[i] = files[i == 0 ? 1 : 0];
    start->theirs[i] = files[i == 0 ? 0 : 1];
    fcntl(start->ours[i], F_SETFL, O_NONBLOCK);
  }
  if (start->error != 0) return;
  posix_spawn_file_actions_t files;
  posix_spawnattr_t options;
  posix_spawn_file_actions_init(&files);
  posix_spawnattr_init(&options);
  short flags = POSIX_SPAWN_SETSIGDEF | POSIX_SPAWN_SETSIGMASK;
  for (int i = 0; i < 3; i++) {
    if (start->theirs[i] >= 0) posix_spawn_file_actions_adddup2(&files, start->theirs[i], i);
    else if ((start->kind & SHOWS) == 0) posix_spawn_file_actions_addopen(&files, i, "/dev/null", O_RDONLY, 0);
#ifdef __APPLE__
    else posix_spawn_file_actions_addinherit_np(&files, i);
#endif
  }
#ifdef __APPLE__
  flags |= POSIX_SPAWN_CLOEXEC_DEFAULT;
#endif
  if (*start->folder != 0) start->error = posix_spawn_file_actions_addchdir_np(&files, start->folder);
  sigset_t signals;
  sigemptyset(&signals);
  posix_spawnattr_setsigmask(&options, &signals);
  sigaddset(&signals, SIGPIPE);
  sigaddset(&signals, SIGINT);
  sigaddset(&signals, SIGTERM);
  sigaddset(&signals, SIGCHLD);
  posix_spawnattr_setsigdefault(&options, &signals);
  posix_spawnattr_setflags(&options, flags);
  if (start->error == 0) start->error = posix_spawnp(&start->pid, start->arguments[0], &files, &options, start->arguments, start->variables);
  posix_spawn_file_actions_destroy(&files);
  posix_spawnattr_destroy(&options);
}

static void free_texts(char **texts) {
  for (size_t i = 0; texts[i] != NULL; i++) free(texts[i]);
  free(texts);
}

// Ends with NULL. Returns NULL if one of them has a 0 inside.
static char **copies_of(const Array *all) {
  Text *const *texts = (Text *const *)(all + 1);
  char **result = calloc((size_t)all->length + 1, sizeof *result);
  if (result == NULL) out_of_memory();
  for (int32_t i = 0; i < all->length; i++) {
    result[i] = copy_of(texts[i]);
    if (strlen(result[i]) == (size_t)texts[i]->length) continue;
    free_texts(result);
    return NULL;
  }
  return result;
}

// Those of this program, with `changes` such as "LANG=C" instead of the ones with the same names.
static char **variables_with(char **changes) {
  size_t count = 0, more = 0, used = 0;
  while (environ != NULL && environ[count] != NULL) count++;
  while (changes[more] != NULL) more++;
  char **result = calloc(count + more + 1, sizeof *result);
  if (result == NULL) out_of_memory();
  for (size_t i = 0; i < count; i++) {
    bool is_changed = false;
    for (size_t k = 0; k < more && !is_changed; k++) is_changed = strncmp(environ[i], changes[k], (size_t)(strchr(changes[k], '=') - changes[k]) + 1) == 0;
    if (!is_changed) result[used++] = environ[i];
  }
  for (size_t k = 0; k < more; k++) result[used++] = changes[k];
  return result;
}

// `to` gets sockets for the process, its input, its output and its errors, or 0. Returns an empty text, or what went wrong.
Text *jez_process_start(const Array *arguments, const Array *changes, const Text *folder, int32_t kind, Array *to) {
  Starting start = {.folder = copy_of(folder), .kind = kind, .ours = {-1, -1, -1}, .theirs = {-1, -1, -1}};
  char **others = copies_of(changes);
  start.arguments = copies_of(arguments);
  Child *child = calloc(1, sizeof *child);
  if (child == NULL) out_of_memory();
  int end[2] = {-1, -1};
  if (start.arguments == NULL || others == NULL || strlen(start.folder) != (size_t)folder->length) start.error = EINVAL;
  if (start.error == 0) start.error = new_pipe(end);
  if (start.error == 0) {
    start.variables = variables_with(others);
    // What this program has printed comes first.
    fflush(stdout);
    block(do_start, &start);
    free(start.variables);
  }
  for (int i = 0; i < 3; i++)
    if (start.theirs[i] >= 0) close(start.theirs[i]);
  if (start.error == 0) {
    *child = (Child){.pid = start.pid, .users = 2, .end = end[1]};
    pthread_mutex_lock(&children.lock);
    if (!children.is_ready) atexit(kill_children);
    children.is_ready = true;
    child->next = children.first;
    children.first = child;
    pthread_mutex_unlock(&children.lock);
    pthread_attr_t small;
    pthread_attr_init(&small);
    pthread_attr_setstacksize(&small, 1 << 17);
    pthread_attr_setdetachstate(&small, PTHREAD_CREATE_DETACHED);
    pthread_t thread;
    if (pthread_create(&thread, &small, wait_for_child, child) != 0) jez_stop("the system has no more threads", 30);
    pthread_attr_destroy(&small);
    int64_t *sockets = (int64_t *)(to + 1);
    fcntl(end[0], F_SETFL, O_NONBLOCK);
    for (int i = 0; i < 4; i++) {
      int file = i == 0 ? end[0] : start.ours[i - 1];
      if (file < 0) continue;
      Socket *socket = new_socket(file);
      socket->is_pipe = true;
      if (i == 0) socket->child = child;
      sockets[i] = (int64_t)(intptr_t)socket;
    }
  } else {
    free(child);
    for (int i = 0; i < 3; i++)
      if (start.ours[i] >= 0) close(start.ours[i]);
    if (end[0] >= 0) close(end[0]);
    if (end[1] >= 0) close(end[1]);
  }
  if (start.arguments != NULL) free_texts(start.arguments);
  if (others != NULL) free_texts(others);
  free(start.folder);
  if (start.is_folder) return text_of("the folder doesn't exist", 24);
  return start.error == 0 ? text_of("", 0) : start.error == EINVAL ? text_of("a text for it has a character 0 inside", 38) : reason_of(start.error);
}

static Child *child_of(int64_t id) { return ((Socket *)(intptr_t)id)->child; }

void jez_process_signal(int64_t id, bool is_hard) {
  Child *child = child_of(id);
  pthread_mutex_lock(&children.lock);
  if (!child->is_done) kill(child->pid, is_hard ? SIGKILL : SIGTERM);
  pthread_mutex_unlock(&children.lock);
}

int32_t jez_process_status(int64_t id) {
  pthread_mutex_lock(&children.lock);
  int32_t status = child_of(id)->status;
  pthread_mutex_unlock(&children.lock);
  return status;
}

int32_t jez_process_number(int64_t id) { return (int32_t)child_of(id)->pid; }

// The bytes as a text, with U+FFFD for what is no UTF-8.
Text *jez_process_text(const Array *bytes) {
  const unsigned char *from = (const unsigned char *)(bytes + 1);
  int32_t length = bytes->length;
  if (is_utf8(from, length)) return text_of((const char *)from, length);
  char *to = malloc((size_t)length * 3);
  if (to == NULL) out_of_memory();
  int64_t size = 0;
  for (int32_t i = 0; i < length;) {
    int32_t count = from[i] < 0x80 ? 1 : from[i] < 0xE0 ? 2 : from[i] < 0xF0 ? 3 : 4;
    if (count <= length - i && is_utf8(from + i, count)) {
      memcpy(to + size, from + i, (size_t)count);
      size += count;
      i += count;
    } else {
      memcpy(to + size, "\xEF\xBF\xBD", 3);
      size += 3;
      i++;
    }
  }
  if (size > INT32_MAX) jez_stop("a text can't have more than 2147483647 bytes", 44);
  Text *text = text_of(to, size);
  free(to);
  return text;
}
