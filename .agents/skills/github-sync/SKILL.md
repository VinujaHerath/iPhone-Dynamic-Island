---
name: github-sync
description: >-
  End-to-end GitHub synchronization workflow for VinujaHerath/iPhone-Dynamic-Island.
  Use after every major code, architecture, UI, dependency, test, or CI edit to run
  full Gradle verification, sync README/docs/CI/hygiene details, push cleanly on a
  feature branch, open a detailed PR, verify green Android CI, merge into main, and
  clean up branches automatically.
---

# GitHub Full-Detail Project Sync (`iPhone-Dynamic-Island`)

Follow every step below in order whenever a major edit is completed in `VinujaHerath/iPhone-Dynamic-Island`.

## 1. Local Quality Gate
Run the full local verification suite from the repository root:
```bash
./gradlew testDebugUnitTest lintDebug assembleDebug --no-daemon
```
Confirm all of the following before touching Git:
- Exit code `0` (`BUILD SUCCESSFUL`).
- **0 failed / 0 skipped** JVM unit tests; note the exact passing test count and test suites.
- **0 Android Lint errors** (fix any newly introduced lint warnings in project code).
- Clean Debug APK built at `app/build/outputs/apk/debug/app-debug.apk`.

## 2. Small-Detail & Documentation Audit
Before committing, verify every supporting detail so nothing drifts out of sync:
- **`README.md`**: Update architecture/module lists, phase or feature descriptions, test counts, UI controls, SDK/tooling versions, or build/install commands if anything changed.
- **CI Workflow (`.github/workflows/android-ci.yml`)**: Update Gradle tasks, JDK version, or artifact upload paths if build behavior changed.
- **Git Hygiene**:
  - Run `git status` and ensure no build outputs (`app/build/`, `.gradle/`, `.kotlin/`, `*.apk`), `local.properties`, temporary scratch files, or secrets are tracked or untracked.
  - Ensure `gradlew` has executable mode (`100755`) and `gradle/wrapper/gradle-wrapper.jar` remains intact if Gradle was updated.
  - Ensure `LICENSE` and `.gitignore` remain intact and accurate.

## 3. Branch & Clean Commits
> Always run `git` and `gh` in separate commands; never chain them on one line and never run `gh auth setup-git`.

1. Ensure you start from an up-to-date `main` (or create a clean descriptive feature branch if you edited on `main`):
   - Branch naming: `feat/<short-topic>`, `fix/<short-topic>`, `refactor/<short-topic>`, or `chore/<short-topic>`.
2. Split logically distinct concerns (e.g., code + tests vs. docs/CI) into clean, bisect-safe commits using Conventional Commits (`feat:`, `fix:`, `refactor:`, `docs:`, `chore:`).
3. Include a detailed commit body listing exact modules, behavioral/math changes, bug fixes, edge cases, and test updates.
4. Push the branch with upstream tracking:
   ```bash
   git push -u origin <branch-name>
   ```

## 4. Open a Thorough Pull Request
Open a Pull Request targeting `main` via `gh pr create`:
```bash
gh pr create --repo VinujaHerath/iPhone-Dynamic-Island \
  --base main --head <branch-name> \
  --title "<conventional summary title>" \
  --body "..."
```
- **REST Fallback:** If `gh pr create` fails with `HTTP 403` (GraphQL write restriction), use:
  ```bash
  gh api -X POST repos/VinujaHerath/iPhone-Dynamic-Island/pulls \
    -f title="..." -f body="..." -f head="<branch-name>" -f base="main"
  ```
- **Required PR Body Sections:**
  - **Summary & Motivation**: Why the change was made.
  - **Detailed Breakdown (Major & Small Changes)**: Every modified subsystem, file, behavior/API/math change, edge case handled, and supporting update (`README.md`, CI, tests, hygiene).
  - **Verification**: Exact `./gradlew` command, passing test count, Android Lint result, and Debug APK verification.

## 5. Update Repository Metadata (When Relevant)
If the change introduces major new technologies, capabilities, or shifts the project description, update the GitHub repo metadata via `gh repo edit`:
```bash
gh repo edit VinujaHerath/iPhone-Dynamic-Island \
  --description "..." \
  --add-topic <topic>
```
- Never change repository visibility (keep Private unless the user explicitly asks).

## 6. Verify GitHub Actions (`Android CI`)
Confirm the `Android CI` workflow triggered on the PR completes with `conclusion: success`:
```bash
gh run list -R VinujaHerath/iPhone-Dynamic-Island --limit 5 \
  --json databaseId,workflowName,headBranch,event,status,conclusion,url
```
Watch the PR workflow run until completion:
```bash
gh run watch <run-id> -R VinujaHerath/iPhone-Dynamic-Island --exit-status
```
- Verify artifacts (`dynamic-island-debug-apk` and `test-and-lint-reports`) uploaded cleanly.
- If CI fails, inspect logs (`gh run view --log-failed --job=<job-id>`), fix on the feature branch, push, and re-verify before merging.

## 7. Merge & Clean Up Automatically
Once `Android CI` is green and the PR is cleanly mergeable:
1. Merge the PR and delete the remote feature branch:
   ```bash
   gh pr merge <pr-number> -R VinujaHerath/iPhone-Dynamic-Island --merge --delete-branch
   ```
   *(REST fallback if GraphQL returns `HTTP 403`: `gh api -X PUT repos/VinujaHerath/iPhone-Dynamic-Island/pulls/<pr-number>/merge -f merge_method=merge` followed by `gh api -X DELETE repos/VinujaHerath/iPhone-Dynamic-Island/git/refs/heads/<branch-name>`.)*
2. Sync the local checkout cleanly onto `main` in a separate `git` command:
   ```bash
   git checkout main && git pull --ff-only origin main && git branch -d <branch-name> && git fetch --prune origin && git status -sb
   ```

## 8. Final User Summary
Report clearly and concisely:
- Merged PR URL and merge commit SHA
- GitHub Actions `Android CI` status (and reminder that the latest `dynamic-island-debug-apk` is ready under **Actions → Artifacts**)
- Summary of both major changes and small supporting updates (`README.md`, tests, lint, metadata)
- Confirmation that `main` is up to date and no manual GitHub action is needed
