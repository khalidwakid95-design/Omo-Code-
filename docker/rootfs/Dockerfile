# Rootfs image for Omo Code (arm64 Linux userland run under PRoot on Android).
# Built on GitHub Actions with QEMU, exported as rootfs-arm64.tar.gz and
# published to the rolling `rootfs-latest` release in this repository.
FROM ubuntu:24.04

ENV DEBIAN_FRONTEND=noninteractive

RUN apt-get update && apt-get install -y --no-install-recommends \
        ca-certificates curl git xz-utils unzip less nano procps \
        python3 python3-pip build-essential pkg-config ripgrep \
    && rm -rf /var/lib/apt/lists/*

ARG NODE_VERSION=24.24.0
RUN curl -fsSL "https://nodejs.org/dist/v${NODE_VERSION}/node-v${NODE_VERSION}-linux-arm64.tar.xz" -o /tmp/node.tar.xz \
    && tar -xJf /tmp/node.tar.xz -C /usr/local --strip-components=1 \
    && rm /tmp/node.tar.xz \
    && node -v && npm -v

# OpenCode v2 (official installer places the binary at /root/.opencode/bin/opencode).
# Do not execute the binary here: it is a Bun build and may not run under QEMU emulation.
RUN curl -fsSL https://opencode.ai/v2/install | bash \
    && test -x /root/.opencode/bin/opencode \
    && ln -sf /root/.opencode/bin/opencode /usr/local/bin/opencode

# VS Code web (code-server)
ARG CODE_SERVER_VERSION=4.150.0
RUN npm install -g "code-server@${CODE_SERVER_VERSION}" \
    && npm cache clean --force \
    && code-server --version

RUN mkdir -p /workspace /root/.config/opencode /root/.local/share/code-server \
    && printf '{"$schema":"https://opencode.ai/config.json"}\n' > /root/.config/opencode/opencode.json \
    && chmod 1777 /tmp

WORKDIR /workspace
