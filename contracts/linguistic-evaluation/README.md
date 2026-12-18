# Linguistic evaluation (infrastructure only)

`schema.json` defines version 1 of the case format. `seed-cases.json` holds 14 **draft** cases written from standard German reference-grammar facts by the engineering assistant. **None has been reviewed by a human German expert**, so none counts toward an authoritative score. The runner (`web/src/lib/eval/runner.ts`) reports the authoritative score as "no verified cases" until at least one case has `provenance.status: "verified"` with a named reviewer and date.

Rules: ground truth must come from an independent source, never from the model being evaluated; a case can only be promoted to `verified` by a human reviewer; the runner takes any provider function, so no live or paid model is needed for the tests (they use a scripted mock).

This is not a validation of any model's German. The 450-case target in the reference audit is a separate, human-led corpus phase.

## Limits (stated plainly)

- The runtime validator (`web/src/lib/eval/runner.ts`, `validateCaseSet`) enforces the shape in `schema.json` and rejects model-sourced "verified" cases. It cannot establish that a human verified anything: `source` and `reviewer` are free text. A case is only as verified as the person who set `status: "verified"`; the owner's own review is the gate. All 24 seed cases are `draft`.
- Scoring is lexical. `contains-all` checks that the listed words occur (whole words, case-insensitive); it does not understand negation, contradiction, inflection or synonymy ("Es ist nicht gut" passes, "Guten Morgen" fails against `gut`+`morgen`). A pass rate is evidence about string matching, not about educational accuracy.
