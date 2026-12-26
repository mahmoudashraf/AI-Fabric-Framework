#!/usr/bin/env bash
# Compare committed image inputs only. No network, credential or deployment access.
set -euo pipefail
if [[ $# != 2 ]]; then
  echo "Usage: $0 <integration-commit> <release-commit>" >&2
  exit 2
fi
cd "$(git rev-parse --show-toplevel)"
integration=$(git rev-parse --verify --end-of-options "$1^{commit}")
release=$(git rev-parse --verify --end-of-options "$2^{commit}")

# The API image also packages UI, product and operator scripts. Keep this list
# aligned with the Dockerfiles, not just with Java and TypeScript sources.
inputs=(
  .dockerignore .github/workflows/publish-platform-core-images.yml
  .github/workflows/publish-ai-fabric-runtime-image.yml
  Platfrom/backend Platfrom/ui Platfrom/partner-ui
  ai-infrastructure-module ai-fabric-product max-mode-widget
  experience-packs product-services product-templates scripts
)
git diff --exit-code --no-ext-diff --no-textconv --name-status "$integration" "$release" \
  -- "${inputs[@]}" ':(exclude)Platfrom/ui/tsconfig.app.tsbuildinfo'
for ref in "$integration" "$release"; do
  for path in "${inputs[@]}"; do
    git cat-file -e "$ref:$path" || { echo "Missing release input: $path" >&2; exit 1; }
  done
  if ! git show "$ref:.dockerignore" | grep -Fx '**/*.tsbuildinfo' >/dev/null; then
    echo "Generated TypeScript caches must be excluded from both images." >&2
    exit 1
  fi
done
if ! git merge-base --is-ancestor "$release" "$integration"; then
  echo "Release is not yet integrated. Merge its reviewed changes back before promotion." >&2
  exit 1
fi
printf 'PASS: committed Platform release inputs match (%s / %s).\n' "$integration" "$release"
