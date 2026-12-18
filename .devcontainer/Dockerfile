# Same base image as docker_build.sh, for CI parity.
FROM maven:3-amazoncorretto-21 AS workspace

# Base is Amazon Linux 2023. The MySQL client matches the server version
# (docker-compose.yml) so caching_sha2_password authentication works. The MySQL repo has no
# AL2023 path, so $releasever is pinned to its el9 builds.
# The which2 profile scripts are deleted because they export a multi-line bash function that
# IDE backends cannot re-import; /usr/bin/which is unaffected.
RUN dnf install -y unzip tar gzip git jq sudo shadow-utils procps-ng \
    && dnf install -y https://repo.mysql.com/mysql84-community-release-el9-2.noarch.rpm \
    && sed -i 's/$releasever/9/g' /etc/yum.repos.d/mysql-community*.repo \
    && dnf install -y mysql-community-client \
    && dnf clean all \
    && rm -f /etc/profile.d/which2.sh /etc/profile.d/which2.csh

# AWS CLI v2 (arch-aware for Apple Silicon). Credentials come from `aws sso login`.
RUN ARCH="$(uname -m)" \
    && curl -fsSL "https://awscli.amazonaws.com/awscli-exe-linux-${ARCH}.zip" -o /tmp/awscliv2.zip \
    && unzip -q /tmp/awscliv2.zip -d /tmp \
    && /tmp/aws/install \
    && rm -rf /tmp/awscliv2.zip /tmp/aws

ARG USERNAME=dev
ARG USER_UID=1000
ARG USER_GID=1000
RUN groupadd --gid $USER_GID $USERNAME \
    && useradd --uid $USER_UID --gid $USER_GID -m -s /bin/bash $USERNAME \
    && echo "$USERNAME ALL=(ALL) NOPASSWD:ALL" > /etc/sudoers.d/$USERNAME \
    && chmod 0440 /etc/sudoers.d/$USERNAME

# Pre-create the volume mount points so fresh named volumes inherit dev ownership.
RUN mkdir -p /home/dev/.m2/repository /home/dev/.aws \
    && chown -R dev:dev /home/dev/.m2 /home/dev/.aws

# The maven image defaults MAVEN_CONFIG to /root/.m2.
ENV MAVEN_CONFIG=/home/dev/.m2

USER dev

# The local-synapse-stack configuration (local-synapse-stack/devcontainer.json) adds a Docker engine of its own, which
# ./local/synapse runs the whole stack on, and the tools a developer or an agent uses around it. It holds no AWS or
# Synapse credentials.
FROM workspace AS local
USER root
ARG COMPOSE_VERSION=2.28.1
ARG NODE_VERSION=22.12.0
# The engine, the GitHub CLI, lsof (with which ./local/synapse names a busy port's holder) and Python; the libraries
# and the font are what Playwright's Chromium needs, for the monorepo's end-to-end tests and recordings
RUN curl -fsSL https://cli.github.com/packages/rpm/gh-cli.repo -o /etc/yum.repos.d/gh-cli.repo \
    && dnf install -y docker gh xz lsof python3.11 python3.11-pip \
        nss atk at-spi2-atk cups-libs libdrm libxkbcommon libXcomposite libXdamage libXrandr mesa-libgbm pango alsa-lib \
        dejavu-sans-fonts \
    && dnf clean all \
    && usermod -aG docker dev
# Docker's compose plugin, which the Amazon Linux 2023 repositories lack, checked against its published checksum
RUN BIN="docker-compose-linux-$(uname -m)" \
    && mkdir -p /usr/local/lib/docker/cli-plugins && cd /usr/local/lib/docker/cli-plugins \
    && curl -fsSLO "https://github.com/docker/compose/releases/download/v${COMPOSE_VERSION}/${BIN}" \
    && curl -fsSL "https://github.com/docker/compose/releases/download/v${COMPOSE_VERSION}/${BIN}.sha256" | sha256sum -c - \
    && mv "$BIN" docker-compose && chmod +x docker-compose
# Node, checked against nodejs.org's SHASUMS256.txt. Its bundled corepack is replaced because older ones cannot verify
# pnpm's current signing keys; corepack and Claude Code take their latest release at each build.
RUN TAR="node-v${NODE_VERSION}-linux-$([ "$(uname -m)" = aarch64 ] && echo arm64 || echo x64).tar.xz" \
    && cd /tmp && curl -fsSLO "https://nodejs.org/dist/v${NODE_VERSION}/${TAR}" \
    && curl -fsSL "https://nodejs.org/dist/v${NODE_VERSION}/SHASUMS256.txt" | grep " ${TAR}\$" | sha256sum -c - \
    && tar -xJf "$TAR" -C /usr/local --strip-components=1 && rm "$TAR" \
    && npm install -g corepack@latest @anthropic-ai/claude-code \
    && corepack enable \
    && npm cache clean --force
COPY local-synapse-stack/start-docker.sh /usr/local/bin/start-docker
USER dev
# A venv dev owns, so pip can install into it; synapseclient and boto3 take their latest release at each build
RUN python3.11 -m venv /home/dev/.synapse-tools \
    && /home/dev/.synapse-tools/bin/pip install --no-cache-dir synapseclient boto3
ENV PATH=/home/dev/.synapse-tools/bin:$PATH

# The last stage is what a build with no target makes, so it must stay last: the AWS dev stack configuration
# (docker-compose.yml) builds the workspace alone.
FROM workspace
