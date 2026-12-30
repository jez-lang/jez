// Runs other programs on Windows, for 'process.c'.
//
// Pipes there can't be watched together with sockets. So a program gets pipes, and a thread for each of them carries the
// bytes between the pipe and a socket, which the rest of jez uses like any other connection.

typedef struct {
  HANDLE pipe;
  int file;
} Carrying;

static void end_carrying(Carrying *work) {
  CloseHandle(work->pipe);
  closesocket((SOCKET)work->file);
  free(work);
}

static void *carry_out(void *data) {
  Carrying *work = data;
  char bytes[1 << 14];
  DWORD count;
  while (ReadFile(work->pipe, bytes, sizeof bytes, &count, NULL)) {
    DWORD sent = 0;
    while (sent < count) {
      int some = (send)((SOCKET)work->file, bytes + sent, (int)(count - sent), 0);
      if (some <= 0) break;
      sent += (DWORD)some;
    }
    // Nobody wants it any more. Then the program learns that too, as with a pipe.
    if (sent < count) break;
  }
  end_carrying(work);
  return NULL;
}

static void *carry_in(void *data) {
  Carrying *work = data;
  char bytes[1 << 14];
  int count;
  while ((count = (recv)((SOCKET)work->file, bytes, sizeof bytes, 0)) > 0) {
    DWORD written = 0, some = 0;
    while (written < (DWORD)count && WriteFile(work->pipe, bytes + written, (DWORD)count - written, &some, NULL)) written += some;
    if (written < (DWORD)count) break;
  }
  end_carrying(work);
  return NULL;
}

static void start_small(void *(*work)(void *), void *data) {
  pthread_attr_t small;
  pthread_attr_init(&small);
  pthread_attr_setstacksize(&small, 1 << 17);
  pthread_attr_setdetachstate(&small, PTHREAD_CREATE_DETACHED);
  pthread_t thread;
  if (pthread_create(&thread, &small, work, data) != 0) jez_stop("the system has no more threads", 30);
  pthread_attr_destroy(&small);
}

// All programs that this one starts, but not those that they start. Windows ends them when this program ends, however it does.
static HANDLE job;

static bool make_job(void) {
  static INIT_ONCE once = INIT_ONCE_STATIC_INIT;
  BOOL is_waiting;
  if (InitOnceBeginInitialize(&once, 0, &is_waiting, NULL) && is_waiting) {
    JOBOBJECT_EXTENDED_LIMIT_INFORMATION limits = {0};
    limits.BasicLimitInformation.LimitFlags = JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE | JOB_OBJECT_LIMIT_SILENT_BREAKAWAY_OK;
    HANDLE made = CreateJobObjectW(NULL, NULL);
    if (made != NULL && SetInformationJobObject(made, JobObjectExtendedLimitInformation, &limits, sizeof limits)) job = made;
    InitOnceComplete(&once, 0, NULL);
  }
  return job != NULL;
}

typedef struct {
  wchar_t *text;
  size_t size, room;
} WideText;

static void put_wide(WideText *to, wchar_t c, size_t times) {
  if (to->size + times + 1 > to->room) {
    to->room = (to->size + times + 1) * 2;
    to->text = realloc(to->text, to->room * sizeof *to->text);
    if (to->text == NULL) out_of_memory();
  }
  while (times-- > 0) to->text[to->size++] = c;
  to->text[to->size] = 0;
}

static void put_all(WideText *to, const wchar_t *text) {
  while (*text != 0) put_wide(to, *text++, 1);
}

// Programs get one line, and split it by themselves. This is the way in which those in C read it, and most others.
static void put_argument(WideText *to, const wchar_t *text) {
  if (to->size > 0) put_wide(to, ' ', 1);
  // Many programs from other systems, such as those that come with Git, also replace a `*` without quotes by names of files.
  if (*text != 0 && wcspbrk(text, L" \t\n\v\"'*?[]{}~@$`#;&|<>()^!") == NULL) {
    put_all(to, text);
    return;
  }
  put_wide(to, '"', 1);
  for (;; text++) {
    size_t count = 0;
    while (*text == '\\') text++, count++;
    if (*text == 0) {
      put_wide(to, '\\', count * 2);
      break;
    }
    put_wide(to, '\\', *text == '"' ? count * 2 + 1 : count);
    put_wide(to, *text, 1);
  }
  put_wide(to, '"', 1);
}

static bool is_program(const wchar_t *path) {
  DWORD about = GetFileAttributesW(path);
  return about != INVALID_FILE_ATTRIBUTES && (about & FILE_ATTRIBUTE_DIRECTORY) == 0;
}

// Looks for a program in this folder, or as it is with NULL. The name can leave out its end.
static wchar_t *program_in(const wchar_t *folder, size_t size, const wchar_t *name) {
  static const wchar_t *const ends[] = {L"", L".exe", L".com", L".cmd", L".bat", L""};
  const wchar_t *last = name;
  for (const wchar_t *at = name; *at != 0; at++)
    if (*at == '/' || *at == '\\') last = at + 1;
  for (int i = wcschr(last, '.') != NULL ? 0 : 1; i < 6; i++) {
    WideText path = {0};
    for (size_t k = 0; k < size; k++)
      if (folder[k] != '"') put_wide(&path, folder[k], 1);
    if (path.size > 0) put_wide(&path, '\\', 1);
    put_all(&path, name);
    put_all(&path, ends[i]);
    if (is_program(path.text)) return path.text;
    free(path.text);
  }
  return NULL;
}

// The path of the program, or NULL. Unlike Windows itself, this doesn't look in the folder where this program runs, because anything can lie there.
static wchar_t *find_program(const wchar_t *name, const wchar_t *folder) {
  if (wcspbrk(name, L"/\\:") != NULL) {
    bool is_whole = name[0] == '/' || name[0] == '\\' || wcschr(name, ':') != NULL;
    return program_in(folder, is_whole ? 0 : wcslen(folder), name);
  }
  const wchar_t *folders = _wgetenv(L"PATH");
  while (folders != NULL && *folders != 0) {
    size_t size = wcscspn(folders, L";");
    wchar_t *found = size == 0 ? NULL : program_in(folders, size, name);
    if (found != NULL) return found;
    folders += size + (folders[size] == ';');
  }
  return NULL;
}

static int by_variable(const void *a, const void *b) { return _wcsicmp(*(wchar_t *const *)a, *(wchar_t *const *)b); }

// The variables of this program with changes such as "LANG=C", as Windows wants them: sorted, and one after the other. Returns NULL if one isn't UTF-8.
static wchar_t *variables_with(char **changes) {
  wchar_t *own_ones = GetEnvironmentStringsW();
  size_t count = 0, more = 0, used = 0;
  for (const wchar_t *at = own_ones; *at != 0; at += wcslen(at) + 1) count++;
  while (changes[more] != NULL) more++;
  wchar_t **all = calloc(count + more + 1, sizeof *all), **changed = calloc(more + 1, sizeof *changed);
  if (all == NULL || changed == NULL) out_of_memory();
  bool is_right = true;
  for (size_t i = 0; i < more; i++) is_right = (changed[i] = to_wide(changes[i])) != NULL && is_right;
  for (wchar_t *at = own_ones; is_right && *at != 0; at += wcslen(at) + 1) {
    bool is_changed = false;
    for (size_t i = 0; i < more && !is_changed; i++) is_changed = _wcsnicmp(at, changed[i], (size_t)(wcschr(changed[i], '=') - changed[i]) + 1) == 0;
    if (!is_changed) all[used++] = at;
  }
  for (size_t i = 0; is_right && i < more; i++) all[used++] = changed[i];
  qsort(all, used, sizeof *all, by_variable);
  WideText result = {0};
  for (size_t i = 0; i < used; i++) {
    put_all(&result, all[i]);
    put_wide(&result, 0, 1);
  }
  put_wide(&result, 0, 1);
  for (size_t i = 0; i < more; i++) free(changed[i]);
  free(changed);
  free(all);
  FreeEnvironmentStringsW(own_ones);
  if (is_right) return result.text;
  free(result.text);
  return NULL;
}

// Gives the program one end of a pipe, and this one a socket.
static int connect_pipe(Starting *start, int i, HANDLE *theirs, Carrying **carrying) {
  HANDLE read_end, write_end;
  int files[2];
  if (!CreatePipe(&read_end, &write_end, NULL, 1 << 16)) {
    win_failed();
    return errno;
  }
  if (new_pair(files) != 0) {
    int error = errno;
    CloseHandle(read_end);
    CloseHandle(write_end);
    return error;
  }
  *theirs = i == 0 ? read_end : write_end;
  Carrying *work = malloc(sizeof *work);
  if (work == NULL) out_of_memory();
  *work = (Carrying){i == 0 ? write_end : read_end, files[1]};
  *carrying = work;
  start->ours[i] = files[0];
  make_quick(files[0]);
  return 0;
}

static bool is_folder(const wchar_t *path) {
  DWORD about = GetFileAttributesW(path);
  return about != INVALID_FILE_ATTRIBUTES && (about & FILE_ATTRIBUTE_DIRECTORY) != 0;
}

static void do_start(void *data) {
  Starting *start = data;
  wchar_t *folder = to_wide(start->folder), *name = to_wide(start->arguments[0]), *variables = variables_with(start->changes), *program = NULL;
  WideText line = {0};
  HANDLE theirs[3] = {NULL, NULL, NULL};
  Carrying *carrying[3] = {NULL, NULL, NULL};
  if (folder == NULL || name == NULL || variables == NULL) start->error = ENOENT;
  else if (*folder != 0 && !is_folder(folder)) {
    start->error = ENOENT;
    start->is_folder = true;
  } else if ((program = find_program(name, folder)) == NULL) start->error = ENOENT;
  for (int i = 0; start->error == 0 && start->arguments[i] != NULL; i++) {
    wchar_t *argument = to_wide(start->arguments[i]);
    if (argument == NULL) start->error = EILSEQ;
    else put_argument(&line, argument);
    free(argument);
  }
  const wchar_t *end = program == NULL ? NULL : wcsrchr(program, '.');
  // Such a file is read by a shell, for which many characters have a meaning that no quotes take away.
  if (start->error == 0 && end != NULL && (_wcsicmp(end, L".bat") == 0 || _wcsicmp(end, L".cmd") == 0))
    for (int i = 1; start->arguments[i] != NULL; i++)
      if (strpbrk(start->arguments[i], "\"%!^&|<>()\r\n") != NULL) start->is_unsafe = true;
  if (start->is_unsafe) start->error = EINVAL;
  bool shows = (start->kind & SHOWS) != 0;
  for (int i = 0; i < 3 && start->error == 0; i++) {
    if (shows) DuplicateHandle(GetCurrentProcess(), GetStdHandle(i == 0 ? STD_INPUT_HANDLE : i == 1 ? STD_OUTPUT_HANDLE : STD_ERROR_HANDLE), GetCurrentProcess(), &theirs[i], 0, FALSE, DUPLICATE_SAME_ACCESS);
    else if (i == 0 && (start->kind & HAS_INPUT) == 0) theirs[i] = CreateFileW(L"NUL", GENERIC_READ, FILE_SHARE_READ | FILE_SHARE_WRITE, NULL, OPEN_EXISTING, 0, NULL);
    else start->error = connect_pipe(start, i, &theirs[i], &carrying[i]);
  }
  if (start->error == 0) {
    // The program gets these handles, and no others that this one has at the moment.
    HANDLE given[3];
    DWORD count = 0;
    for (int i = 0; i < 3; i++)
      if (theirs[i] != NULL && theirs[i] != INVALID_HANDLE_VALUE && SetHandleInformation(theirs[i], HANDLE_FLAG_INHERIT, HANDLE_FLAG_INHERIT)) given[count++] = theirs[i];
    SIZE_T size = 0;
    InitializeProcThreadAttributeList(NULL, 2, 0, &size);
    STARTUPINFOEXW about = {.StartupInfo = {.cb = sizeof about, .dwFlags = STARTF_USESTDHANDLES, .hStdInput = theirs[0], .hStdOutput = theirs[1], .hStdError = theirs[2]}, .lpAttributeList = malloc(size)};
    if (about.lpAttributeList == NULL) out_of_memory();
    InitializeProcThreadAttributeList(about.lpAttributeList, 2, 0, &size);
    if (count > 0) UpdateProcThreadAttribute(about.lpAttributeList, 0, PROC_THREAD_ATTRIBUTE_HANDLE_LIST, given, count * sizeof *given, NULL, NULL);
    if (make_job()) UpdateProcThreadAttribute(about.lpAttributeList, 0, PROC_THREAD_ATTRIBUTE_JOB_LIST, &job, sizeof job, NULL, NULL);
    // Only a program in a group of its own can be asked to end. With `show`, Ctrl+C has to reach it.
    DWORD flags = EXTENDED_STARTUPINFO_PRESENT | CREATE_UNICODE_ENVIRONMENT | (shows ? 0 : CREATE_NEW_PROCESS_GROUP);
    // Without a console of its own, this program doesn't want to see a new one for others.
    if (!shows && GetConsoleCP() == 0) flags |= CREATE_NO_WINDOW;
    PROCESS_INFORMATION made;
    if (CreateProcessW(program, line.text, NULL, NULL, count > 0, flags, variables, *folder == 0 ? NULL : folder, &about.StartupInfo, &made)) {
      CloseHandle(made.hThread);
      start->pid = (int)made.dwProcessId;
      start->process = made.hProcess;
    } else {
      // Not a program, which other systems see from the rights of the file.
      if (GetLastError() == ERROR_BAD_EXE_FORMAT || GetLastError() == ERROR_EXE_MACHINE_TYPE_MISMATCH) errno = EACCES;
      else win_failed();
      start->error = errno;
    }
    DeleteProcThreadAttributeList(about.lpAttributeList);
    free(about.lpAttributeList);
  }
  for (int i = 0; i < 3; i++) {
    if (theirs[i] != NULL && theirs[i] != INVALID_HANDLE_VALUE) CloseHandle(theirs[i]);
    if (carrying[i] == NULL) continue;
    if (start->error == 0) start_small(i == 0 ? carry_in : carry_out, carrying[i]);
    else end_carrying(carrying[i]);
  }
  free(folder);
  free(name);
  free(variables);
  free(program);
  free(line.text);
}

// Needs the lock. The program is still there as long as its handle is open.
static void end_child(Child *child, bool is_hard) {
  if (!is_hard) {
    child->is_asked = true;
    if (GenerateConsoleCtrlEvent(CTRL_BREAK_EVENT, (DWORD)child->pid)) return;
  }
  child->is_killed = is_hard;
  TerminateProcess(child->process, 1);
}

static void wait_for_end(Child *child) { WaitForSingleObject(child->process, INFINITE); }

// Its status, or the number that a signal for the same reason has elsewhere, below 0.
static int32_t status_of(Child *child) {
  DWORD status = 127;
  GetExitCodeProcess(child->process, &status);
  if (child->is_killed) return -9;
  switch (status) {
    case 0xC000013A: return child->is_asked ? -15 : -2;  // by Ctrl+Break or Ctrl+C
    case 0xC0000142: return child->is_asked ? -15 : 255;  // the same while it still starts
    case 0xC0000005: case 0xC00000FD: return -11;        // a wrong address, or no more stack
    case 0xC0000409: return -6;                          // `abort`
    case 0xC000001D: return -4;
    case 0xC0000094: return -8;
    default: break;
  }
  if (child->is_asked && status == 1) return -15;
  return status > INT32_MAX ? 255 : (int32_t)status;
}
