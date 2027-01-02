// Types into `jez repl` as somebody does in a console of Windows, and checks what it shows.
//
//   clang -O2 tools/windows-repl.c -o windows-repl.exe && windows-repl.exe "path\to\jez.cmd"

#define _WIN32_WINNT 0x0A00
#define NTDDI_VERSION 0x0A000006
#include <stdbool.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <windows.h>

static HANDLE keys, screen;
static const char *self;
static char shown[1 << 20];
static volatile LONG length;

static DWORD WINAPI collect(void *unused) {
  (void)unused;
  DWORD count;
  while (length < (LONG)sizeof shown - 4096 && ReadFile(screen, shown + length, 4095, &count, NULL) && count > 0) length += (LONG)count;
  return 0;
}

// The text without the commands for the cursor and the colors. The console writes only what has changed on its screen, and
// moves the cursor over the rest, so a move counts as a space.
static char *plain(LONG from) {
  static char result[sizeof shown];
  size_t size = 0;
  for (LONG i = from; i < length; i++) {
    unsigned char c = (unsigned char)shown[i];
    if (c == 27 && shown[i + 1] == '[') {
      for (i += 2; i < length && (shown[i] < '@' || shown[i] > '~'); i++) {}
      if (strchr("CGHf", shown[i]) != NULL) result[size++] = ' ';
    } else if (c == 27 && shown[i + 1] == ']') {
      // The title of the window
      while (i < length && shown[i] != 7 && !(shown[i] == 27 && shown[i + 1] == '\\')) i++;
      if (shown[i] == 27) i++;
    } else if (c >= ' ') result[size++] = (char)c;
    else if (size > 0 && result[size - 1] != ' ') result[size++] = ' ';
  }
  result[size] = 0;
  return result;
}

static void show_keys(void);

// Writes everything on lines that the workflow also shows without signing in.
static void fail(const char *what) {
  printf("failed: %s\n", what);
  for (LONG i = 0; i < length; i++) {
    unsigned char c = (unsigned char)shown[i];
    if (i % 70 == 0) printf("%sfailed, shown: ", i == 0 ? "" : "\n");
    if (c >= ' ' && c < 127) putchar(c);
    else printf("<%02x>", c);
  }
  printf("\n");
  show_keys();
  exit(1);
}

// Writes some keys, and waits until a text comes after them.
static void type(const char *text, const char *expected) {
  LONG from = length;
  DWORD count;
  if (!WriteFile(keys, text, (DWORD)strlen(text), &count, NULL)) fail("writing the keys");
  for (int i = 0; i < 600; i++) {
    if (strstr(plain(from), expected) != NULL) return;
    Sleep(100);
  }
  fail(expected);
}

// Starts a program in a console of its own. `keys` and `screen` belong to that from now on.
static HANDLE start(char *command) {
  HANDLE input, output;
  if (!CreatePipe(&input, &keys, NULL, 0) || !CreatePipe(&screen, &output, NULL, 0)) fail("the pipes");
  HPCON console;
  if (FAILED(CreatePseudoConsole((COORD){100, 40}, input, output, 0, &console))) fail("the console");
  SIZE_T size = 0;
  InitializeProcThreadAttributeList(NULL, 1, 0, &size);
  STARTUPINFOEXA start = {0};
  start.StartupInfo.cb = sizeof start;
  // Without these, the program would get the files of this one.
  start.StartupInfo.dwFlags = STARTF_USESTDHANDLES;
  start.lpAttributeList = malloc(size);
  if (!InitializeProcThreadAttributeList(start.lpAttributeList, 1, 0, &size)) fail("the attributes");
  if (!UpdateProcThreadAttribute(start.lpAttributeList, 0, PROC_THREAD_ATTRIBUTE_PSEUDOCONSOLE, console, sizeof console, NULL, NULL)) fail("the attribute");
  PROCESS_INFORMATION process;
  if (!CreateProcessA(NULL, command, NULL, NULL, FALSE, EXTENDED_STARTUPINFO_PRESENT, NULL, NULL, &start.StartupInfo, &process)) fail("the start");
  return process.hProcess;
}

// Runs in a console and writes down which keys arrive there, for `show_keys`.
static int list_keys(const char *name) {
  FILE *file = fopen(name, "w");
  HANDLE input = CreateFileA("CONIN$", GENERIC_READ | GENERIC_WRITE, FILE_SHARE_READ | FILE_SHARE_WRITE, NULL, OPEN_EXISTING, 0, NULL);
  if (file == NULL || input == INVALID_HANDLE_VALUE || !SetConsoleMode(input, 0x0200)) return 1;  // ENABLE_VIRTUAL_TERMINAL_INPUT
  while (WaitForSingleObject(input, 5000) == WAIT_OBJECT_0) {
    INPUT_RECORD record;
    DWORD count;
    if (!ReadConsoleInputW(input, &record, 1, &count)) break;
    KEY_EVENT_RECORD *key = &record.Event.KeyEvent;
    if (record.EventType != KEY_EVENT) fprintf(file, "event %u\n", record.EventType);
    else fprintf(file, "key %u, letter %u, %s, %u times\n", key->wVirtualKeyCode, key->uChar.UnicodeChar, key->bKeyDown ? "down" : "up", key->wRepeatCount);
  }
  fclose(file);
  return 0;
}

// Without an answer, this tells whether the console or the REPL loses the keys.
static void show_keys(void) {
  static bool is_running;
  if (is_running) return;
  is_running = true;
  char command[2048], line[200];
  snprintf(command, sizeof command, "\"%s\" --keys keys.txt", self);
  HANDLE process = start(command);
  DWORD count;
  Sleep(1000);
  WriteFile(keys, "vl 3\r", 5, &count, NULL);
  WaitForSingleObject(process, 20000);
  FILE *file = fopen("keys.txt", "r");
  if (file == NULL) printf("failed: no list of keys\n");
  while (file != NULL && fgets(line, sizeof line, file) != NULL) printf("failed, arrived: %s", line);
}

int main(int argc, char **argv) {
  if (argc == 3 && strcmp(argv[1], "--keys") == 0) return list_keys(argv[2]);
  if (argc != 2) return 2;
  self = argv[0];
  char command[2048];
  snprintf(command, sizeof command, "cmd.exe /d /c \"\"%s\" repl\"", argv[1]);
  SetEnvironmentVariableA("NO_COLOR", "1");
  SetEnvironmentVariableA("JEZ_HISTORY", "off");
  HANDLE process = start(command);
  CreateThread(NULL, 0, collect, NULL, 0, NULL);

  type("", "1>");
  type("vl price = 3\r", "price: Int = 3");
  // The tab key
  type("pri\t", "pric");
  type("\x15" "1 + pric\t * 2\r", "it: Int = 7");
  // The arrow up, and the search
  type("\x1b[A\r", "it: Int = 7");
  type("\x12vl\r", "price: Int = 3");
  type("\"\xc3\xa4\xf0\x9f\x98\x80\".size\r", "it: Int = 2");
  // Ctrl-C only leaves the line.
  type("nothing\x03", "6>");
  type(":quit\r", "");
  if (WaitForSingleObject(process, 30000) != WAIT_OBJECT_0) fail("the end");
  printf("the REPL works in a console\n");
  return 0;
}
