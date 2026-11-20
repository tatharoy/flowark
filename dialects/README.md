# Extra vendor dialects

YAML dialect files placed here are loaded by the API next to the ones it ships, when `FLOWARK_DIALECTS_DIR`
points at this folder. `docker compose` mounts it at `/dialects`. Files ending in `.examples.yaml` are ignored at
runtime (they are golden examples for tests).

See the Flowark documentation, chapter "Add a tool vendor".
