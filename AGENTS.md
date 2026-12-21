# Project Rules — iPhone Dynamic Island

## Mandatory GitHub Sync After Major Edits

Whenever you complete a **major edit** in this repository (`VinujaHerath/iPhone-Dynamic-Island`) — including new features, subsystem/UI/physics/shader changes, multi-file refactors or bug fixes, dependency/Gradle/SDK updates, or CI/documentation overhauls — you MUST automatically synchronize everything to GitHub before finishing your turn.

### Core Guardrails
1. **Use the `github-sync` skill** (`.agents/skills/github-sync/SKILL.md`) to execute the complete verification, documentation, PR, CI, and merge checklist—covering both major changes and every small detail.
2. **Never push broken or unverified code:** `./gradlew testDebugUnitTest lintDebug assembleDebug --no-daemon` must succeed with 0 test failures and 0 Android Lint errors before pushing.
3. **Keep every supporting detail in sync:** Always review and update `README.md`, `.github/workflows/android-ci.yml`, `.gitignore`, `gradlew` permissions (`100755`), and GitHub repo description/topics whenever affected.
4. **End-to-end management (auto-merge authorized):** The repository owner explicitly prefers the agent to manage GitHub end-to-end. Once `Android CI` passes on the PR, automatically merge the PR into `main`, delete the feature branch on GitHub and locally, and leave the local checkout cleanly on `main`.
5. **Never change repository visibility** (keep it Private unless explicitly instructed) and never force-push to `main`.
