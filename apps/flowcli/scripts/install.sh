#!/bin/sh
# Installs flowcli, the Flowark setup tool, for the current user. No Go and no administrator rights needed.
#
#   curl -fsSL https://github.com/tatharoy/flowark/releases/latest/download/install.sh | sh
#   sh install.sh
#
# What it does: finds your operating system and processor, downloads the matching flowcli release file and
# SHA256SUMS from the Flowark GitHub releases, checks the checksum, puts flowcli in ~/.local/bin and adds that
# folder to your PATH if it is missing.
#
# Settings, all optional and all read from your own environment:
#   FLOWCLI_VERSION      a version such as 1.0.0 (or v1.0.0); default: the latest stable release
#   FLOWCLI_INSTALL_DIR  where to put flowcli; default: $HOME/.local/bin
#   FLOWCLI_REPO         GitHub owner/name; default: tatharoy/flowark
#   FLOWCLI_BASE_URL     a folder (a mirror) that holds the release files and SHA256SUMS; needs FLOWCLI_VERSION
#   FLOWCLI_NO_MODIFY_PATH  set to 1 to leave your shell profile alone
#   FLOWCLI_OS / FLOWCLI_ARCH  override the detected system (linux or darwin; amd64 or arm64), for example in WSL
#   GITHUB_TOKEN / GH_TOKEN
#                        only while the repository or its releases are private: a token you created yourself that
#                        can read the repository. It is used for the downloads of this run and is never asked for,
#                        printed or stored.

set -eu

REPO="${FLOWCLI_REPO:-tatharoy/flowark}"
INSTALL_DIR="${FLOWCLI_INSTALL_DIR:-$HOME/.local/bin}"
TOKEN="${GITHUB_TOKEN:-${GH_TOKEN:-}}"
BASE_URL="${FLOWCLI_BASE_URL:-}"
VERSION="${FLOWCLI_VERSION:-}"
VERSION="${VERSION#v}"

say() { printf '%s\n' "$*"; }
fail() { printf 'flowcli install: %s\n' "$*" >&2; exit 1; }

need() { command -v "$1" >/dev/null 2>&1 || fail "'$1' is needed but was not found."; }

# What to tell a person when GitHub answers "not found".
not_found() {
  say "flowcli install: GitHub answered 404 (not found) for $1" >&2
  if [ -z "$TOKEN" ]; then
    cat >&2 <<EOF

This usually means the Flowark repository or its releases are not public. To install flowcli you need ONE of:
  - a public release of Flowark (ask whoever publishes Flowark to make the releases public), or
  - a GitHub token that you create yourself and that can read the repository, set in your own environment:
        export GITHUB_TOKEN=<your token>
        sh install.sh
    This script only reads GITHUB_TOKEN (or GH_TOKEN) from your environment for this run. It never asks for a
    token and never stores one.
If the repository is public, there may be no stable release yet: set FLOWCLI_VERSION to a pre-release, for
example FLOWCLI_VERSION=1.0.1-main.42, or check the spelling of FLOWCLI_REPO.
EOF
  else
    cat >&2 <<EOF

A token was found in your environment, but GitHub still says "not found". The token may not be allowed to read
$REPO (private repositories answer 404 instead of 403), may have expired, or that release does not exist.
EOF
  fi
  exit 1
}

# Operating system and processor, in the names the release files use.
case "${FLOWCLI_OS:-$(uname -s)}" in
  Linux | linux) OS=linux ;;
  Darwin | darwin) OS=darwin ;;
  *) fail "this script supports Linux and macOS. On Windows, use install.ps1 in PowerShell." ;;
esac
case "${FLOWCLI_ARCH:-$(uname -m)}" in
  x86_64 | amd64) ARCH=amd64 ;;
  arm64 | aarch64) ARCH=arm64 ;;
  *) fail "this processor ($(uname -m)) is not supported. flowcli is built for amd64 and arm64." ;;
esac

need uname
need mkdir
need mktemp
if command -v curl >/dev/null 2>&1; then DL=curl
elif command -v wget >/dev/null 2>&1; then DL=wget
else fail "curl or wget is needed to download flowcli."
fi
need tar
if command -v sha256sum >/dev/null 2>&1; then SHA="sha256sum"
elif command -v shasum >/dev/null 2>&1; then SHA="shasum -a 256"
else fail "sha256sum or shasum is needed to check the download."
fi

# fetch URL OUTFILE [accept-header]: downloads, returns 0, or 44 for a 404, 1 for any other failure.
fetch() {
  _url=$1; _out=$2; _accept=${3:-}
  if [ "$DL" = curl ]; then
    set -- -sSL -o "$_out" -w '%{http_code}'
    [ -n "$_accept" ] && set -- "$@" -H "Accept: $_accept"
    # Curl does not forward the Authorization header to another host when GitHub redirects the download.
    [ -n "$TOKEN" ] && set -- "$@" -H "Authorization: Bearer $TOKEN"
    _code=$(curl "$@" "$_url" 2>/dev/null) || _code=000
    case "$_code" in
      2*) return 0 ;;
      404) return 44 ;;
      *) FETCH_CODE=$_code; return 1 ;;
    esac
  else
    # wget: the same Authorization header caveat applies; it also drops it on redirects to other hosts.
    set -- -q -O "$_out"
    [ -n "$_accept" ] && set -- "$@" --header="Accept: $_accept"
    [ -n "$TOKEN" ] && set -- "$@" --header="Authorization: Bearer $TOKEN"
    _err=$(wget "$@" "$_url" 2>&1) && return 0
    case "$_err" in *404*) return 44 ;; esac
    FETCH_CODE=failed; return 1
  fi
}

# The tag of the latest stable release, without GitHub's API, from the redirect of /releases/latest.
latest_public() {
  if [ "$DL" = curl ]; then
    _final=$(curl -sSLI -o /dev/null -w '%{url_effective}' "https://github.com/$REPO/releases/latest" 2>/dev/null) || return 1
  else
    _final=$(wget -q --spider -S "https://github.com/$REPO/releases/latest" 2>&1 | sed -n 's/^ *Location: *//p' | tail -n 1) || return 1
  fi
  case "$_final" in
    */releases/tag/*) printf '%s\n' "${_final##*/}" ;;
    *) return 1 ;;
  esac
}

TMP=$(mktemp -d 2>/dev/null || mktemp -d -t flowcli) || fail "could not create a temporary folder."
trap 'rm -rf "$TMP"' EXIT INT TERM

FETCH_CODE=""
API="https://api.github.com/repos/$REPO"

# Which version, and where the files are.
if [ -n "$BASE_URL" ]; then
  [ -n "$VERSION" ] || fail "FLOWCLI_BASE_URL needs FLOWCLI_VERSION."
elif [ -n "$TOKEN" ]; then
  # Private repository: ask the API (needs the token) for the release and the id of each file.
  if [ -n "$VERSION" ]; then ENDPOINT="$API/releases/tags/v$VERSION"; else ENDPOINT="$API/releases/latest"; fi
  fetch "$ENDPOINT" "$TMP/release.json" "application/vnd.github+json" || {
    [ $? -eq 44 ] && not_found "$ENDPOINT"
    fail "could not read the release information (HTTP ${FETCH_CODE:-?}). Is the token valid?"
  }
  if [ -z "$VERSION" ]; then
    VERSION=$(sed -n 's/^ *"tag_name": *"v\{0,1\}\([^"]*\)".*/\1/p' "$TMP/release.json" | head -n 1)
    [ -n "$VERSION" ] || fail "the latest release has no tag."
  fi
elif [ -z "$VERSION" ]; then
  TAG=$(latest_public) || not_found "https://github.com/$REPO/releases/latest"
  VERSION="${TAG#v}"
fi

ASSET="flowcli_${VERSION}_${OS}_${ARCH}.tar.gz"
say "Installing flowcli $VERSION for $OS/$ARCH"

# get_asset NAME OUTFILE
get_asset() {
  _name=$1; _out=$2
  if [ -n "$BASE_URL" ]; then
    _u="${BASE_URL%/}/$_name"; _accept=""
  elif [ -n "$TOKEN" ]; then
    _u=$(awk -v n="$_name" '
      /"url": *"https:[^"]*\/releases\/assets\/[0-9]+"/ { u = $0; sub(/^[^:]*: *"/, "", u); sub(/".*/, "", u) }
      $0 ~ "\"name\": *\"" n "\"" { print u; exit }' "$TMP/release.json")
    [ -n "$_u" ] || fail "release v$VERSION has no file named $_name. Is there a flowcli build for $OS/$ARCH in it?"
    _accept="application/octet-stream"
  else
    _u="https://github.com/$REPO/releases/download/v$VERSION/$_name"; _accept=""
  fi
  fetch "$_u" "$_out" "$_accept" || {
    [ $? -eq 44 ] && not_found "$_u"
    fail "downloading $_name failed (HTTP ${FETCH_CODE:-?})."
  }
}

get_asset "$ASSET" "$TMP/$ASSET"
get_asset "SHA256SUMS" "$TMP/SHA256SUMS"

# Check the checksum: the SHA256SUMS line for exactly this file name.
EXPECTED=$(awk -v n="$ASSET" '$2 == n || $2 == "*" n { print $1; exit }' "$TMP/SHA256SUMS")
[ -n "$EXPECTED" ] || fail "SHA256SUMS has no entry for $ASSET. Nothing was installed."
ACTUAL=$($SHA "$TMP/$ASSET" | awk '{ print $1 }')
if [ "$EXPECTED" != "$ACTUAL" ]; then
  fail "checksum mismatch for $ASSET (expected $EXPECTED, got $ACTUAL). The download was NOT installed."
fi
say "Checksum OK"

# Install.
mkdir -p "$TMP/x" "$INSTALL_DIR" || fail "could not create $INSTALL_DIR."
tar -xzf "$TMP/$ASSET" -C "$TMP/x" || fail "could not unpack $ASSET."
[ -f "$TMP/x/flowcli" ] || fail "$ASSET does not contain flowcli."
chmod 755 "$TMP/x/flowcli"
# Move over an existing copy in one step (a running flowcli keeps working).
cp "$TMP/x/flowcli" "$INSTALL_DIR/.flowcli.new" && mv -f "$INSTALL_DIR/.flowcli.new" "$INSTALL_DIR/flowcli" \
  || fail "could not write $INSTALL_DIR/flowcli."
say "Installed $INSTALL_DIR/flowcli"

# PATH: add the folder to the shell profile when it is missing.
case ":$PATH:" in
  *":$INSTALL_DIR:"*) NEWSHELL="" ;;
  *)
    if [ "${FLOWCLI_NO_MODIFY_PATH:-}" = 1 ]; then
      say "Not changing your PATH (FLOWCLI_NO_MODIFY_PATH=1). Add $INSTALL_DIR to it yourself."
      NEWSHELL=""
      PROFILE=""
    else
    case "${SHELL:-}" in
      */zsh) PROFILE="$HOME/.zshrc" ;;
      */bash) if [ "$OS" = darwin ] && [ ! -f "$HOME/.bashrc" ]; then PROFILE="$HOME/.bash_profile"; else PROFILE="$HOME/.bashrc"; fi ;;
      *) PROFILE="$HOME/.profile" ;;
    esac
    LINE="export PATH=\"$INSTALL_DIR:\$PATH\" # added by the flowcli installer"
    if [ -f "$PROFILE" ] && grep -F "# added by the flowcli installer" "$PROFILE" >/dev/null 2>&1; then
      :
    else
      printf '\n%s\n' "$LINE" >> "$PROFILE" || fail "could not update $PROFILE. Add $INSTALL_DIR to your PATH yourself."
    fi
    say "Added $INSTALL_DIR to your PATH in $PROFILE"
    NEWSHELL="yes"
    fi
    ;;
esac

say ""
say "Done. Next:"
if [ -n "$NEWSHELL" ]; then
  say "  Open a new terminal (or run: export PATH=\"$INSTALL_DIR:\$PATH\"), then"
fi
say "  flowcli setup      # guided setup of Flowark"
say "  flowcli doctor     # what is installed and what is missing"
