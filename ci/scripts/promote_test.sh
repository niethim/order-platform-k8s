#!/usr/bin/env sh
# promote_test.sh - verifies ci/scripts/promote.sh in an isolated temporary git repo.
set -eu

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
PROMOTE_SH="$SCRIPT_DIR/promote.sh"

command -v git >/dev/null || { echo "FAIL: git required" >&2; exit 1; }
command -v yq >/dev/null || { echo "FAIL: yq required" >&2; exit 1; }

assert_eq() {
  actual=$1
  expected=$2
  msg=$3
  if [ "$actual" != "$expected" ]; then
    echo "FAIL: $msg (expected='$expected', actual='$actual')" >&2
    exit 1
  fi
}

assert_contains() {
  haystack=$1
  needle=$2
  msg=$3
  case "$haystack" in
    *"$needle"*) ;;
    *) echo "FAIL: $msg (missing '$needle' in '$haystack')" >&2; exit 1 ;;
  esac
}

TMPDIR=$(mktemp -d)
trap 'rm -rf "$TMPDIR"' EXIT

# 1. Test PROMOTE_SOURCE_ONLY helper functions
(
  PROMOTE_SOURCE_ONLY=1
  # shellcheck source=/dev/null
  . "$PROMOTE_SH"
  assert_eq "$(prefix_of edge-gateway)" "EDGE_GATEWAY" "prefix_of edge-gateway"
  is_digest "sha256:0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef" || exit 1
  if is_digest "sha256:bad"; then exit 1; fi
  is_version "abc12345" || exit 1
  if is_version "bad version!"; then exit 1; fi
)
echo "PASS: PROMOTE_SOURCE_ONLY helpers"

# Seed a bare remote + working repo with staging and prod HelmReleases
BARE="$TMPDIR/remote.git"
REPO="$TMPDIR/work"
git init --bare -q -b main "$BARE"
git clone -q "$BARE" "$REPO"
cd "$REPO"
git config user.name "Test Runner"
git config user.email "test@example.com"

mkdir -p gitops/apps/staging gitops/apps/prod
ZERO_DIGEST="sha256:0000000000000000000000000000000000000000000000000000000000000000"

for env in staging prod; do
  for svc in edge-gateway order-service inventory-service; do
    cat > "gitops/apps/$env/$svc.yaml" <<EOF
apiVersion: helm.toolkit.fluxcd.io/v2
kind: HelmRelease
metadata:
  name: $svc
  namespace: $env
spec:
  values:
    image:
      repository: ghcr.io/niethim/order-platform-k8s/$svc
      digest: $ZERO_DIGEST   # managed by CI (promote job)
    appEnv: $env
    appVersion: "00000000"   # managed by CI (promote job)
EOF
  done
done

git add -A
git commit -q -m "initial manifests"
git push -q origin main

# 2. Test staging promotion (only edge-gateway and order-service built; inventory-service omitted)
DIGEST_GW="sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
DIGEST_ORD="sha256:bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"

GITOPS_REPO_DIR="$REPO" \
GITOPS_DRY_RUN=1 \
GITHUB_SHA="1234567890abcdef1234567890abcdef12345678" \
EDGE_GATEWAY_DIGEST="$DIGEST_GW" \
EDGE_GATEWAY_IMAGE="ghcr.io/niethim/order-platform-k8s/edge-gateway" \
ORDER_SERVICE_DIGEST="$DIGEST_ORD" \
ORDER_SERVICE_IMAGE="ghcr.io/niethim/order-platform-k8s/order-service" \
sh "$PROMOTE_SH" staging

assert_eq "$(yq '.spec.values.image.digest' gitops/apps/staging/edge-gateway.yaml)" "$DIGEST_GW" "staging edge-gateway digest"
assert_eq "$(yq '.spec.values.appVersion' gitops/apps/staging/edge-gateway.yaml)" "12345678" "staging edge-gateway appVersion"
assert_eq "$(yq '.spec.values.image.digest' gitops/apps/staging/order-service.yaml)" "$DIGEST_ORD" "staging order-service digest"
assert_eq "$(yq '.spec.values.image.digest' gitops/apps/staging/inventory-service.yaml)" "$ZERO_DIGEST" "staging inventory-service untouched"

STAGING_SUBJECT=$(git log -1 --format=%s)
assert_contains "$STAGING_SUBJECT" "[skip ci]" "staging commit subject has [skip ci]"
assert_contains "$STAGING_SUBJECT" "staging:" "staging commit subject prefix"

# Check <= 2 lines added/deleted per file in staging commit
TOO_BIG=$(git show --numstat --format= HEAD | awk '$1 > 2 || $2 > 2 { print $3 }')
assert_eq "$TOO_BIG" "" "staging diff <= 2 lines per file"
echo "PASS: staging promotion, yq readback, <=2 lines, [skip ci]"

# 3. Test prod promotion copies staging -> prod (still with GITOPS_DRY_RUN=1)
GITOPS_REPO_DIR="$REPO" \
GITOPS_DRY_RUN=1 \
PROMOTE_TAG="v0.1.0" \
sh "$PROMOTE_SH" prod

assert_eq "$(yq '.spec.values.image.digest' gitops/apps/prod/edge-gateway.yaml)" "$DIGEST_GW" "prod edge-gateway digest"
assert_eq "$(yq '.spec.values.appVersion' gitops/apps/prod/edge-gateway.yaml)" "12345678" "prod edge-gateway appVersion"
assert_eq "$(yq '.spec.values.image.digest' gitops/apps/prod/order-service.yaml)" "$DIGEST_ORD" "prod order-service digest"
assert_eq "$(yq '.spec.values.image.digest' gitops/apps/prod/inventory-service.yaml)" "$ZERO_DIGEST" "prod inventory-service untouched"

PROD_SUBJECT=$(git log -1 --format=%s)
assert_contains "$PROD_SUBJECT" "[skip ci]" "prod commit subject has [skip ci]"
assert_contains "$PROD_SUBJECT" "v0.1.0" "prod commit subject has tag"
echo "PASS: prod promotion, yq readback, [skip ci]"

# 4. Test no-op prod promotion when already in sync
BEFORE_SHA=$(git rev-parse HEAD)
GITOPS_REPO_DIR="$REPO" GITOPS_DRY_RUN=1 PROMOTE_TAG="v0.1.1" sh "$PROMOTE_SH" prod
AFTER_SHA=$(git rev-parse HEAD)
assert_eq "$AFTER_SHA" "$BEFORE_SHA" "no-op prod promote creates no commit"
echo "PASS: idempotent no-op promote"

# 5. Test >2-line guard refuses to commit
(
  PROMOTE_SOURCE_ONLY=1
  # shellcheck source=/dev/null
  . "$PROMOTE_SH"
  cd "$REPO"
  # Mutate 3 lines in staging/inventory-service.yaml
  printf '\n# extra1\n# extra2\n# extra3\n' >> gitops/apps/staging/inventory-service.yaml
  if ( commit_and_push "should fail [skip ci]" "body" 2>/dev/null ); then
    echo "FAIL: >2-line diff was not rejected" >&2
    exit 1
  fi
  git reset -q --hard HEAD
)
echo "PASS: >2-line diff guard rejected oversized commit"
echo "ALL PROMOTE TESTS PASSED"
