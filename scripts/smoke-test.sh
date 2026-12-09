#!/usr/bin/env bash
# Run only against an isolated localhost fixture created under Paper-26.4.
set -euo pipefail

if [[ ${ACCEPT_MINECRAFT_EULA:-} != true ]]; then
  echo 'Set ACCEPT_MINECRAFT_EULA=true after agreeing to https://aka.ms/MinecraftEULA.' >&2
  exit 2
fi
if [[ $# -lt 1 || $# -gt 2 ]]; then
  echo 'Usage: scripts/smoke-test.sh /absolute/path/to/paper.jar [plugin.jar]' >&2
  exit 2
fi

task_root=$(cd "$(dirname "$0")/.." && pwd)
# shellcheck source=scripts/java-home.sh
source "$task_root/scripts/java-home.sh"
task_java_home=$(resolve_oracle_jdk 27 DISABLED_ENCHANTS_TEST_JAVA_HOME)
task_server=$(python3 -c 'import pathlib,sys; print(pathlib.Path(sys.argv[1]).resolve())' "$1")
task_plugin=$(python3 -c 'import pathlib,sys; print(pathlib.Path(sys.argv[1]).resolve())' "${2:-$task_root/target/DisabledEnchants-1.1.0-alpha.1.jar}")

[[ -f $task_server && -f $task_plugin ]]
[[ -f $task_root/target/test-classes/com/mrfloris/disabledenchants/RuntimeProbe.class ]]
mkdir -p "$task_root/Paper-26.4"
task_fixture=$(mktemp -d "$task_root/Paper-26.4/smoke.XXXXXXXX")
mkdir -p "$task_fixture/plugins" "$task_fixture/probe/com/mrfloris/disabledenchants"
cp "$task_plugin" "$task_fixture/plugins/DisabledEnchants.jar"
cp "$task_root"/target/test-classes/com/mrfloris/disabledenchants/RuntimeProbe*.class "$task_fixture/probe/com/mrfloris/disabledenchants/"
cat > "$task_fixture/probe/plugin.yml" <<'YAML'
name: DisabledEnchantsRuntimeProbe
version: '1.0.0'
main: com.mrfloris.disabledenchants.RuntimeProbe
api-version: '26.4'
depend: [DisabledEnchants]
YAML
"$task_java_home/bin/jar" --create --file "$task_fixture/plugins/RuntimeProbe.jar" -C "$task_fixture/probe" .
printf 'eula=true\n' > "$task_fixture/eula.txt"
cat > "$task_fixture/server.properties" <<'PROPERTIES'
server-ip=127.0.0.1
server-port=0
online-mode=false
enable-query=false
enable-rcon=false
max-players=1
view-distance=2
simulation-distance=2
level-type=minecraft:normal
spawn-protection=0
motd=DisabledEnchants isolated runtime verification
PROPERTIES

python3 "$task_root/scripts/smoke-test.py" "$task_java_home/bin/java" "$task_server" "$task_fixture"
