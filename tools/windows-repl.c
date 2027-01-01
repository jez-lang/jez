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
static char shown[1 << 20];
static volatile LONG length;

static DWORD WINAPI collect(void *unused) {
  (void)unused;
  DWORD count;
  while (length < (LONG)sizeof shown - 4096 && ReadFile(screen, shown + length, 4095, &count, NULL) && count > 0) length += (LONG)count;
  return 0;
}

static void fail(const char *what) {
  printf("failed: %s\n--- shown:\n%.*s\n", what, (int)length, shown);
  exit(1);
}

// Writes some keys, and waits until a text comes after them.
static void type(const char *text, const char *expected) {
  LONG from = length;
  DWORD count;
  if (!WriteFile(keys, text, (DWORD)strlen(text), &count, NULL)) fail("writing the keys");
  for (int i = 0; i < 600; i++) {
    shown[length] = 0;
    if (strstr(shown + from, expected) != NULL) return;
    Sleep(100);
  }
  fail(expected);
}

int main(int argc, char **argv) {
  if (argc != 2) return 2;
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
  char command[2048];
  snprintf(command, sizeof command, "cmd.exe /d /c \"\"%s\" repl\"", argv[1]);
  SetEnvironmentVariableA("NO_COLOR", "1");
  SetEnvironmentVariableA("JEZ_HISTORY", "off");
  PROCESS_INFORMATION process;
  if (!CreateProcessA(NULL, command, NULL, NULL, FALSE, EXTENDED_STARTUPINFO_PRESENT, NULL, NULL, &start.StartupInfo, &process)) fail("the start");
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
  if (WaitForSingleObject(process.hProcess, 30000) != WAIT_OBJECT_0) fail("the end");
  printf("the REPL works in a console\n");
  return 0;
}
