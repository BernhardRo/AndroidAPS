# Development guidelines

The Eversense plugin is the main focus of development in this repository.

- When the Eversense UI changes, update the plugin's README and technical documentation (`TECHNICAL.md`) in the same change. Refresh the screenshots of the affected screens and states so they match the current UI.
- Include all relevant translations in the same change whenever user-facing text is added or changed. Check affected labels, messages, and descriptions across supported locales.
- Keep the plugin's in-app README link aligned with the implementation. When working in a different repository, fork, or branch, update the link to point to the matching README in that repository and branch. Account for changes to the README path when the plugin moves.

## Stay close to upstream

- Prefer the upstream implementation when it covers the same behavior. Use upstream code and extension points as the basis for comparable features and merge resolutions.
- Preserve fork-specific capabilities where upstream lacks equivalent behavior. Integrate them with the smallest change the feature requires.

## Keep dev_ai changes scoped to dev41

- Keep the diff from the dev41 base as small as the requested behavior allows. Keep AI assistant code in `plugins/assistant` and reuse existing extension points in the app.
- Change shared code only where the feature needs a concrete integration. Preserve existing behavior for callers outside the feature and avoid unrelated refactors or formatting churn.
- Before committing, review the merge-base diff against dev41, especially changes outside `plugins/assistant`, and remove unnecessary changes.

## Review before committing or pushing

- Review the full diff and trace each changed workflow from its entry point through success, failure, and retry. Where relevant, verify that interrupted or partially successful operations can resume without losing or repeating work.
- Search for remaining references when code or UI is removed or replaced. Check production code, resources, tests, and golden fixtures. Test references alone do not establish that production code is still used. Remove obsolete artifacts while preserving useful coverage.
- Cross-check the plugin README and TECHNICAL.md against the current implementation and user-visible behavior. Update every affected section, including examples, diagrams, and screenshots where applicable.

## Checks before pushing to GitHub

- Review the complete outgoing diff against the destination branch. Check correctness, regressions, edge cases, and whether the tests and documentation cover the changed behavior.
- Run the repository's static analysis checks for the affected modules, such as Android Lint for Android code, and run `git diff --check` on the outgoing diff. Fix findings introduced by the changes and rerun the affected checks before pushing.
- If a required check cannot run or a new finding cannot be resolved, report the specific blocker and get approval before pushing. Report any existing findings that affect the change separately.
