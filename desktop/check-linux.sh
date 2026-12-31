#!/bin/sh
set -eu
cd "$(dirname "$0")"
if [ -x ./jackboxctl ]; then
    exec ./jackboxctl test
fi
exec python3 jackboxctl.py test
