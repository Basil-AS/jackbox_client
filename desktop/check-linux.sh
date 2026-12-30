#!/usr/bin/env sh
set -eu
SCRIPT_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
cd -- "$SCRIPT_DIR"
if ! command -v python3 >/dev/null 2>&1; then
    echo "JackboxCTL: требуется python3 (3.10+) в PATH." >&2
    exit 1
fi
python3 jackboxctl.py test "$@"
if [ -t 0 ] && [ "${JACKBOX_NO_PAUSE:-0}" != "1" ] && [ "$#" -eq 0 ]; then
    printf '\nНажмите Enter для закрытия...'
    read -r _ || true
fi
