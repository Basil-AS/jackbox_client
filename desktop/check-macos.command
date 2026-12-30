#!/bin/sh
set -eu
cd "$(dirname "$0")"
python3 jackboxctl.py test
printf '\nPress Enter to close...'
read -r _ || true
