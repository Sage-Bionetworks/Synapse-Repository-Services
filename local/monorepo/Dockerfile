# Builds synapse-web-monorepo's apps: the Node it requires, pnpm through corepack, and a Java runtime, with which the
# monorepo generates its Synapse API client (openapi-generator)
FROM node:22-bookworm-slim
RUN apt-get update && apt-get install -y --no-install-recommends default-jre-headless \
 && rm -rf /var/lib/apt/lists/* && corepack enable
