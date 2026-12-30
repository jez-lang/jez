# S3 object storage for jez

```sh
jez add s3
```

```jez
import s3.S3

fn store(client: S3): Result[Unit, Error] = {
  vl key = "reports/hello.txt"
  client.put("demo-bucket", key, "hello".toBytes)?
  print(client.get("demo-bucket", key)?.toText?)
  Ok(())
}

fn main(): Result[Unit, Error] =
  store(S3("http://127.0.0.1:9000", "us-east-1", "demo", "local-test-only"))
```

Use a pre-existing bucket on a path-style endpoint with no trailing slash. The example uses dummy local credentials. Supply real credentials from your credential provider over HTTPS, including the optional session token. Use libcurl with AWS SigV4 support, which macOS and most kinds of Linux have, and which Git brings on Windows. Set `JEZ_LIBCURL` to override the library path.

`put`, `get` and `delete` operate on a single key. The default response memory cap is 64 MiB. `upload(bucket, key, path)` streams a regular file as a single PUT with UNSIGNED-PAYLOAD. `download(bucket, key, path)` replaces the file only once all of the object is there. A separate worker runs each transfer. Keys with standalone dot or double-dot segments are rejected to prevent path normalization. Multipart uploads and credential refresh are outside this version.

Run `jez test` here. The package uses [MPL 2.0](LICENSE).
