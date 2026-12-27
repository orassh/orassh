#!/usr/bin/env bash
# Downloads Maven through the wrapper, retrying with a pause between attempts.
# Maven Central now and then fails, and then no build or test has started yet.
# Only the download is retried: the build itself always runs exactly once.
# RETRY_PAUSES (seconds, space separated) can be overridden to test the script.
set -u

pauses=(${RETRY_PAUSES:-20 60})
attempt=1
until ./mvnw -B --version; do
  if [ "$attempt" -gt "${#pauses[@]}" ]; then
    echo "Maven could not be fetched after $attempt attempts" >&2
    exit 1
  fi
  pause="${pauses[$((attempt - 1))]}"
  echo "Fetching Maven failed (attempt $attempt), retrying in ${pause}s" >&2
  sleep "$pause"
  attempt=$((attempt + 1))
done
