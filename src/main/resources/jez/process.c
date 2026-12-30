// Runs other programs, for 'process.jez'. What depends on the system is in the folder 'process'.

static void kill_children(void) {
  pthread_mutex_lock(&children.lock);
  for (Child *child = children.first; child != NULL; child = child->next)
    if (!child->is_done) end_child(child, true);
  pthread_mutex_unlock(&children.lock);
}

// Needs the lock.
static void end_child_use(Child *child) {
  if (--child->users == 0) free(child);
}

static void leave_child(Child *child) {
  pthread_mutex_lock(&children.lock);
  if (!child->is_done) end_child(child, true);
  end_child_use(child);
  pthread_mutex_unlock(&children.lock);
}

static void *wait_for_child(void *data) {
  Child *child = data;
  // Until its number is free for others, nothing can kill another process with it.
  wait_for_end(child);
  pthread_mutex_lock(&children.lock);
  child->status = status_of(child);
  child->is_done = true;
  Child **at = &children.first;
  while (*at != child) at = &(*at)->next;
  *at = child->next;
  int end = child->end;
#ifdef _WIN32
  CloseHandle(child->process);
#endif
  end_child_use(child);
  pthread_mutex_unlock(&children.lock);
  close_net(end);
  return NULL;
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

#ifdef _WIN32
static int new_end(int files[2]) { return new_pair(files) == 0 ? 0 : errno; }
#else
static int new_end(int files[2]) { return new_pipe(files); }
#endif

// `to` gets sockets for the process, its input, its output and its errors, or 0. Returns an empty text, or what went wrong.
Text *jez_process_start(const Array *arguments, const Array *changes, const Text *folder, int32_t kind, Array *to) {
  Starting start = {.folder = copy_of(folder), .kind = kind, .ours = {-1, -1, -1}};
  char **others = copies_of(changes);
  start.arguments = copies_of(arguments);
  Child *child = calloc(1, sizeof *child);
  if (child == NULL) out_of_memory();
  int end[2] = {-1, -1};
  if (start.arguments == NULL || others == NULL || strlen(start.folder) != (size_t)folder->length) start.error = EINVAL;
  if (start.error == 0) start.error = new_end(end);
  if (start.error == 0) {
    start.changes = others;
    // What this program has printed comes first.
    fflush(stdout);
    block(do_start, &start);
  }
  if (start.error == 0) {
    *child = (Child){.pid = start.pid, .users = 2, .end = end[1]};
#ifdef _WIN32
    child->process = start.process;
#endif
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
    make_quick(end[0]);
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
      if (start.ours[i] >= 0) close_net(start.ours[i]);
    if (end[0] >= 0) close_net(end[0]);
    if (end[1] >= 0) close_net(end[1]);
  }
  if (start.arguments != NULL) free_texts(start.arguments);
  if (others != NULL) free_texts(others);
  free(start.folder);
  if (start.is_folder) return text_of("the folder doesn't exist", 24);
#ifdef _WIN32
  if (start.is_unsafe) return text_of("a batch file can't get an argument with one of these: \" % ! ^ & | < > ( )", 73);
#endif
  return start.error == 0 ? text_of("", 0) : start.error == EINVAL ? text_of("a text for it has a character 0 inside", 38) : reason_of(start.error);
}

static Child *child_of(int64_t id) { return ((Socket *)(intptr_t)id)->child; }

void jez_process_signal(int64_t id, bool is_hard) {
  Child *child = child_of(id);
  pthread_mutex_lock(&children.lock);
  if (!child->is_done) end_child(child, is_hard);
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
