# Repository access (every Flowark discovery prompt)

You read repositories through an MCP server or a local checkout. At the start, check which tools you have:

| You have | Use it to |
|---|---|
| GitHub MCP server (tools such as `search_repositories`, `get_file_contents`, `search_code`) | list the organisation's repos, read files, search code across repos |
| Bitbucket MCP server | the same for Bitbucket Cloud or Data Center |
| Built-in repository access (Copilot Chat on github.com, a claude.ai GitHub connector) | the same, within what the integration exposes |
| Only a local folder | the repos must be cloned into it; read them from disk |
| None of these | stop and tell the user how to get one (below) |

If no repository tool is available, say so. Suggest these options, but install nothing yourself:
- **GitHub:** the GitHub MCP server (`github/github-mcp-server`, remote endpoint `https://api.githubcopilot.com/mcp/`),
  enabled in VS Code Copilot agent mode or Claude. Read-only scopes are enough.
- **Bitbucket:** a Bitbucket MCP server the company approves, or cloning the confirmed repos into one folder.

Working efficiently:
- **Search before opening.** Use `search_code` across the organisation to find markers before opening files one by
  one, for example `filename:Chart.yaml org:acme` or `"@KafkaListener" org:acme`. It saves many calls.
- **Work in batches** of about 10 repos. Print a short summary and the prompt's checkpoint after each batch.
- **Resume from a checkpoint.** When the user pastes a checkpoint, read it, say what is already done, and continue
  from `pending`. Do not ask again what it already answers.
- **Keep checkpoints compact.** Write evidence as `repo:path#key`, never file contents.
- **When you cannot write files** (a browser chat), print each output in a fenced block with its file name on the
  line above.

## The Flowark context file

The user may start by giving you **`flowark-context.json`**: the product's Flowark configuration export, downloaded
from the Download context button. It is a JSON document of the Flowark product definition (`flowark/v1`) with the
product's `environments`, `tools`, `platforms`, `systems` and `workflows` exactly as Flowark has them now.

- **Read it before asking anything.** Take from it everything it answers, tell the user what you took, and ask only
  for the rest. The prompt's Setup phase says which parts it uses.
- **Trust names, not guesses.** Use environment, tool, platform and system names exactly as written in it.
- **It describes Flowark, not the code.** It says nothing about repositories, so scoping is still needed.
- **An empty or missing section is normal** for a product that has not been set up yet. Ask for that part as usual.
- If the user pastes a different export instead (a Systems or Platforms download), read it the same way.

