#!/usr/bin/env bash
# Starts the bridge: run.sh [demo|live]. The first start downloads the official SDK from Dukascopy (42 MB).
set -euo pipefail
cd "$(dirname "$0")"
work="${FOT_BRIDGE_HOME:-$HOME/.fot-jforex-bridge}"
lib="$work/sdk"
umask 077
mkdir -p "$lib"

command -v javac >/dev/null && command -v curl >/dev/null || { echo "Install a JDK (17 or later) and curl first. In Termux: pkg install openjdk-21 curl" >&2; exit 1; }
[ "$(javac -version 2>&1 | grep -oE '^javac [0-9]+' | grep -oE '[0-9]+')" -ge 17 ] || { echo "The bridge needs Java 17 or later." >&2; exit 1; }

class_path=""
missing=()
while read -r sum url; do
  case "$sum" in ''|'#'*) continue;; esac
  [ -f "$lib/${url##*/}" ] || missing+=("$url")
  class_path="$class_path:$lib/${url##*/}"
done < sdk.lock

if [ ${#missing[@]} -gt 0 ]; then
  echo "Downloading ${#missing[@]} files"
  new="$work/download"
  rm -rf "$new"
  mkdir -p "$new"
  # One curl for all files keeps one connection. The server of the bank refuses many connections in a short time.
  (cd "$new" && curl -fsS --proto '=https' --retry 3 --retry-delay 20 --remote-name-all "${missing[@]}") || echo "Not every file came." >&2
  while read -r sum url; do
    file="$new/${url##*/}"
    [ -f "$file" ] || continue
    # A file that is not the known one is never run.
    echo "$sum  $file" | sha256sum -c --status || { echo "${url##*/} is not the expected file. Nothing was started." >&2; exit 1; }
    mv "$file" "$lib/"
  done < sdk.lock
  for url in "${missing[@]}"; do
    [ -f "$lib/${url##*/}" ] || { echo "${url##*/} is missing. Wait some minutes and start again. Finished files are kept." >&2; exit 1; }
  done
fi

classes="$work/classes"
rm -rf "$classes"
mkdir -p "$classes"
javac -nowarn --release 17 -cp "${class_path#:}" -d "$classes" src/com/fot/bridge/*.java

# Android stops programs in the background unless Termux holds this lock.
if command -v termux-wake-lock >/dev/null; then termux-wake-lock; trap termux-wake-unlock EXIT; fi
java -Djava.awt.headless=true -Dlog4j.configuration="file:$PWD/log4j.properties" -Dfot.bridge.log="$work/sdk.log" -Xmx512m -cp "$classes$class_path" com.fot.bridge.Main "$@"
