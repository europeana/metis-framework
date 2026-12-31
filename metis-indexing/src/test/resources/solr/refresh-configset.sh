#!/usr/bin/env bash
set -euo pipefail

revision=4eb1afd9be55d9483b8ce67d87031ada4995a0f5
config="search-$revision/solr_confs/metadata/conf"
workdir=$(mktemp -d "$PWD/.configset.XXXXXXXX")
trap 'rm -rf -- "$workdir"' EXIT

curl -fsSL "https://github.com/europeana/search/archive/$revision.zip" -o "$workdir/search.zip"
unzip -q "$workdir/search.zip" "$config/*" -d "$workdir"

(
  cd "$workdir/$config"
  for file in solrconfig.xml schema.xml query_aliases.xml; do
    if [[ ! -s "$file" ]]; then
      printf 'Missing or empty configset file: %s\n' "$file" >&2
      exit 1
    fi
  done
  zip -qXr "$workdir/metadata.zip" .
)

mv "$workdir/metadata.zip" metadata.zip
printf 'Refreshed metadata.zip from europeana/search at %s\n' "$revision"
