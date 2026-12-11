#!/usr/bin/env bash
# Slice the test corpus with an AddressSanitizer build of pslice. LeakSanitizer
# runs at exit; any leak not listed in engine/lsan.supp fails the check.
# Usage: engine/leak_check.sh <asan-built pslice>
set -euo pipefail

PSLICE=$(realpath "$1")
ROOT=$(cd "$(dirname "$0")/.." && pwd)
CORPUS="$ROOT/test-corpus"
PROFILE="$CORPUS/orca/ender3pro_profile.3mf"
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT

export ASAN_OPTIONS="${ASAN_OPTIONS:-detect_leaks=1}"
export LSAN_OPTIONS="${LSAN_OPTIONS:-suppressions=$ROOT/engine/lsan.supp:print_suppressions=1}"

# Corpus models the engine must refuse (exit 1) rather than slice.
EXPECTED_REFUSALS=" oversized_300mm "

failed=0
run() {
    local name=$1; shift
    echo "== $name"
    if "$PSLICE" --quiet "$@" -o "$OUT/$name.gcode" >"$OUT/$name.log" 2>&1; then
        if [[ "$EXPECTED_REFUSALS" == *" $name "* ]]; then
            echo "   FAILED: expected a refusal"
            failed=1
        else
            echo "   ok"
        fi
    else
        local code=$?
        # Exit 1 is a slicing refusal. It is fine only for models listed in
        # EXPECTED_REFUSALS; ASan reports and other codes always fail.
        if [[ $code -eq 1 && "$EXPECTED_REFUSALS" == *" $name "* ]] \
            && ! grep -q "Sanitizer" "$OUT/$name.log"; then
            echo "   refused as expected: $(tail -n 1 "$OUT/$name.log")"
        else
            echo "   FAILED (exit $code)"
            cat "$OUT/$name.log"
            failed=1
        fi
    fi
}

for stl in "$CORPUS"/generated/*.stl; do
    run "$(basename "$stl" .stl)" --profile "$PROFILE" "$stl"
done
run project "$PROFILE"
run foreign_3mf --profile "$PROFILE" "$CORPUS/orca/printables_or_prusa.3mf"
run m_test_supports --profile "$CORPUS/golden/m_test_supports.gcode" "$CORPUS/orca/m_test_supports.3mf"

exit $failed
