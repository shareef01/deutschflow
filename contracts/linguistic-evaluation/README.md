# Linguistic evaluation (infrastructure only)

`schema.json` defines version 1 of the case format. `seed-cases.json` holds 14 **draft** cases written from standard German reference-grammar facts by the engineering assistant. **None has been reviewed by a human German expert**, so none counts toward an authoritative score. The runner (`web/src/lib/eval/runner.ts`) reports the authoritative score as "no verified cases" until at least one case has `provenance.status: "verified"` with a named reviewer and date.

Rules: ground truth must come from an independent source, never from the model being evaluated; a case can only be promoted to `verified` by a human reviewer; the runner takes any provider function, so no live or paid model is needed for the tests (they use a scripted mock).

This is not a validation of any model's German. The 450-case target in the reference audit is a separate, human-led corpus phase.
