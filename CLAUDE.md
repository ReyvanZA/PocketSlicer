# Working rules for PocketSlicer

- Read docs/PLAN.md first. Stay inside v1 scope; anything outside it is a question for the owner.
- Never commit to `main` directly. Every change goes through a pull request, gets an automated
  code review (fix the findings), then the owner's review before merge.
- Every code change comes with unit tests. Run them with
  `python3 -m unittest discover -s tests -t .` and, for the engine, `build/engine/tests/engine_tests`
  plus `python3 tools/golden_check.py --pslice build/engine/pslice --last-digit 1` (build steps in engine/README.md;
  Android test commands are added when that layer arrives). CI must be green before review.
- Fill in every item of the PR template's quality gates, including the code review findings.
- The engine is OrcaSlicer pinned at `v2.5.3`. Do not change the pin without a passing golden-file suite.
- Do not modify upstream Orca sources in place. Keep changes as patches or wrapper code in this repo.
- Native code must pass ASan/LSan with no leaks from PocketSlicer code. Upstream leaks go in a
  reviewed suppression file with a comment explaining each entry.
- Never use "Orca" in the app name or branding. Credit: "Powered by the OrcaSlicer engine".
- Test models: generated ones come from `tools/make_corpus.py`. Real Orca/Bambu 3MFs live in
  `tests/corpus/orca/`.
