#!/bin/sh
# Sets up dtctl for the Dynatrace adapter, then starts the service.
#
# dtctl needs a config file: a context that points at your Dynatrace environment with safety level readonly, and a credentials
# entry. The credentials entry holds the placeholder ${DT_API_TOKEN}, which dtctl expands from its environment when it runs;
# the adapter puts the real token there at call time from the connector's secret reference. So no token is written to disk.
# (The file is written here rather than with `dtctl config set-credentials`, which expands the placeholder at once.)
#
# A failure here never stops the service: Investigate then reports Dynatrace as not readable and keeps the links.
set -u
# The service user has no home directory in the image: dtctl keeps its (secret-free) config in a writable one.
export HOME=/tmp/flowark-home
mkdir -p "$HOME/.config/dtctl"

# dtctl needs the platform address (.apps.), not the classic one (.live.) that the browser or the ingest settings show.
if [ -n "${DT_ENVIRONMENT_URL:-}" ]; then
  DT_ENVIRONMENT_URL=$(printf %s "$DT_ENVIRONMENT_URL" | sed "s/\.live\.dynatrace\.com/.apps.dynatrace.com/")
  export DT_ENVIRONMENT_URL
fi

if [ -n "${DT_ENVIRONMENT_URL:-}" ]; then
  config="$HOME/.config/dtctl/config"
  {
    printf '%s\n' 'apiVersion: v1' 'kind: Config' 'current-context: flowark' 'contexts:' '    - name: flowark' '      context:'
    printf '        environment: %s\n' "$DT_ENVIRONMENT_URL"
    printf '%s\n' '        token-ref: flowark-token' '        safety-level: readonly' 'tokens:' '    - name: flowark-token'
    printf '%s\n' '      token: ${DT_API_TOKEN}' 'preferences:' '    output: json'
  } > "$config"
  chmod 600 "$config"
  echo '{"level":"info","msg":"dtctl context flowark is set (readonly)"}'
else
  echo '{"level":"info","msg":"DT_ENVIRONMENT_URL is not set; Dynatrace reads are off"}'
fi

exec "$@"
