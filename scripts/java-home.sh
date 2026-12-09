#!/usr/bin/env bash

resolve_oracle_jdk() {
  local major=$1 override=$2 java_home settings
  java_home=${!override:-}
  if [[ -z $java_home && -x /usr/libexec/java_home ]]; then
    java_home=$(/usr/libexec/java_home -F -v "$major" 2>/dev/null) || java_home=''
  fi
  if [[ $java_home != /* || ! -x $java_home/bin/java || ! -x $java_home/bin/javac ]] ||
     ! settings=$("$java_home/bin/java" -XshowSettings:properties -version 2>&1) ||
     ! grep -Eq "^[[:space:]]*java.specification.version = $major$" <<< "$settings" ||
     ! grep -Eq '^[[:space:]]*java.vendor = Oracle Corporation$' <<< "$settings"; then
    echo "Set $override to an installed Oracle JDK $major home. Selected: ${java_home:-none}." >&2
    return 1
  fi
  printf 'Oracle JDK %s at %s\n' "$major" "$java_home" >&2
  "$java_home/bin/java" --version >&2
  printf '%s\n' "$java_home"
}
