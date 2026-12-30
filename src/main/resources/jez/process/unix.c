// Runs other programs on macOS and Linux, for 'process.c'.

#include <spawn.h>
#include <sys/wait.h>

extern char **environ;

#ifndef __APPLE__
// The headers only have these with _GNU_SOURCE.
int pipe2(int files[2], int flags);
int posix_spawn_file_actions_addchdir_np(posix_spawn_file_actions_t *files, const char *folder);
#endif

// Needs the lock.
static void end_child(Child *child, bool is_hard) { kill(child->pid, is_hard ? SIGKILL : SIGTERM); }

// Its status, or the number of the signal that ended it, below 0. Until `waitpid`, the number of the process belongs to it.
static void wait_for_end(Child *child) {
  siginfo_t info;
  while (waitid(P_PID, (id_t)child->pid, &info, WEXITED | WNOWAIT) != 0 && errno == EINTR);
}

static int32_t status_of(Child *child) {
  int status = 0;
  pid_t found;
  do found = waitpid(child->pid, &status, 0);
  while (found < 0 && errno == EINTR);
  return found < 0 ? 127 : WIFSIGNALED(status) ? -WTERMSIG(status) : WEXITSTATUS(status);
}

static void close_all(const int files[3]) {
  for (int i = 0; i < 3; i++)
    if (files[i] >= 0) close(files[i]);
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

static void do_start(void *data) {
  Starting *start = data;
  struct stat about;
  if (*start->folder != 0 && (stat(start->folder, &about) != 0 || !S_ISDIR(about.st_mode))) {
    start->error = ENOENT;
    start->is_folder = true;
    return;
  }
  int theirs[3] = {-1, -1, -1};
  for (int i = 0; i < 3 && start->error == 0; i++) {
    if ((start->kind & SHOWS) != 0 || (i == 0 && (start->kind & HAS_INPUT) == 0)) continue;
    int files[2];
    start->error = new_pipe(files);
    if (start->error != 0) break;
    start->ours[i] = files[i == 0 ? 1 : 0];
    theirs[i] = files[i == 0 ? 0 : 1];
    fcntl(start->ours[i], F_SETFL, O_NONBLOCK);
  }
  if (start->error != 0) {
    close_all(theirs);
    return;
  }
  char **variables = variables_with(start->changes);
  posix_spawn_file_actions_t files;
  posix_spawnattr_t options;
  posix_spawn_file_actions_init(&files);
  posix_spawnattr_init(&options);
  short flags = POSIX_SPAWN_SETSIGDEF | POSIX_SPAWN_SETSIGMASK;
  for (int i = 0; i < 3; i++) {
    if (theirs[i] >= 0) posix_spawn_file_actions_adddup2(&files, theirs[i], i);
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
  if (start->error == 0) start->error = posix_spawnp(&start->pid, start->arguments[0], &files, &options, start->arguments, variables);
  posix_spawn_file_actions_destroy(&files);
  posix_spawnattr_destroy(&options);
  free(variables);
  close_all(theirs);
}
