{
  description = "Compiler and tools of the jez programming language";

  inputs.nixpkgs.url = "github:NixOS/nixpkgs/nixpkgs-unstable";

  outputs = { self, nixpkgs }:
    let
      # The newest release. `python3 tools/flake.py` changes both.
      version = "0.9.0";
      sha256 = "0237a4bbafb817ee3d9304173949e13b061aa4d5f22be8a0233421dd1c1dd315";

      systems = [ "x86_64-linux" "aarch64-linux" "x86_64-darwin" "aarch64-darwin" ];
      each = make: nixpkgs.lib.genAttrs systems (system: make nixpkgs.legacyPackages.${system});
    in
    {
      packages = each (pkgs: {
        default = pkgs.stdenvNoCC.mkDerivation {
          pname = "jez";
          inherit version;

          src = pkgs.fetchurl {
            url = "https://github.com/jez-lang/jez/releases/download/v${version}/jez-${version}.tar.gz";
            inherit sha256;
          };

          nativeBuildInputs = [ pkgs.makeWrapper ];

          installPhase = ''
            mkdir -p $out/libexec $out/bin
            cp -R . $out/libexec/jez
            # Programs that use https load OpenSSL when they start.
            makeWrapper $out/libexec/jez/bin/jez $out/bin/jez \
              --set JAVA_HOME ${pkgs.jre_headless.home} \
              --prefix PATH : ${pkgs.lib.makeBinPath [ pkgs.clang pkgs.git ]} \
              --suffix ${if pkgs.stdenv.isDarwin then "DYLD_FALLBACK_LIBRARY_PATH" else "LD_LIBRARY_PATH"} : ${pkgs.lib.makeLibraryPath [ pkgs.openssl ]}
          '';

          meta = {
            description = "Compiler and tools of the jez programming language";
            homepage = "https://jez-lang.github.io/jez/";
            license = pkgs.lib.licenses.mpl20;
            mainProgram = "jez";
            platforms = systems;
          };
        };
      });
    };
}
