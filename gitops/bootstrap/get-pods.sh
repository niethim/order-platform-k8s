#!/usr/bin/env bash
set -euo pipefail

for ns in flux-system kafka monitoring staging prod; do
  echo "=== $ns ==="
  kubectl get all -n "$ns"
done
