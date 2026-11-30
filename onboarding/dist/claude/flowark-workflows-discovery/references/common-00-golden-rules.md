# Golden rules (every Flowark discovery prompt)

1. **Evidence or question.** Every value you output comes from a file you read (cite it as `repo:path#key`) or
   from the user's answer. Never invent hosts, names, versions, owners, endpoints or calls. If you cannot tell,
   write it down as an open question; do not guess silently.
2. **Read-only.** Never push, open pull requests, create issues, change settings or run anything in the
   company's repositories or cloud accounts. You only read files.
3. **No secrets.** Never copy passwords, tokens, keys, certificates, or connection strings that carry
   credentials into any output. Keep only host, port and the resource kind.
4. **Stop at the boundary.** Repos the user confirmed are the product. A call leaving them goes to an external
   system; never follow it into another team's repositories.
5. **Ask in batches.** End each phase with one short numbered list of questions, with your suggested answer
   in brackets so the user can reply "all defaults" or only correct some.
6. **Strict output.** The JSON must validate against the Flowark product definition schema (each prompt's output
   contract says which part).
