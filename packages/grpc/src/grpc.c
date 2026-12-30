#define PREFIX jez_grpc
#define REQUIRED 2
#include "transfer.h"

static size_t trailer(char *text, size_t width, size_t count, void *data) {
  Job *job = data;
  size_t n = width * count;
  if (n > 12 && !strncasecmp(text, "grpc-status:", 12)) {
    size_t i = 12;
    while (i < n && (text[i] == ' ' || text[i] == '\t')) i++;
    int code = 0;
    size_t start = i;
    while (i < n && text[i] >= '0' && text[i] <= '9' && code < 100) code = 10 * code + text[i++] - '0';
    job->status = i > start && code <= 16 && (i == n || text[i] == '\r' || text[i] == '\n') ? code : -1;
  }
  return n;
}

static void perform(Job *job) {
  CURL *curl = api_easy_init();
  if (!curl) { strcpy(job->error, "cannot initialize curl"); return; }
  struct curl_slist *headers = NULL;
  job->status = -1;
  CURLcode code = setup(curl, job);
  if (code) goto finish;
  code = api_easy_setopt(curl, CURLOPT_HTTP_VERSION, (long)CURL_HTTP_VERSION_2_PRIOR_KNOWLEDGE);
  if (code) {
    strcpy(job->error, "this libcurl has no HTTP/2, name another one in JEZ_LIBCURL");
    goto finish;
  }
  SET(POSTFIELDSIZE_LARGE, (curl_off_t)job->sent);
  SET(POSTFIELDS, job->request);
  SET(HEADERFUNCTION, trailer);
  SET(HEADERDATA, job);
  HEADER("content-type: application/grpc");
  HEADER("te: trailers");
  HEADER(job->args[1]);
  for (int i = 2; i < job->count; i++) HEADER(job->args[i]);
  SET(HTTPHEADER, headers);
  code = api_easy_perform(curl);
  if (!code) {
    long protocol = 0;
    api_easy_getinfo(curl, CURLINFO_HTTP_VERSION, &protocol);
    api_easy_getinfo(curl, CURLINFO_RESPONSE_CODE, &job->http);
    if (protocol != CURL_HTTP_VERSION_2_0) strcpy(job->error, "server did not negotiate HTTP/2");
    else if (job->http != 200) snprintf(job->error, sizeof job->error, "HTTP %ld", job->http);
    else if (job->status < 0) strcpy(job->error, "missing or invalid grpc-status");
    else if (job->status) snprintf(job->error, sizeof job->error, "gRPC status %d", job->status);
  }
finish:
  if (code && !job->error[0]) snprintf(job->error, sizeof job->error, "%s", api_easy_strerror(code));
  api_slist_free_all(headers);
  api_easy_cleanup(curl);
}
