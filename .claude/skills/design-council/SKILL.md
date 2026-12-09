---
name: design-council
description: Design a QualitySpend feature or screen with a fresh designer agent per task and iterate with a council of three reviewers (senior engineer, UI/UX, architect) until every score is at least 9/10, then commit the design plan. Use when Matt types /design-council or asks for a design plan to go through the council.
---

# Design council

Run the design for `$ARGUMENTS` through design → review → revise rounds until every reviewer scores **≥ 9/10**, then
commit the plan. Agents: `designer`, `senior-engineer`, `ux-reviewer`, `architect` (in `.claude/agents/`). The output is
a reviewed design plan, not code; building it is a later `/review-council` run. Matt wants token use kept low; the
rules below exist for that.

## 1. Plan the tasks (you, not an agent)
- Read the request and only the docs it touches. Split it into design tasks that each stand on their own (typically one
  per screen or flow; a small feature is one task). Each task gets a plan file: `design/<feature>/<task>.md`.
- Show Matt the task list in a few lines and ask only about decisions that are genuinely his (product behavior, scope,
  who may do what). Then proceed.
- Note the user's own uncommitted edits (`git status`) so they stay out of every commit.

## 2. For each task
**Design.** Start a **fresh** `designer` agent with a compact brief (≤ 200 words): goal, users and flows, scope
boundaries, plan path, decisions already made, links to related plans from earlier tasks, done criteria. Never resume a
long-lived designer across tasks.

**Review round 1.** Start `senior-engineer`, `ux-reviewer` and `architect` **in parallel** (one message), each with the
task brief, the plan path and the designer's report. Tell each one it is reviewing a **design plan, not a code diff**:
- `ux-reviewer`: against `CLAUDE.md` › Design rules and the existing screens' snapshots: flows and tap counts, design-system
  reuse, states, copy, 150% font, accessibility, color use. No new snapshots exist yet; that is not a must-fix.
- `senior-engineer`: buildability, missing states and edge cases (errors, offline, races, roles, empty data), testability
  (which snapshots and tests the build will need), anything ambiguous enough that a builder would have to guess.
- `architect`: where the logic and data belong (`backend/`, `shared/`, app), the API and DTO shape the design assumes,
  consistency with `shared/CONTRACT.md`, and what iOS and web would reuse.

**Revise loop.** While any score < 9:
1. Merge the must-fix lists. Drop items that contradict `CLAUDE.md` or a decision Matt made; ask Matt only when two
   reviewers conflict on something product-level.
2. Send the designer (fresh, or the same one within this task) only the merged must-fix list.
3. Re-review **narrowly**: only reviewers that scored < 9, each given just its own previous must-fix list.
4. Stop after 4 rounds and report to Matt what's still disputed instead of looping further.

**Nice-to-have ledger.** Nice-to-haves are not fixed in the loop. Keep a running ledger across the whole run: after
every review reply, add each nice-to-have as `[task] [SE|UX|Arch] item (path:section if given)`. Merge duplicates into
one entry listing every reviewer that raised it. Remove an entry only if a later revision actually resolved it (say
which round). Never drop or summarize entries to save space.

## 3. Finish the task
- Read the final plan yourself once, briefly: it must name design-system components, cover states and copy, and list
  open questions. Collect every open question across tasks for Matt.
- Commit the plan files straight to `main` with a small descriptive message, excluding the user's own edits, `.env`,
  `local.properties` and `google-services.json`; push. If git has no identity, use `GIT_AUTHOR_NAME/EMAIL` and
  `GIT_COMMITTER_NAME/EMAIL` matching the existing history.

## 4. Report
Per task, one line: plan path, commit hash, final scores (SE / UX / Arch), rounds taken. Then the open questions for Matt
(each with the designer's recommendation) and the suggested `/review-council` phases to build it. Keep those parts short.

Always end with **Nice-to-haves not done**: the full ledger, every entry, grouped by task, in the ledger format above.
If it is empty, say "none". This list is never shortened, even when the rest of the report is.
