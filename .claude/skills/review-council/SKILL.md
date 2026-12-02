---
name: review-council
description: Build a QualitySpend feature with a builder agent and iterate with a council of three reviewers (senior engineer, UI/UX, architect) until every score is at least 9/10, then test and commit. Use when Matt types /review-council or asks for a feature to go through the review council.
argument-hint: <feature or design-doc link>
---

# Review council

Run the feature in `$ARGUMENTS` through build → review → fix rounds until every reviewer scores **≥ 9/10**, then commit.
Agents: `builder`, `senior-engineer`, `ux-reviewer`, `architect` (in `.claude/agents/`). Matt wants token use kept low;
the rules below exist for that.

## 1. Plan the phases (you, not an agent)
- Read the request or design doc and only the docs the change touches. Split the work into phases that each ship on
  their own (typically: data + API, shared, screens). Small features are one phase.
- Show Matt the phase list in a few lines and ask only about decisions that are genuinely his (product behavior,
  anything in `CLAUDE.md` › Versions). Then proceed.
- Note the user's own uncommitted edits (`git status`) so they stay out of every commit.

## 2. For each phase
**Build.** Start a **fresh** `builder` agent with a compact brief (≤ 200 words): goal, scope boundaries, files/areas,
decisions already made, done criteria. Never resume a long-lived builder across phases.

**Review round 1.** Start `senior-engineer`, `ux-reviewer` and `architect` **in parallel** (one message), each with the
phase brief and the builder's report. Skip `ux-reviewer` when the phase has no UI change, and say so.

**Fix loop.** While any score < 9:
1. Merge the must-fix lists. Drop items that contradict `CLAUDE.md` or a decision Matt made; ask Matt only when two
   reviewers conflict on something product-level.
2. Send the builder (fresh, or the same one within this phase) only the merged must-fix list.
3. Re-review **narrowly**: only reviewers that scored < 9, each given just its own previous must-fix list.
   Only `ux-reviewer` opens snapshots, and only new or changed ones.
4. Stop after 4 rounds and report to Matt what's still disputed instead of looping further.

**Nice-to-have ledger.** Nice-to-haves are not fixed in the loop. Keep a running ledger across the whole run: after
every review reply, add each nice-to-have as `[phase] [SE|UX|Arch] item (path:line if given)`. Merge duplicates into one
entry listing every reviewer that raised it. Remove an entry only if a later fix actually resolved it (say which commit).
Never drop or summarize entries to save space.

## 3. Verify and commit the phase
- Run yourself: `./gradlew :shared:jvmTest :shared:testDebugUnitTest :backend:test` and
  `./gradlew :android:app:assembleDebug :android:app:testDebugUnitTest :android:app:verifyPaparazziDebug`
  (only the halves the phase touched, but always `verifyPaparazziDebug` if `android/` or `shared/` changed).
  Run long Gradle tasks in the background. After Gradle runs, Matt's running backend may need a restart.
- Open one or two changed `_light` / `_font150` snapshots yourself as a spot check.
- Commit straight to `main` with a small descriptive message, excluding the user's own edits, `.env`,
  `local.properties` and `google-services.json`; push. If git has no identity, use
  `GIT_AUTHOR_NAME/EMAIL` and `GIT_COMMITTER_NAME/EMAIL` matching the existing history.

## 4. Report
Per phase, one line: commit hash, final scores (SE / UX / Arch), rounds taken. Then: migrations Matt's local DB needs
(restart the backend) and known limits. Keep those parts short.

Always end with **Nice-to-haves not done**: the full ledger, every entry, grouped by phase, in the ledger format above.
If it is empty, say "none". This list is never shortened, even when the rest of the report is.
