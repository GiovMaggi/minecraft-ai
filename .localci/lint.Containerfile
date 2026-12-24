FROM docker.io/library/debian:trixie-slim
RUN apt-get update && apt-get install -y --no-install-recommends shellcheck jq && rm -rf /var/lib/apt/lists/*
