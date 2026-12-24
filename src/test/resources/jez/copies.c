// Runs a program's 'main' in many threads at once, so that they all use the
// values outside of functions. 'ThreadSuite' adds this file to its programs.

#include <pthread.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>

void jez_enter_thread(void);
void jez_leave_thread(void);

enum { COPIES = 8 };

static int32_t (*program)(void);

static void *run_copy(void *status) {
  jez_enter_thread();
  *(int32_t *)status = program();
  jez_leave_thread();
  return NULL;
}

// Takes the place of the one in 'runtime.c'.
int32_t jez_run(int32_t (*body)(void)) {
  program = body;
  pthread_t threads[COPIES];
  int32_t statuses[COPIES], all = 0;
  for (int i = 0; i < COPIES; i++)
    if (pthread_create(&threads[i], NULL, run_copy, &statuses[i]) != 0) abort();
  for (int i = 0; i < COPIES; i++) {
    pthread_join(threads[i], NULL);
    all |= statuses[i];
  }
  printf("%d copies\n", COPIES);
  return all;
}
