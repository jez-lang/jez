// The package 'jez.terminal': single keys, as soon as somebody types them.

#ifndef _WIN32
#include <poll.h>
#include <signal.h>
#include <sys/ioctl.h>
#include <termios.h>
#endif

// Keys without a letter, behind all characters. The numbers are those in 'terminal.jez'.
enum { NO_KEY = -1, KEYS_END = -2, SPECIAL_KEY = 0x110000, WITH_ALT = 0x200000 };
enum { KEY_UP = 1, KEY_DOWN, KEY_RIGHT, KEY_LEFT, KEY_HOME, KEY_END, KEY_DELETE, KEY_PAGE_UP, KEY_PAGE_DOWN, KEY_INSERT, KEY_BACK_TAB, KEY_ESCAPE, KEY_OTHER, KEY_FUNCTION = 20 };

static struct {
  _Atomic bool is_on;
  pthread_mutex_t lock;  // for the rest, because several `Future`s can ask
  unsigned char bytes[256];
  int count;
  bool has_ended;
} keys = {.lock = PTHREAD_MUTEX_INITIALIZER};

#ifdef _WIN32
static DWORD console_input_before, console_output_before;
static HANDLE console_of(int file) { return (HANDLE)_get_osfhandle(file); }

static void give_terminal_back(void) {
  if (!atomic_exchange(&keys.is_on, false)) return;
  SetConsoleMode(console_of(0), console_input_before);
  SetConsoleMode(console_of(1), console_output_before);
}

static BOOL WINAPI give_back_first(DWORD kind) {
  (void)kind;
  give_terminal_back();
  return FALSE;
}

// Returns 0 or an error.
static int change_terminal(void) {
  if (!GetConsoleMode(console_of(0), &console_input_before) || !GetConsoleMode(console_of(1), &console_output_before)) return ENOTTY;
  DWORD wanted = (console_input_before & ~(DWORD)(ENABLE_LINE_INPUT | ENABLE_ECHO_INPUT)) | ENABLE_VIRTUAL_TERMINAL_INPUT;
  if (!SetConsoleMode(console_of(0), wanted)) return ENOTTY;
  keys.is_on = true;
  SetConsoleMode(console_of(1), console_output_before | ENABLE_PROCESSED_OUTPUT | ENABLE_VIRTUAL_TERMINAL_PROCESSING);
  static bool is_ready = false;
  if (!is_ready) SetConsoleCtrlHandler(give_back_first, TRUE);
  is_ready = true;
  return 0;
}

// Waits for more bytes, and returns whether there are any. Windows also tells about the mouse and about keys that go up.
static bool more_keys(int milliseconds) {
  static wchar_t half = 0;
  ULONGLONG until = GetTickCount64() + (ULONGLONG)milliseconds;
  int before = keys.count;
  for (;;) {
    DWORD waiting = 0;
    if (!GetNumberOfConsoleInputEvents(console_of(0), &waiting)) {
      keys.has_ended = true;
      return false;
    }
    while (waiting-- > 0 && keys.count + 8 < (int)sizeof keys.bytes) {
      INPUT_RECORD record;
      DWORD count = 0;
      if (!ReadConsoleInputW(console_of(0), &record, 1, &count) || count == 0) break;
      if (record.EventType != KEY_EVENT) continue;
      KEY_EVENT_RECORD *key = &record.Event.KeyEvent;
      wchar_t letter = key->uChar.UnicodeChar;
      // A letter typed as a number comes when the Alt key goes up. Ctrl-Space has a 0.
      bool is_zero = letter == 0 && key->bKeyDown && key->wVirtualKeyCode == VK_SPACE;
      if ((letter == 0 && !is_zero) || (!key->bKeyDown && key->wVirtualKeyCode != VK_MENU)) continue;
      if (letter >= 0xD800 && letter < 0xDC00) {
        half = letter;
        continue;
      }
      wchar_t text[2] = {half, letter};
      int halves = half != 0 ? 2 : 1;
      half = 0;
      for (int i = 0; i < (key->wRepeatCount > 0 ? key->wRepeatCount : 1) && keys.count + 8 < (int)sizeof keys.bytes; i++)
        keys.count += WideCharToMultiByte(CP_UTF8, 0, text + 2 - halves, halves, (char *)keys.bytes + keys.count, 8, NULL, NULL);
    }
    if (keys.count > before) return true;
    ULONGLONG now = GetTickCount64();
    if (now >= until || WaitForSingleObject(console_of(0), (DWORD)(until - now)) != WAIT_OBJECT_0) return false;
  }
}

static bool size_of_terminal(int32_t *columns, int32_t *rows) {
  CONSOLE_SCREEN_BUFFER_INFO info;
  if (!GetConsoleScreenBufferInfo(console_of(1), &info)) return false;
  *columns = info.srWindow.Right - info.srWindow.Left + 1;
  *rows = info.srWindow.Bottom - info.srWindow.Top + 1;
  return true;
}
#else
static struct termios terminal_before;
static const int ending_signals[] = {SIGINT, SIGTERM, SIGHUP, SIGQUIT};
enum { ENDING_SIGNALS = sizeof ending_signals / sizeof *ending_signals };
static struct sigaction actions_before[ENDING_SIGNALS];

// Also runs in the handler of a signal, which may call both of these functions.
static void give_terminal_back(void) {
  if (!atomic_exchange(&keys.is_on, false)) return;
  tcsetattr(STDIN_FILENO, TCSANOW, &terminal_before);
  for (int i = 0; i < ENDING_SIGNALS; i++) sigaction(ending_signals[i], &actions_before[i], NULL);
}

// Ctrl-C ends the program as always, but the terminal has to work as before first.
static void give_back_first(int number) {
  int error = errno;
  give_terminal_back();
  raise(number);
  errno = error;
}

// Returns 0 or an error.
static int change_terminal(void) {
  if (tcgetattr(STDIN_FILENO, &terminal_before) != 0) return ENOTTY;
  struct termios wanted = terminal_before;
  wanted.c_iflag &= ~(tcflag_t)(ICRNL | INLCR | IGNCR | IXON | ISTRIP);
  wanted.c_lflag &= ~(tcflag_t)(ICANON | ECHO | IEXTEN);
  wanted.c_cc[VMIN] = 1;
  wanted.c_cc[VTIME] = 0;
  // A program that stops for a while would leave the terminal like this, so Ctrl-Z is a key like others.
  wanted.c_cc[VSUSP] = _POSIX_VDISABLE;
  for (int i = 0; i < ENDING_SIGNALS; i++) {
    struct sigaction action = {.sa_handler = give_back_first};
    sigaction(ending_signals[i], NULL, &actions_before[i]);
    // Who has started the program can have turned a signal off for it.
    if (actions_before[i].sa_handler != SIG_IGN) sigaction(ending_signals[i], &action, NULL);
  }
  // First, so that a signal that comes now gives it back.
  keys.is_on = true;
  if (tcsetattr(STDIN_FILENO, TCSANOW, &wanted) == 0) return 0;
  int error = errno;
  give_terminal_back();
  return error;
}

// Waits for more bytes, and returns whether there are any.
static bool more_keys(int milliseconds) {
  struct pollfd input = {.fd = STDIN_FILENO, .events = POLLIN};
  if (keys.has_ended || poll(&input, 1, milliseconds) <= 0) return false;
  ssize_t size = read(STDIN_FILENO, keys.bytes + keys.count, sizeof keys.bytes - (size_t)keys.count);
  if (size > 0) keys.count += (int)size;
  else if (size == 0 || (errno != EINTR && errno != EAGAIN)) keys.has_ended = true;
  return size > 0;
}

static bool size_of_terminal(int32_t *columns, int32_t *rows) {
  struct winsize size;
  if (ioctl(STDOUT_FILENO, TIOCGWINSZ, &size) != 0 || size.ws_col == 0) return false;
  *columns = size.ws_col;
  *rows = size.ws_row;
  return true;
}
#endif

// Returns an empty text, or what went wrong.
Text *jez_terminal_begin(void) {
  static const char *const twice = "something else already reads its keys";
  if (keys.is_on) return text_of(twice, (int64_t)strlen(twice));
  int error = change_terminal();
  if (error != 0) return error == ENOTTY ? text_of("the input is no terminal", 24) : reason_of(error);
  static bool is_ready = false;
  if (!is_ready) atexit(give_terminal_back);
  is_ready = true;
  pthread_mutex_lock(&keys.lock);
  keys.has_ended = false;
  pthread_mutex_unlock(&keys.lock);
  return text_of("", 0);
}

void jez_terminal_end(void) {
  fflush(stdout);
  give_terminal_back();
}

bool jez_terminal_is_there(void) { return isatty(STDIN_FILENO) != 0 && isatty(STDOUT_FILENO) != 0; }

// The columns, and behind them in the high half the rows. 0 without a terminal.
int64_t jez_terminal_size(void) {
  int32_t columns = 0, rows = 0;
  return size_of_terminal(&columns, &rows) ? (int64_t)rows << 32 | columns : 0;
}

// What comes after "ESC [" or "ESC O": numbers and one letter at the end.
static int64_t special_key(const unsigned char *from, int length) {
  int number = 0;
  // The second number has Shift, Alt and Ctrl, which don't count here.
  for (int i = 0; i < length && from[i] >= '0' && from[i] <= '9'; i++) number = (number * 10 + from[i] - '0') % 1000;
  int key = KEY_OTHER;
  switch (from[length - 1]) {
    case 'A': key = KEY_UP; break;
    case 'B': key = KEY_DOWN; break;
    case 'C': key = KEY_RIGHT; break;
    case 'D': key = KEY_LEFT; break;
    case 'H': key = KEY_HOME; break;
    case 'F': key = KEY_END; break;
    case 'Z': key = KEY_BACK_TAB; break;
    case 'P': case 'Q': case 'R': case 'S': key = KEY_FUNCTION + 1 + from[length - 1] - 'P'; break;
    case '~':
      if (number == 1 || number == 7) key = KEY_HOME;
      else if (number == 4 || number == 8) key = KEY_END;
      else if (number == 2) key = KEY_INSERT;
      else if (number == 3) key = KEY_DELETE;
      else if (number == 5) key = KEY_PAGE_UP;
      else if (number == 6) key = KEY_PAGE_DOWN;
      else if (number >= 11 && number <= 15) key = KEY_FUNCTION + number - 10;
      else if (number >= 17 && number <= 21) key = KEY_FUNCTION + number - 11;
      else if (number == 23 || number == 24) key = KEY_FUNCTION + number - 12;
      break;
    default: break;
  }
  return SPECIAL_KEY + key;
}

// The character that starts at `at`, and its size in `used`. What isn't UTF-8 becomes U+FFFD.
static int64_t letter_at(int at, int *used) {
  const unsigned char *from = keys.bytes + at;
  int width = from[0] < 0x80 ? 1 : from[0] < 0xE0 ? 2 : from[0] < 0xF0 ? 3 : 4;
  while (keys.count - at < width && more_keys(50)) {}
  if (keys.count - at < width || !is_utf8(from, width)) {
    *used = 1;
    return 0xFFFD;
  }
  *used = width;
  int64_t letter = width == 1 ? from[0] : from[0] & (0x7F >> width);
  for (int i = 1; i < width; i++) letter = letter << 6 | (from[i] & 0x3F);
  return letter;
}

typedef struct {
  int32_t milliseconds;
  int64_t key;
} NextKey;

static void find_key(NextKey *next) {
  if (!keys.is_on) {
    next->key = KEYS_END;
    return;
  }
  if (keys.count == 0 && !more_keys(next->milliseconds)) {
    if (keys.has_ended) next->key = KEYS_END;
    return;
  }
  int used = 1;
  if (keys.bytes[0] != 27) next->key = letter_at(0, &used);
  // The bytes of one key come together. The Escape key is the same byte alone.
  else if (keys.count == 1 && !more_keys(50)) next->key = SPECIAL_KEY + KEY_ESCAPE;
  else if (keys.bytes[1] == '[' || keys.bytes[1] == 'O') {
    int end = 2;
    for (;; end++) {
      if (end == keys.count && (keys.count == (int)sizeof keys.bytes || !more_keys(50))) break;
      if (keys.bytes[end] >= 0x40 && keys.bytes[end] <= 0x7E) break;
    }
    bool is_letter = keys.count == 2;  // Alt with one of these two
    used = end < keys.count ? end + 1 : keys.count;
    next->key = is_letter ? WITH_ALT + keys.bytes[1] : end < keys.count ? special_key(keys.bytes + 2, end - 1) : SPECIAL_KEY + KEY_OTHER;
  } else if (keys.bytes[1] == 27) next->key = SPECIAL_KEY + KEY_ESCAPE;
  else {
    next->key = WITH_ALT + letter_at(1, &used);
    used++;
  }
  keys.count -= used;
  memmove(keys.bytes, keys.bytes + used, (size_t)keys.count);
}

static void do_read_key(void *data) {
  pthread_mutex_lock(&keys.lock);
  find_key(data);
  pthread_mutex_unlock(&keys.lock);
}

// The next key, or that there was none within this time. It is short, because nothing can stop it.
int64_t jez_terminal_key(int32_t milliseconds) {
  fflush(stdout);
  NextKey next = {milliseconds, NO_KEY};
  block(do_read_key, &next);
  return next.key;
}
