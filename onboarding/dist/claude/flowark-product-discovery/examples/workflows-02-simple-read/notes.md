# Why this output

- **Simple flows count (30).** One read of one table is a real flow and becomes a workflow. It is tagged `simple`:
  one boundary call that only reads.
- **The gateway hop counts as part of the flow.** The gateway → service hop is a connection, but `simple` counts
  only the boundary calls the business logic makes. Here that is the single database read.
- **Codes (60).** `404` comes from the exception handler, and `200` is the default.
