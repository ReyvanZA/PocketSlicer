#!/usr/bin/env bash
set -euo pipefail

PSLICE=$(realpath "$1")
ROOT=$(cd "$(dirname "$0")/.." && pwd)
CORPUS="$ROOT/tests/corpus"
PROFILE="$CORPUS/orca/ender3pro_profile.3mf"
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT

export ASAN_OPTIONS="${ASAN_OPTIONS:-detect_leaks=1}"
export LSAN_OPTIONS="${LSAN_OPTIONS:-suppressions=$ROOT/engine/lsan.supp:print_suppressions=1}"

# Read, but not sliced: too large for the bed, and a plate whose damaged file has lost two of its faces.
EXPECTED_REFUSALS=" oversized_300mm step_lines_lost "
# Files that cannot be read at all: pslice says why and exits with 2.
EXPECTED_UNREADABLE=" step_cut_short step_no_solid "

failed=0
run() {
    local name=$1; shift
    echo "== $name"
    if "$PSLICE" --quiet "$@" -o "$OUT/$name.gcode" >"$OUT/$name.log" 2>&1; then
        if [[ "$EXPECTED_REFUSALS" == *" $name "* || "$EXPECTED_UNREADABLE" == *" $name "* ]]; then
            echo "   FAILED: expected a refusal"
            failed=1
        else
            echo "   ok"
        fi
    else
        local code=$?
        if [[ $code -eq 1 && "$EXPECTED_REFUSALS" == *" $name "* ]] \
            && ! grep -q "Sanitizer" "$OUT/$name.log"; then
            echo "   refused as expected: $(tail -n 1 "$OUT/$name.log")"
        elif [[ $code -eq 2 && "$EXPECTED_UNREADABLE" == *" $name "* ]] \
            && ! grep -q "Sanitizer" "$OUT/$name.log"; then
            echo "   not read, as expected: $(tail -n 1 "$OUT/$name.log")"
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
run project_object_settings --profile "$PROFILE" "$CORPUS/generated/project_object_settings.3mf"
run foreign_3mf --profile "$PROFILE" "$CORPUS/orca/printables_or_prusa.3mf"
for test in pressure_advance temperature retraction flow_rate_1 flow_rate_2; do
    run "calibration_$test" --profile "$PROFILE" "$CORPUS/generated/calibration_$test.pscal"
done
# STEP files go through the CAD kernel (OCCT): the ones it reads, the damaged ones it reads in
# part, and the ones it gives up on.
for step in box.step cylinder.stp assembly.step names_another_file.step mixed_up_references.step scrap.step lines_lost.step cut_short.step no_solid.step; do
    run "step_${step%.*}" --profile "$PROFILE" "$CORPUS/generated/$step"
done
run m_test_supports --profile "$CORPUS/golden/m_test_supports.gcode" "$CORPUS/orca/m_test_supports.3mf"

exit $failed
