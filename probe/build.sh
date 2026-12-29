#!/bin/bash
set -e
P="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$P/.." && pwd)"
if [ -z "${MC_HOME:-}" ]; then
  if [ -d "$HOME/.local/share/PrismLauncher" ]; then MC_HOME="$HOME/.local/share/PrismLauncher"; else MC_HOME="$HOME/.minecraft"; fi
fi
MC="$MC_HOME/libraries/com/mojang/minecraft/26.3/minecraft-26.3-client.jar"
FAPI="$(find "$MC_HOME/instances" "$MC_HOME" -maxdepth 5 -path '*/mods/fabric-api-*.jar' 2>/dev/null | head -1)"
cd "$P"
rm -rf build && mkdir -p build/classes build/out build/fapi
(cd build/fapi && unzip -q -o "$FAPI" 'META-INF/jars/*.jar')
LIBS=$(find "$MC_HOME/libraries" -name '*.jar' | sort | tr '\n' ':')
FAPI_JARS=$(find build/fapi -name '*.jar' | sort | tr '\n' ':')
CP="$MC:$LIBS$FAPI_JARS:$ROOT/build/classes"
find src/main/java -name '*.java' > build/sources.txt
javac -encoding UTF-8 -parameters -cp "$CP" -d build/classes @build/sources.txt
cp -r src/main/resources/. build/classes/
jar --create --file build/out/ai-items-probe-0.2.0.jar -C build/classes .
echo "built probe: $P/build/out/ai-items-probe-0.2.0.jar"
