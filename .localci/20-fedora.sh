#!/bin/bash
# localci.image: registry.fedoraproject.org/fedora:latest
# localci.timeout: 20m
set -euo pipefail
bash test/distro.sh
