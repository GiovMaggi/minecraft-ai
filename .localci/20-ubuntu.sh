#!/bin/bash
# localci.image: docker.io/library/ubuntu:24.04
# localci.timeout: 20m
set -euo pipefail
apt-get update -qq && apt-get install -y -qq curl ca-certificates >/dev/null
bash test/distro.sh
