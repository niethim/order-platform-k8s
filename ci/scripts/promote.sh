#!/bin/sh
# promote.sh - update image digests in gitops/apps/<env> so Flux deploys them.
#
#   promote.sh staging   write digests built in this workflow into gitops/apps/staging
#   promote.sh prod      copy current gitops/apps/staging digests into gitops/apps/prod
#
# Updates only two lines per HelmRelease ("digest" and "appVersion") using sed so
# the Git diff stays minimal and comments stay intact, then reads them back with yq
# to verify the YAML matches. Commits include [skip ci] to prevent CI loops.
#
# Environment:
#   <SERVICE>_DIGEST          e.g. EDGE_GATEWAY_DIGEST=sha256:... (staging)
#   <SERVICE>_IMAGE           e.g. EDGE_GATEWAY_IMAGE=ghcr.io/niethim/order-platform-k8s/edge-gateway
#   CI_COMMIT_SHORT_SHA       or GITHUB_SHA (first 8 chars used for appVersion in staging)
#   PROMOTE_TAG / CI_COMMIT_TAG / GITHUB_REF_NAME  tag label in prod commit message
#   GITOPS_REPO_DIR           repo checkout path (default: current git top-level)
#   GITOPS_REPO_URL           optional remote URL to clone instead of using GITOPS_REPO_DIR
#   GITOPS_BRANCH             default main
#   GITOPS_DRY_RUN            non-empty: commit locally and show diff, do not push
#   PROMOTE_MAX_CHANGED_LINES default 2: refuse to commit a larger diff per file
#   PROMOTE_SOURCE_ONLY       non-empty: only define functions (used by unit tests)

set -eu

SERVICES="edge-gateway order-service inventory-service"
APPS_DIR="gitops/apps"
GITOPS_BRANCH="${GITOPS_BRANCH:-main}"
MAX_CHANGED_LINES="${PROMOTE_MAX_CHANGED_LINES:-2}"
SCRIPT_DIR="$(cd "$(dirname "$0")" 2>/dev/null && pwd || pwd)"
NL='
'

log() { printf '%s\n' "$*"; }
die() { printf 'ERROR: %s\n' "$*" >&2; exit 1; }

# yget <file> <yq expression>
yget() { yq "$2" "$1"; }
prefix_of() { printf '%s' "$1" | tr 'a-z-' 'A-Z_'; }
is_digest() { printf '%s' "$1" | grep -Eq '^sha256:[0-9a-f]{64}$'; }
is_version() { printf '%s' "$1" | grep -Eq '^[0-9A-Za-z._-]{1,63}$'; }
short() { printf '%s' "$1" | cut -c1-19; }

short_sha() {
  if [ -n "${CI_COMMIT_SHORT_SHA:-}" ]; then
    printf '%s' "$CI_COMMIT_SHORT_SHA"
  elif [ -n "${GITHUB_SHA:-}" ]; then
    printf '%s' "$GITHUB_SHA" | cut -c1-8
  else
    return 1
  fi
}

pipeline_url() {
  if [ -n "${CI_PIPELINE_URL:-}" ]; then
    printf '%s' "$CI_PIPELINE_URL"
  elif [ -n "${GITHUB_SERVER_URL:-}" ] && [ -n "${GITHUB_REPOSITORY:-}" ] && [ -n "${GITHUB_RUN_ID:-}" ]; then
    printf '%s/%s/actions/runs/%s' "$GITHUB_SERVER_URL" "$GITHUB_REPOSITORY" "$GITHUB_RUN_ID"
  else
    printf 'local'
  fi
}

prepare_repo() {
  if [ -n "${GITOPS_REPO_URL:-}" ]; then
    workdir=$(mktemp -d)
    git clone -q --branch "$GITOPS_BRANCH" "$GITOPS_REPO_URL" "$workdir/repo" \
      || die "cannot clone $GITOPS_REPO_URL (branch $GITOPS_BRANCH)"
    cd "$workdir/repo"
  else
    repo_dir="${GITOPS_REPO_DIR:-$(git -C "$SCRIPT_DIR/../.." rev-parse --show-toplevel 2>/dev/null || cd "$SCRIPT_DIR/../.." && pwd)}"
    cd "$repo_dir"
  fi
  if [ -z "$(git config user.name || true)" ]; then
    git config user.name "github-actions[bot]"
  fi
  if [ -z "$(git config user.email || true)" ]; then
    git config user.email "41898282+github-actions[bot]@users.noreply.github.com"
  fi
}

# set_release_values <file> <digest> <version>
set_release_values() {
  file=$1
  digest=$2
  version=$3
  [ "$(grep -cE '^ *digest: sha256:[0-9a-f]{64}( |$)' "$file")" = 1 ] \
    || die "$file: expected exactly one 'digest: sha256:<64 hex>' line (was the file reformatted?)"
  [ "$(grep -cE '^ *appVersion: "[^"]*"( |$)' "$file")" = 1 ] \
    || die "$file: expected exactly one 'appVersion: \"...\"' line (was the file reformatted?)"
  sed -i -E \
    -e "s|^( *digest: )sha256:[0-9a-f]{64}|\1${digest}|" \
    -e "s|^( *appVersion: )\"[^\"]*\"|\1\"${version}\"|" "$file"
  [ "$(yget "$file" '.spec.values.image.digest')" = "$digest" ] \
    || die "$file: image.digest does not read back as $digest"
  [ "$(yget "$file" '.spec.values.appVersion')" = "$version" ] \
    || die "$file: appVersion does not read back as $version"
}

# commit_and_push <subject> <body>
commit_and_push() {
  subject=$1
  body=$2
  git add -A "$APPS_DIR"
  if git diff --cached --quiet; then
    log "Nothing to commit: $APPS_DIR already has these values."
    return 0
  fi
  toobig=$(git diff --cached --numstat | awk -v max="$MAX_CHANGED_LINES" '$1 > max || $2 > max { print $3 }')
  [ -z "$toobig" ] || die "more than $MAX_CHANGED_LINES lines changed in: $toobig (refusing to commit)"
  git commit -q -m "$subject" -m "$body"
  log "Commit:"
  git show --stat --format='  %h %s' HEAD | sed '/^$/d'
  if [ -n "${GITOPS_DRY_RUN:-}" ]; then
    log "GITOPS_DRY_RUN is set: not pushing."
    git show --format= HEAD
    return 0
  fi
  attempt=1
  while :; do
    if git push -q origin "HEAD:$GITOPS_BRANCH"; then
      log "Pushed to $GITOPS_BRANCH."
      return 0
    fi
    [ "$attempt" -lt 4 ] || die "push still rejected after $attempt attempts"
    git fetch -q origin "$GITOPS_BRANCH" || die "cannot reach origin"
    if git merge-base --is-ancestor FETCH_HEAD HEAD; then
      die "push was rejected but $GITOPS_BRANCH did not move: check branch protection or token permissions"
    fi
    log "$GITOPS_BRANCH moved (attempt $attempt): rebasing and retrying"
    git rebase -q FETCH_HEAD \
      || die "rebase failed: someone changed the same lines in $APPS_DIR. Re-run the job."
    attempt=$((attempt + 1))
  done
}

promote_staging() {
  version="$(short_sha)" || die "CI_COMMIT_SHORT_SHA or GITHUB_SHA is required"
  is_version "$version" || die "invalid version: $version"
  changed=""
  body=""
  for svc in $SERVICES; do
    p=$(prefix_of "$svc")
    digest=$(printenv "${p}_DIGEST" || true)
    image=$(printenv "${p}_IMAGE" || true)
    if [ -z "$digest" ]; then
      log "skip   $svc: not built in this workflow"
      continue
    fi
    is_digest "$digest" || die "$svc: '$digest' is not a sha256 digest"
    file="$APPS_DIR/staging/$svc.yaml"
    [ -f "$file" ] || die "$file does not exist"
    repo=$(yget "$file" '.spec.values.image.repository')
    if [ -n "$image" ] && [ "$repo" != "$image" ]; then
      die "$svc: built image $image differs from image.repository in $file ($repo)"
    fi
    current=$(yget "$file" '.spec.values.image.digest')
    if [ "$current" = "$digest" ]; then
      log "same   $svc: staging already runs $(short "$digest")"
      continue
    fi
    set_release_values "$file" "$digest" "$version"
    log "update $svc: $(short "$current") -> $(short "$digest")  (appVersion $version)"
    changed="$changed $svc"
    body="${body}- $svc: $(short "$current") -> $(short "$digest")${NL}"
  done
  if [ -z "$changed" ]; then
    log "No staging changes."
    return 0
  fi
  body="${body}${NL}appVersion: $version${NL}Workflow: $(pipeline_url)${NL}Commit: ${GITHUB_SHA:-${CI_COMMIT_SHA:-unknown}}"
  commit_and_push "staging:$(printf '%s' "$changed" | sed 's/ /, /g; s/^,//') -> $version [skip ci]" "$body"
}

promote_prod() {
  tag="${PROMOTE_TAG:-${CI_COMMIT_TAG:-${GITHUB_REF_NAME:-manual}}}"
  changed=""
  body=""
  for svc in $SERVICES; do
    from="$APPS_DIR/staging/$svc.yaml"
    to="$APPS_DIR/prod/$svc.yaml"
    [ -f "$from" ] || die "$from does not exist"
    [ -f "$to" ] || die "$to does not exist"
    digest=$(yget "$from" '.spec.values.image.digest')
    version=$(yget "$from" '.spec.values.appVersion')
    is_digest "$digest" || die "$svc: staging has no valid digest ('$digest'), nothing to promote"
    is_version "$version" || die "$svc: staging has an invalid appVersion ('$version')"
    if [ "$(yget "$from" '.spec.values.image.repository')" != "$(yget "$to" '.spec.values.image.repository')" ]; then
      die "$svc: image.repository differs between staging and prod"
    fi
    current=$(yget "$to" '.spec.values.image.digest')
    if [ "$current" = "$digest" ]; then
      log "same   $svc: prod already runs $(short "$digest")"
      continue
    fi
    set_release_values "$to" "$digest" "$version"
    log "update $svc: $(short "$current") -> $(short "$digest")  (appVersion $version)"
    changed="$changed $svc"
    body="${body}- $svc: $(short "$current") -> $(short "$digest") ($version)${NL}"
  done
  if [ -z "$changed" ]; then
    log "Prod already matches staging. Nothing to do."
    return 0
  fi
  body="${body}${NL}Promoted from staging by tag $tag${NL}Workflow: $(pipeline_url)"
  commit_and_push "prod: promote $tag:$(printf '%s' "$changed" | sed 's/ /, /g; s/^,//') [skip ci]" "$body"
}

main() {
  mode="${1:-}"
  case "$mode" in
    staging | prod) ;;
    *) die "usage: promote.sh staging|prod" ;;
  esac
  command -v git > /dev/null || die "git is required"
  command -v yq > /dev/null || die "yq is required"
  prepare_repo
  case "$mode" in
    staging) promote_staging ;;
    prod) promote_prod ;;
  esac
}

if [ -z "${PROMOTE_SOURCE_ONLY:-}" ]; then
  main "$@"
fi
