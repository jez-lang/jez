// Reads single keys from the console of Windows for `jez repl`, which Java can't do. The REPL starts this program once and
// writes one letter for each thing that it wants:
//
//   b  Keys come as they are typed from now on. The answer is the width of the console as 4 bytes, the lowest first.
//   k  Waits for a key. The answer is the number of bytes as one byte, and then these, in UTF-8. Keys without a letter are
//      several characters, as in a terminal of the other systems, and each of them is an answer of its own.
//   e  The input is as before again, for the program of an entry. The answer is one byte.
//
// Without the REPL, its input ends, and then it gives back the console and ends too.

#include <fcntl.h>
#include <io.h>
#include <stdbool.h>
#include <stdio.h>
#include <windows.h>

#ifndef ENABLE_VIRTUAL_TERMINAL_INPUT
#define ENABLE_VIRTUAL_TERMINAL_INPUT 0x0200
#endif
#ifndef ENABLE_VIRTUAL_TERMINAL_PROCESSING
#define ENABLE_VIRTUAL_TERMINAL_PROCESSING 0x0004
#endif

static HANDLE input, output;
static DWORD input_before, output_before;
static UINT letters_before;
static bool is_on, is_changed;

static bool begin(void) {
  if (is_on) return true;
  if (!GetConsoleMode(input, &input_before)) return false;
  // Colors also work between two lines, so the output stays like this until the end.
  if (!is_changed) {
    if (!GetConsoleMode(output, &output_before)) return false;
    letters_before = GetConsoleOutputCP();
    is_changed = true;
  }
  // Without the flags for lines, for the echo and for Ctrl-C, which is a key like others here.
  DWORD wanted = (input_before & ~(DWORD)(ENABLE_LINE_INPUT | ENABLE_ECHO_INPUT | ENABLE_PROCESSED_INPUT)) | ENABLE_VIRTUAL_TERMINAL_INPUT;
  if (!SetConsoleMode(input, wanted)) return false;
  if (!SetConsoleMode(output, output_before | ENABLE_PROCESSED_OUTPUT | ENABLE_VIRTUAL_TERMINAL_PROCESSING)) {
    SetConsoleMode(input, input_before);
    return false;
  }
  SetConsoleOutputCP(CP_UTF8);
  is_on = true;
  return true;
}

static void end(void) {
  if (is_on) SetConsoleMode(input, input_before);
  is_on = false;
}

static void give_back(void) {
  end();
  if (!is_changed) return;
  SetConsoleMode(output, output_before);
  if (letters_before != 0) SetConsoleOutputCP(letters_before);
}

static unsigned width(void) {
  CONSOLE_SCREEN_BUFFER_INFO info;
  if (!GetConsoleScreenBufferInfo(output, &info)) return 80;
  return (unsigned)(info.srWindow.Right - info.srWindow.Left + 1);
}

// One character in UTF-8. Returns the number of bytes, or 0 at the end.
static int next_key(char *to) {
  wchar_t text[2];
  DWORD count = 0;
  if (!ReadConsoleW(input, text, 1, &count, NULL) || count == 0) return 0;
  int length = 1;
  // Letters outside of the first 65,536 come in two halves.
  if (text[0] >= 0xD800 && text[0] < 0xDC00 && ReadConsoleW(input, text + 1, 1, &count, NULL) && count == 1) length = 2;
  return WideCharToMultiByte(CP_UTF8, 0, text, length, to, 8, NULL, NULL);
}

int main(void) {
  _setmode(0, _O_BINARY);
  _setmode(1, _O_BINARY);
  // Ctrl-C is for the program of an entry.
  SetConsoleCtrlHandler(NULL, TRUE);
  input = CreateFileW(L"CONIN$", GENERIC_READ | GENERIC_WRITE, FILE_SHARE_READ | FILE_SHARE_WRITE, NULL, OPEN_EXISTING, 0, NULL);
  output = CreateFileW(L"CONOUT$", GENERIC_READ | GENERIC_WRITE, FILE_SHARE_READ | FILE_SHARE_WRITE, NULL, OPEN_EXISTING, 0, NULL);
  if (input == INVALID_HANDLE_VALUE || output == INVALID_HANDLE_VALUE) return 1;
  for (int wanted = getchar(); wanted != EOF; wanted = getchar()) {
    if (wanted == 'b') {
      if (!begin()) {
        give_back();
        return 1;
      }
      unsigned columns = width();
      for (int i = 0; i < 4; i++) putchar((int)(columns >> (8 * i) & 255));
    } else if (wanted == 'k') {
      char key[8];
      int count = next_key(key);
      putchar(count);
      fwrite(key, 1, (size_t)count, stdout);
    } else if (wanted == 'e') {
      end();
      putchar(0);
    }
    fflush(stdout);
  }
  give_back();
  return 0;
}
