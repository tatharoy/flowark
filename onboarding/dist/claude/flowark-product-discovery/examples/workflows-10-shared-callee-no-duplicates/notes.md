# Why this output

- **No workflow for DEF's endpoint (70).**
  - `def-payment-api http POST /payments` has two product callers and no outside route, so it is `inlined` in both
    callers' workflows.
  - It was scanned first. Because classification waits until every repo is indexed, it was never emitted on its own.
- **Two workflows, both with the DEF hop.** ABC and XYZ are different entries, so these are different flows, and
  both show DEF's work.
- **The shared table appears twice.** Both workflows write `payments` through DEF. Resources repeat; only entry
  points are deduplicated.
