#!/usr/bin/env bash
# Fetch the pinned OrcaSlicer source and apply PocketSlicer's patches.
# Usage: engine/fetch_orca.sh [dest]   (default: engine/third_party/OrcaSlicer)
# Upstream sources are never edited in this repo; every change is a patch here.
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
    # Always start from the pristine tag so a stale or hand-edited tree never
    # survives: discard local changes, then reapply every patch below.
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
