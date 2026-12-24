#!/usr/bin/env bash
# Tests the bridge without the SDK and without an account.
set -euo pipefail
cd "$(dirname "$0")/.."
out="$(mktemp -d)"
trap 'rm -rf "$out"' EXIT
src=src/com/fot/bridge
javac --release 17 -Xlint:all -Werror -d "$out" $src/{Market,Json,BridgeServer,PairingCode}.java test/com/fot/bridge/*.java
java -cp "$out" com.fot.bridge.BridgeServerTest
