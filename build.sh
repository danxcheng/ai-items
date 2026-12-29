#!/bin/bash
# Build AI Content Runtime (Minecraft 26.3 / Fabric) with plain javac — no Gradle required.
# Usage: ./build.sh
# Env: MC_HOME (PrismLauncher/Minecraft data dir), FABRIC_API_JAR (optional path to fabric-api jar)
set -e
P="$(cd "$(dirname "$0")" && pwd)"
if [ -z "${MC_HOME:-}" ]; then
  if [ -d "$HOME/.local/share/PrismLauncher" ]; then MC_HOME="$HOME/.local/share/PrismLauncher"; else MC_HOME="$HOME/.minecraft"; fi
fi
MC="$MC_HOME/libraries/com/mojang/minecraft/26.3/minecraft-26.3-client.jar"
if [ -n "${FABRIC_API_JAR:-}" ]; then
  FAPI="$FABRIC_API_JAR"
else
  FAPI="$(find "$MC_HOME/instances" "$MC_HOME" -maxdepth 5 -path '*/mods/fabric-api-*.jar' 2>/dev/null | head -1)"
fi
[ -f "$MC" ] || { echo "Minecraft client jar not found: $MC (set MC_HOME)" >&2; exit 1; }
[ -f "$FAPI" ] || { echo "Fabric API jar not found (set FABRIC_API_JAR)" >&2; exit 1; }
cd "$P"
rm -rf build/classes build/out build/fapi
mkdir -p build/classes build/out build/fapi
(cd build/fapi && unzip -q -o "$FAPI" 'META-INF/jars/*.jar')
LIBS=$(find "$MC_HOME/libraries" -name '*.jar' | sort | tr '\n' ':')
FAPI_JARS=$(find build/fapi -name '*.jar' | sort | tr '\n' ':')
CP="$MC:$LIBS$FAPI_JARS"
find src/main/java -name '*.java' | sort > build/sources.txt
javac -encoding UTF-8 -parameters -cp "$CP" -d build/classes @build/sources.txt
cp -r src/main/resources/. build/classes/
jar --create --file build/out/ai-items-0.14.0.jar -C build/classes .
echo "built: $P/build/out/ai-items-0.14.0.jar"
