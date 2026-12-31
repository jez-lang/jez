# jez with all it needs to compile programs. .github/workflows/docker.yml builds this in a folder that also has
# jez-<version>-linux-<x64 or arm64>.tar.gz of the release.
FROM debian:trixie-slim

ARG VERSION

LABEL org.opencontainers.image.title="jez" \
      org.opencontainers.image.description="Compiler and tools of the jez programming language" \
      org.opencontainers.image.source="https://github.com/jez-lang/jez" \
      org.opencontainers.image.url="https://jez-lang.github.io/jez/" \
      org.opencontainers.image.licenses="MPL-2.0"

# git fetches packages, and openssl is for programs with https.
RUN apt-get update -q \
 && apt-get install -qy --no-install-recommends ca-certificates clang git libc6-dev openssl \
 && rm -rf /var/lib/apt/lists/*

ADD jez-${VERSION}-linux-*.tar.gz /opt/
RUN mv "/opt/jez-${VERSION}" /opt/jez && ln -s /opt/jez/bin/jez /usr/local/bin/jez

# The C code that programs share is compiled already, so that the first program doesn't take longer. Anybody can add to it.
ENV JEZ_CACHE=/var/cache/jez
# A container is mostly gone after one command, so no compiler has to wait for the next one.
ENV JEZ_SERVER=off
COPY hello.jez /tmp/hello.jez
RUN mkdir -p "$JEZ_CACHE" && cd /tmp && jez run hello.jez && jez run --release hello.jez && rm -rf /tmp/hello* && chmod -R a+rwX "$JEZ_CACHE"

WORKDIR /work
CMD ["jez", "help"]
