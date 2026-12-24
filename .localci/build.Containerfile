FROM docker.io/library/eclipse-temurin:25-jdk
RUN apt-get update && apt-get install -y --no-install-recommends curl ca-certificates && rm -rf /var/lib/apt/lists/*
