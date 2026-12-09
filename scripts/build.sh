#!/usr/bin/env bash
set -euo pipefail

if [[ $# != 0 ]]; then
  echo 'Usage: ./scripts/build.sh' >&2
  exit 2
fi

cd "$(dirname "$0")/.."
source scripts/java-home.sh
DISABLED_ENCHANTS_BUILD_JAVA_HOME=$(resolve_oracle_jdk 25 DISABLED_ENCHANTS_BUILD_JAVA_HOME)
DISABLED_ENCHANTS_TEST_JAVA_HOME=$(resolve_oracle_jdk 27 DISABLED_ENCHANTS_TEST_JAVA_HOME)
export DISABLED_ENCHANTS_BUILD_JAVA_HOME DISABLED_ENCHANTS_TEST_JAVA_HOME
export JAVA_HOME=$DISABLED_ENCHANTS_BUILD_JAVA_HOME
"$JAVA_HOME/bin/javac" --version

# Keep clean verification and the validated JDKs independent of launcher defaults.
MAVEN_SKIP_RC=true MAVEN_ARGS='' exec mvn -V --batch-mode --no-transfer-progress clean verify
