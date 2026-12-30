# The release workflow of https://github.com/jez-lang/jez writes this file.
class Jez < Formula
  desc "Compiler and tools of the jez programming language"
  homepage "https://jez-lang.github.io/jez/"
  url "https://github.com/jez-lang/jez/releases/download/v@version@/jez-@version@.tar.gz"
  sha256 "@sha256@"
  license "MPL-2.0"

  depends_on "openjdk"
  # Programs that use https load it.
  depends_on "openssl@3"

  uses_from_macos "llvm"

  def install
    libexec.install Dir["*"]
    (bin/"jez").write_env_script libexec/"bin/jez", Language::Java.overridable_java_home_env
  end

  test do
    (testpath/"hello.jez").write "fn main(): Unit = print(\"Hello, ${1 + 1}\")\n"
    ENV["JEZ_CACHE"] = testpath/"cache"
    assert_match version.to_s, shell_output("#{bin}/jez version")
    assert_equal "Hello, 2\n", shell_output("#{bin}/jez run hello.jez")
  end
end
