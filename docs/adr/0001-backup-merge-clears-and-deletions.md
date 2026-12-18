# ADR 0001: Backup import semantics for clears and deletions (DF-007, DF-010)

Status: **Proposed, not decided.** The current behavior is unchanged by this document.

## Context
Both clients import archives (format v4, readable back to v1) as an additive merge keyed by vocabulary UUID. A blank optional field never clears a populated one, and an archive cannot say that a card was deleted. Consequences today: a cleared example sentence returns on the next import from an older archive, and a deleted card returns when an archive that still contains it is imported. Nothing is lost, which is the safe direction for learning data. The cost is that two devices cannot converge on a deletion.

Terms: **merge** adds and fills; **replace** discards local data first (not offered today); **synchronization** needs deletions and clears to propagate.

## Options
| | A. Keep additive merge (current) | B. Explicit clear markers | C. Tombstones |
|---|---|---|---|
| Archive change | none | per-field `cleared` set (v5-style addition) | `deleted: [{remoteId, deletedAt}]` list |
| Clears propagate | no | yes, when marker is newer | n/a |
| Deletions propagate | no | no | yes, when tombstone is newer than last edit |
| Data-loss risk | none from import | a stale or wrongly clocked marker erases text | a wrongly clocked or replayed tombstone deletes a card and its review history |
| Clock-skew sensitivity | low | high | high |
| Old clients | fully compatible | ignore markers (re-fill them), so mixed fleets diverge | ignore tombstones (resurrect) |
| Work | none | both clients, fixtures, migration of exports, UI wording | same, plus tombstone retention/expiry and an undo path |

## Requirements any change must meet
- Never silently change what an existing archive means; bump the format version and keep v1–v4 readers.
- Deletion must keep the existing review-event isolation rule (events never attach to an unrelated card).
- Import preview and a pre-import snapshot before any destructive effect.
- Shared fixtures in `contracts/` must cover newer/older/equal timestamps, repeated import, and skewed clocks, and run on both clients.

## Recommendation
Keep A. Make the behavior visible instead: the success message already says "merged, not replaced"; add an import preview only if learners report surprise. If product wants cross-device deletion, prefer C for deletions only (cards are discrete), keep clears out of scope, and require a separate decision on retention and undo. This needs a product owner's decision; no format change is made here.
