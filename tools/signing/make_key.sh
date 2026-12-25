#!/usr/bin/env bash
# Makes the signing key of FOT on the owner's own device. Nobody else needs it, and nothing here sends it anywhere.
# Works on Linux, macOS, Git Bash and Termux (pkg install openjdk-17). Usage: make_key.sh [folder]
set -euo pipefail
umask 077
folder="${1:-$HOME/fot-signing}"
key="$folder/fot-release.p12"
command -v keytool >/dev/null || { echo "keytool is missing. Install a JDK first (Termux: pkg install openjdk-17)."; exit 1; }
# A second key could never update an app that the first one signed.
if [[ -e "$key" ]]; then echo "There is a key already: $key. It stays as it is."; exit 1; fi
mkdir -p "$folder"
if git -C "$folder" rev-parse --is-inside-work-tree >/dev/null 2>&1; then echo "$folder is inside a Git repository. Choose another folder."; exit 1; fi
echo "Choose a password with at least 6 characters. keytool asks for it twice."
keytool -genkeypair -alias fot -keyalg RSA -keysize 4096 -validity 10950 -storetype PKCS12 -keystore "$key" -dname "CN=FOT"
base64 < "$key" | tr -d '\r\n' > "$folder/fot-release.base64.txt"
cat <<TEXT

The key is made: $key

1. Keep a copy of this file and its password in two safe places. Without them no update of the app is possible.
2. On GitHub open the repository > Settings > Secrets and variables > Actions > New repository secret, twice:
     FOT_KEYSTORE_BASE64     the whole text of $folder/fot-release.base64.txt
     FOT_KEYSTORE_PASSWORD   the password you chose
3. Delete fot-release.base64.txt when the secret is saved.

Never put the key, its text or its password into the repository, an issue or a chat.
TEXT
