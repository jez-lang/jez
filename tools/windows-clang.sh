# Puts clang with MinGW-w64 on the path of the next steps in GitHub Actions.
set -eu
# clang with MinGW-w64, for programs that need nothing but Windows
LLVM_MINGW=llvm-mingw-20261215-ucrt-x86_64
LLVM_MINGW_SHA256=3a8a99a53ba23f48e8f9c41214e3170a97aeb1b0b7d9dd2eb4e2c514669a2797
folder=$(cygpath -u "$RUNNER_TEMP")
curl -fsSL --retry 3 "https://github.com/mstorsjo/llvm-mingw/releases/download/$(echo "$LLVM_MINGW" | cut -d - -f 3)/$LLVM_MINGW.zip" -o "$folder/clang.zip"
found=$(sha256sum < "$folder/clang.zip" | cut -d ' ' -f 1)
if [ "$found" != "$LLVM_MINGW_SHA256" ]; then
  echo "the file has another checksum: $found"
  exit 1
fi
/c/Windows/System32/tar.exe -xf "$(cygpath -w "$folder/clang.zip")" -C "$(cygpath -w "$folder")"
cygpath -w "$folder/$LLVM_MINGW/bin" >> "$GITHUB_PATH"
echo "LLVM_MINGW=$(cygpath -m "$folder/$LLVM_MINGW")" >> "$GITHUB_ENV"
"$folder/$LLVM_MINGW/bin/clang" --version
