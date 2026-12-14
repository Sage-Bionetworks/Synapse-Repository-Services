# Synapse's markdown-to-HTML service (Sage-Bionetworks/synapse-markdown-it-lambda), served over plain HTTP on :8089
FROM node:24-alpine
RUN apk add --no-cache git
ARG REF=v2.1.1
RUN git clone -q --depth 1 --branch ${REF} https://github.com/Sage-Bionetworks/synapse-markdown-it-lambda.git /app
WORKDIR /app/md-to-html
RUN npm ci --omit=dev --no-audit --no-fund
COPY server.mjs ./
EXPOSE 8089
CMD ["node", "server.mjs"]
