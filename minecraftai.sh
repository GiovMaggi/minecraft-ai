#!/bin/sh
# Plays Minecraft with an AI friend. Works on Fedora, Debian/Ubuntu, Arch and their relatives.
#   ./minecraftai.sh          open the world (the bot joins, then your own Minecraft)
#   ./minecraftai.sh stop     save the world and close everything
#   ./minecraftai.sh help     all commands
# Everything it needs comes from this project, apart from Minecraft itself (from Mojang).
set -eu

VERSION=1.0.0
REPO=https://github.com/GiovMaggi/minecraft-ai
JAVA_FILE=OpenJDK25U-jre_x64_linux_hotspot_25.0.5.1_2.tar.gz
JAVA_SHA256=2edef9e4f81ec5ee426d023336d4cfbd7b4644e99884e7a73a6a867b70b17acf
JAVA_FOLDER="java-2edef9e4f81ec5ee"

say() { printf '%s\n' "$*"; }
die() { printf '\n%s\n' "$*" >&2; exit 1; }
have() { command -v "$1" >/dev/null 2>&1; }

download() { # url file
  if have curl; then
    curl -fL --retry 3 --connect-timeout 20 --progress-bar -o "$2.part" "$1" || return 1
  elif have wget; then
    wget -q --tries=3 --timeout=30 -O "$2.part" "$1" || return 1
  else
    die "Please install curl first, for example:
  Fedora:  sudo dnf install curl
  Debian:  sudo apt install curl
  Arch:    sudo pacman -S curl"
  fi
  mv -f "$2.part" "$2"
}

main() {
  [ "$(uname -s)" = Linux ] || die "This script is for Linux. On Windows use minecraftai.ps1."
  case "$(uname -m)" in x86_64 | amd64) ;; *) die "This needs a 64-bit Intel or AMD computer." ;; esac
  [ "$(id -u)" != 0 ] || [ -n "${MINECRAFT_AI_ALLOW_ROOT:-}" ] || die "Run this as your normal user, not as root."
  have tar || die "Please install tar and gzip first."

  # Without a UTF-8 locale Java cannot open folders with accents in their names.
  case "${LC_ALL:-${LC_CTYPE:-${LANG:-}}}" in
    *[Uu][Tt][Ff]*) ;;
    *) export LC_ALL=C.UTF-8 ;;
  esac

  home=${MINECRAFT_AI_HOME:-${XDG_DATA_HOME:-$HOME/.local/share}/minecraft-ai}
  assets=${MINECRAFT_AI_ASSETS:-$REPO/releases/download/v$VERSION}
  mkdir -p "$home/cache"

  # Next to this script when you downloaded the whole project; otherwise fetched once.
  source=
  here=
  if [ -f "$0" ]; then
    case "$0" in *minecraftai*) here=$(CDPATH='' cd -- "$(dirname -- "$0")" && pwd) ;; esac
  fi
  if [ -n "$here" ] && [ -f "$here/minecraft-ai.jar" ] && [ -f "$here/vendor/SHA256SUMS" ]; then
    source=$here
  else
    source=$home/app-$VERSION
    if [ ! -f "$source/minecraft-ai.jar" ]; then
      say "Downloading minecraft-ai $VERSION..."
      download "$assets/minecraft-ai-$VERSION.tar.gz" "$home/cache/app.tar.gz" ||
        die "The download failed. Check your internet connection and try again."
      rm -rf "$source.new"
      mkdir -p "$source.new"
      tar -xzf "$home/cache/app.tar.gz" -C "$source.new" --strip-components=1 || die "The download is damaged. Try again."
      rm -rf "$source"
      mv "$source.new" "$source"
      rm -f "$home/cache/app.tar.gz"
    fi
  fi

  java=$home/$JAVA_FOLDER/bin/java
  if [ ! -x "$java" ]; then
    say "Downloading Java (once)..."
    file=$home/cache/$JAVA_FILE
    download "$assets/$JAVA_FILE" "$file" || die "The Java download failed. Check your internet connection and try again."
    printf '%s  %s\n' "$JAVA_SHA256" "$file" | sha256sum -c - >/dev/null 2>&1 || {
      rm -f "$file"
      die "The Java download is damaged. Try again."
    }
    folder=$home/$JAVA_FOLDER
    rm -rf "$folder.new"
    mkdir -p "$folder.new"
    tar -xzf "$file" -C "$folder.new" --strip-components=1
    rm -rf "$folder"
    mv "$folder.new" "$folder"
    rm -f "$file"
  fi

  set -- -Xmx256m -Dfile.encoding=UTF-8 "-Dmcai.home=$home" "-Dmcai.source=$source" -jar "$source/minecraft-ai.jar" "$@"
  # With "curl | sh" standard input is this script itself, so questions must go to the terminal.
  if [ -t 0 ] || [ -n "$here" ]; then
    exec "$java" "$@"
  elif (: </dev/tty) 2>/dev/null; then
    exec "$java" "$@" </dev/tty
  else
    exec "$java" "$@" </dev/null
  fi
}

main "$@"
