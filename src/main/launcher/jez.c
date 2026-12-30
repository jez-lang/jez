// Starts the jez compiler on Windows with the Java in the folder next to this one's, as jez.cmd does.
// tools/bundle.sh compiles this. A real program can be started by all others, and Ctrl+C doesn't
// ask whether to end a batch job.

#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#include <stdbool.h>
#include <stdlib.h>
#include <string.h>
#include <wchar.h>

// The longest path and the longest command that Windows allows
#define ROOM 32768

static int failed(const char *what) {
  char text[256];
  int length = wsprintfA(text, "jez can't start: %s failed with error %lu\r\n", what, GetLastError());
  DWORD written;
  WriteFile(GetStdHandle(STD_ERROR_HANDLE), text, (DWORD)length, &written, NULL);
  return 1;
}

static wchar_t *new_text(void) {
  wchar_t *text = calloc(ROOM, sizeof *text);
  if (text == NULL) ExitProcess((UINT)failed("calloc"));
  return text;
}

static void add(wchar_t *text, const wchar_t *more) {
  if (wcslen(text) + wcslen(more) >= ROOM) {
    SetLastError(ERROR_FILENAME_EXCED_RANGE);
    ExitProcess((UINT)failed("the command"));
  }
  wcscat(text, more);
}

// What follows the name of the program in the command, just as it was written.
static const wchar_t *arguments(const wchar_t *command) {
  bool is_quoted = false;
  for (; *command != 0 && (is_quoted || (*command != L' ' && *command != L'\t')); command++)
    if (*command == L'"') is_quoted = !is_quoted;
  while (*command == L' ' || *command == L'\t') command++;
  return command;
}

// Whether the first argument is this one.
static bool begins_with(const wchar_t *arguments, const wchar_t *word) {
  size_t length = wcslen(word);
  return wcsncmp(arguments, word, length) == 0 && (arguments[length] == 0 || arguments[length] == L' ' || arguments[length] == L'\t');
}

// Ctrl+C goes to Java and to the program that it runs too. This one waits for them.
static BOOL WINAPI ignore(DWORD event) { return event == CTRL_C_EVENT || event == CTRL_BREAK_EVENT; }

int main(void) {
  wchar_t *home = new_text(), *archive = new_text(), *java = new_text(), *command = new_text();
  DWORD length = GetModuleFileNameW(NULL, home, ROOM);
  if (length == 0 || length == ROOM) return failed("GetModuleFileName");
  for (int i = 0; i < 2; i++) {  // without the name and without 'bin'
    wchar_t *end = wcsrchr(home, L'\\');
    if (end != NULL) *end = 0;
  }

  if (GetEnvironmentVariableW(L"JEZ_CACHE", archive, ROOM) == 0) {
    GetEnvironmentVariableW(L"LOCALAPPDATA", archive, ROOM);
    add(archive, L"\\jez");
  }
  CreateDirectoryW(archive, NULL);

  add(java, home);
  add(java, L"\\java\\bin\\java.exe");
  const wchar_t *rest = arguments(GetCommandLineW());
  add(command, L"\"");
  add(command, java);
  // Java keeps what it has loaded in 'jez.jsa', so that the next start is faster.
  add(command, L"\" -XX:+AutoCreateSharedArchive \"-XX:SharedArchiveFile=");
  add(command, archive);
  add(command, L"\\jez.jsa\" -Xlog:disable -XX:TieredStopAtLevel=");
  // The language server runs for hours, so for it Java makes faster code. The compiler is done before that would help.
  add(command, begins_with(rest, L"lsp") ? L"4" : L"1");
  add(command, L" -XX:+UseSerialGC -cp \"");
  add(command, home);
  add(command, L"\\lib\\*\" jez.Main ");
  add(command, rest);

  // Java ends when this program does, even if something kills it. What Java has started goes on.
  HANDLE job = CreateJobObjectW(NULL, NULL);
  JOBOBJECT_EXTENDED_LIMIT_INFORMATION limits = {0};
  limits.BasicLimitInformation.LimitFlags = JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE | JOB_OBJECT_LIMIT_SILENT_BREAKAWAY_OK;
  if (job != NULL) SetInformationJobObject(job, JobObjectExtendedLimitInformation, &limits, sizeof limits);

  SetConsoleCtrlHandler(ignore, TRUE);
  STARTUPINFOW start;
  GetStartupInfoW(&start);
  start.lpReserved = NULL;
  start.cbReserved2 = 0;
  start.lpReserved2 = NULL;
  PROCESS_INFORMATION process;
  if (!CreateProcessW(java, command, NULL, NULL, TRUE, CREATE_SUSPENDED, NULL, NULL, &start, &process)) return failed("java.exe");
  if (job != NULL) AssignProcessToJobObject(job, process.hProcess);
  ResumeThread(process.hThread);
  WaitForSingleObject(process.hProcess, INFINITE);
  DWORD status = 1;
  GetExitCodeProcess(process.hProcess, &status);
  ExitProcess(status);
}
