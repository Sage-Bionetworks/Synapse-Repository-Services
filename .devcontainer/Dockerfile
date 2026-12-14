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
# Docker's compose plugin is not in the Amazon Linux 2023 repositories; the browser libraries are what Playwright's
# Chromium needs, for the monorepo's end-to-end tests and recordings. Node's bundled corepack is updated because older
# ones cannot verify pnpm's current signing keys.
RUN curl -fsSL https://cli.github.com/packages/rpm/gh-cli.repo -o /etc/yum.repos.d/gh-cli.repo \
    && dnf install -y docker gh xz python3.11 python3.11-pip \
        nss atk at-spi2-atk cups-libs libdrm libxkbcommon libXcomposite libXdamage libXrandr mesa-libgbm pango alsa-lib \
    && dnf clean all \
    && ARCH="$(uname -m)" \
    && mkdir -p /usr/local/lib/docker/cli-plugins \
    && curl -fsSL "https://github.com/docker/compose/releases/download/v${COMPOSE_VERSION}/docker-compose-linux-${ARCH}" \
        -o /usr/local/lib/docker/cli-plugins/docker-compose \
    && chmod +x /usr/local/lib/docker/cli-plugins/docker-compose \
    && NODE_ARCH="$([ "$ARCH" = aarch64 ] && echo arm64 || echo x64)" \
    && curl -fsSL "https://nodejs.org/dist/v${NODE_VERSION}/node-v${NODE_VERSION}-linux-${NODE_ARCH}.tar.xz" \
        | tar -xJ -C /usr/local --strip-components=1 \
    && npm install -g corepack@latest \
    && corepack enable \
    && npm install -g @anthropic-ai/claude-code \
    && python3.11 -m venv /opt/synapse-tools \
    && /opt/synapse-tools/bin/pip install --no-cache-dir synapseclient boto3 \
    && usermod -aG docker dev
ENV PATH=/opt/synapse-tools/bin:$PATH
COPY local-synapse-stack/start-docker.sh /usr/local/bin/start-docker
USER dev

# The last stage is what a build with no target makes: the AWS dev stack configuration (docker-compose.yml) builds
# the workspace alone.
FROM workspace
