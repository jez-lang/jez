#define PREFIX jez_s3
#define REQUIRED 7
#include "transfer.h"
#include <fcntl.h>
#include <sys/stat.h>
#ifdef _WIN32
#define open(path, flags) jez_open_shared(path, flags, 0) // so that a download that was given up can be deleted
#endif

static size_t take(char *to, size_t size, size_t count, void *file) { return fread(to, size, count, file); }

static void perform(Job *job) {
  CURL *curl = api_easy_init();
  if (!curl) { strcpy(job->error, "cannot initialize curl"); return; }
  struct curl_slist *headers = NULL;
  char **args = job->args;
  FILE *upload = NULL;
  CURLcode code = setup(curl, job);
  if (code) goto finish;
  SET(AWS_SIGV4, args[2]);
  SET(USERNAME, args[3]);
  SET(PASSWORD, args[4]);
  if (*args[5]) HEADER(args[5]);
  SET(CUSTOMREQUEST, args[1]);
  if (!strcmp(args[1], "PUT")) {
    if (*args[6]) {
      upload = fopen(args[6], "rb");
      struct stat info;
      if (!upload || fstat(fileno(upload), &info) || !S_ISREG(info.st_mode)) {
        strcpy(job->error, "cannot open upload file");
        goto finish;
      }
      SET(UPLOAD, 1L);
      SET(READFUNCTION, take); // a file of this program, which libcurl itself can't read on Windows
      SET(READDATA, upload);
      SET(INFILESIZE_LARGE, (curl_off_t)info.st_size);
      HEADER("x-amz-content-sha256: UNSIGNED-PAYLOAD");
    } else {
      SET(POSTFIELDSIZE_LARGE, (curl_off_t)job->sent);
      SET(POSTFIELDS, job->request);
    }
    HEADER("content-type: application/octet-stream");
  } else if (*args[6]) {
    // The caller has created it. If the caller has given up since then, it must not come back.
    int fd = open(args[6], O_WRONLY | O_TRUNC | O_CLOEXEC);
    if (fd < 0 || !(job->file = fdopen(fd, "wb"))) {
      if (fd >= 0) close(fd);
      strcpy(job->error, "cannot open download file");
      goto finish;
    }
  }
  SET(HTTPHEADER, headers);
  code = api_easy_perform(curl);
  if (!code) {
    api_easy_getinfo(curl, CURLINFO_RESPONSE_CODE, &job->http);
    job->status = (int)job->http;
    if (job->http < 200 || job->http >= 300) snprintf(job->error, sizeof job->error, "S3 HTTP %ld", job->http);
  }
finish:
  if (code && !job->error[0]) snprintf(job->error, sizeof job->error, "%s", api_easy_strerror(code));
  if (upload) fclose(upload);
  if (job->file && fclose(job->file) && !job->error[0]) strcpy(job->error, "cannot flush download");
  api_slist_free_all(headers);
  api_easy_cleanup(curl);
}
