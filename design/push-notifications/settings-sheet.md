# Notifications settings: the Accounts sheet (amends settings.md, Matt, Dec 23 2026)

Matt's call: the `Notifications` row in Accounts opens a **bottom sheet**, not the pushed screen of settings.md §2.2.
The sheet has an on/off switch per event and quiet hours; when quiet hours are on, their two times can be changed in
the sheet. Everything finer (warn %, per-category switches, how early, smallest charge, weekly charges, digest and
upcoming times, unmute lists) is **not in v1 of the UI**: those settings keep their server defaults (events.md §5).
The pushed screen of settings.md §2.2 stays the plan for later.

Everything not changed here stands as written in settings.md: the entry row (§2.1, including the trailing `Off`), the
permission states and banner (§3.2), when the OS permission is asked (§0, §2.7: only from the notifications UI, never
at launch), the shared `NotificationSettingsRepository` and its states (§3.1), the role rules (§3.3), copy (§4), color
and accessibility (§5). Read "screen" there as "sheet".

## The sheet (`FeatureSheet` / iOS `qsSheet`), title "Notifications"

```
Notifications                                              (sheet title)

┌ permission banner (only when needed, settings.md §3.2) ┐
│ [BellOff] Turn on notifications … [ Turn on ]          │
└────────────────────────────────────────────────────────┘
┌ QsListCard ────────────────────────────────────────────┐
│ Over budget                                    [ on ]  │ QsLabeledSwitch (overBudget)
│ When a category goes over its budget this month.       │
│ ─────────────────────────────────────────────────────  │
│ Bank needs re-auth                             [ on ]  │ owner only (reauth)
│ When a bank stops syncing until you sign in again.     │
│ ─────────────────────────────────────────────────────  │
│ Upcoming charges                               [ on ]  │ (upcoming)
│ A reminder before a recurring charge is due.           │
│ ─────────────────────────────────────────────────────  │
│ Purchases to review                            [off ]  │ (digest)
│ A daily note when new purchases are waiting.           │
└────────────────────────────────────────────────────────┘
┌ QsListCard ────────────────────────────────────────────┐
│ Quiet hours                                    [ on ]  │ (quietHours)
│ Alerts wait until quiet hours end.                     │
│ ───────────── (only while Quiet hours is on) ────────  │
│ Starts                                  10:00 PM   ›   │ NavigationRow
│ Ends                                     7:00 AM   ›   │ NavigationRow
└────────────────────────────────────────────────────────┘
```

- Switch rows use the existing settings fields and endpoints (events.md §5, N1a); every tap saves at once,
  optimistically, rolling back with `AppError.message` on failure. No Save or Done.
- Descriptions and labels come from settings.md §4 where it has them; new strings go in shared `NotificationCopy` /
  the shared settings display, so Android and iOS read the same words.
- **Times without stacking sheets:** tapping `Starts` or `Ends` swaps the sheet's content to settings.md §2.5's time
  list (48 half-hour options, current one checked; title "Quiet hours start" / "Quiet hours end", with a back
  affordance). Tapping a time saves it and returns to the main content. Never a second sheet over this one.
- Turning on a switch while OS permission was never asked asks for it (settings.md §2.7), as the screen would.
- Loading: the sheet opens at once with a skeleton for the cards; load errors use `AppError.readMessage` with Retry.
- 150% font: rows stack per `isLargeFontScale()`; nothing clips. Touch targets ≥ 48dp. TalkBack/VoiceOver read each
  switch's label, description and state.
- Web: out of scope (settings.md).

## Snapshots
Android Paparazzi and iOS twins, each light, dark and 150%: owner defaults; member (no re-auth row); everything on;
quiet hours off (no time rows); the time list; permission banner; loading; load error.
