#!/usr/bin/env bash
set -euo pipefail

HERE=$(cd "$(dirname "$0")" && pwd)
DEST=${1:-"$HERE/third_party/OrcaSlicer"}
ORCA_URL=https://github.com/SoftFever/OrcaSlicer
ORCA_TAG=v2.5.3
ORCA_COMMIT=40c05129f566f3aef354ef4f9a6b3761fc678365

if [[ -d "$DEST/.git" ]]; then
    got=$(git -C "$DEST" rev-parse HEAD)
    if [[ "$got" != "$ORCA_COMMIT" ]]; then
        echo "error: $DEST is at $got, expected $ORCA_COMMIT. Remove it and rerun." >&2
        exit 1
    fi
    echo "Resetting existing checkout to $ORCA_TAG and reapplying patches"
    git -C "$DEST" reset -q --hard "$ORCA_COMMIT"
    git -C "$DEST" clean -qfd
else
    mkdir -p "$(dirname "$DEST")"
    git -c advice.detachedHead=false clone -q --depth 1 --branch "$ORCA_TAG" "$ORCA_URL" "$DEST"
    got=$(git -C "$DEST" rev-parse HEAD)
    if [[ "$got" != "$ORCA_COMMIT" ]]; then
        echo "error: tag $ORCA_TAG resolved to $got, expected $ORCA_COMMIT" >&2
        exit 1
    fi
fi

for p in "$HERE"/patches/*.patch; do
    echo "Applying $(basename "$p")"
    git -C "$DEST" apply --whitespace=nowarn "$p"
done
