#!/usr/bin/env bash
# Sprint 0 bootstrap.
#
# This sandbox that generated the repo has no network access to Maven
# Central, so apps/api/.mvn/wrapper/maven-wrapper.jar (the tiny bootstrap
# binary `mvnw` needs) could not be safely embedded here. Run this once,
# from a machine with normal internet access, right after cloning.

set -euo pipefail

cd "$(dirname "$0")/../apps/api"

if command -v mvn >/dev/null 2>&1; then
  echo "Generating Maven Wrapper via local Maven install..."
  mvn -N wrapper:wrapper -Dmaven=3.9.9
else
  echo "No local 'mvn' found. Install Maven once (e.g. 'sdk install maven'"
  echo "or your OS package manager), run this script, and you can uninstall"
  echo "it afterwards — ./mvnw will be self-contained from then on."
  exit 1
fi

echo "Done. Verify with: ./mvnw -v"
