#!/bin/sh
set -eu
cd "$(dirname "$0")"
if [ -x ./jackboxctl ]; then
    ./jackboxctl test
else
    python3 jackboxctl.py test
fi
printf '\nPress Enter to close...'
read -r _ || true
