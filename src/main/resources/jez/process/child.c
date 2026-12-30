// What 'process.c' knows about another program, for the code of each system.

struct Child {
  Child *next;        // of those that still run
  pid_t pid;
  int users;          // the socket, and the thread that waits for the end
  bool is_done;       // Then the number can belong to another process.
  int32_t status;     // or the number of the signal that ended it, below 0
#ifdef _WIN32
  HANDLE process;
  bool is_asked, is_killed;  // to end, by this program
#endif
  int end;            // is closed when it is done, so that who reads the other side sees that
};

static struct {
  pthread_mutex_t lock;
  Child *first;
  bool is_ready;
} children = {.lock = PTHREAD_MUTEX_INITIALIZER};

enum { SHOWS = 1, HAS_INPUT = 2 };

typedef struct {
  char **arguments, **changes;
  char *folder;
  int32_t kind;
  pid_t pid;
  int ours[3];  // for the input, the output and the errors, or -1
#ifdef _WIN32
  HANDLE process;
  bool is_unsafe;
#endif
  int error;
  bool is_folder;  // the error is about it
} Starting;
