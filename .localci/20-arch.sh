#!/bin/bash
# localci.image: docker.io/library/archlinux:latest
# localci.timeout: 20m
set -euo pipefail
bash test/distro.sh
