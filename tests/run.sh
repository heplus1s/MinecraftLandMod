#!/usr/bin/env bash
# Run the targeted Land change in a new temporary directory, not in a Minecraft world.
set -euo pipefail
test_dir=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
land=$(dirname "$test_dir")
search=$land
while [[ ! -r "$search/tools/toolchain.sh" ]]; do
  [[ "$search" != / ]] || { echo 'Missing build toolchain'; exit 2; }
  search=$(dirname "$search")
done
source "$search/tools/toolchain.sh"
d=$(mktemp -d)
trap 'rm -rf "$d"' EXIT
find "$land/src/" -name '*.java' -print >"$d/inputs"
find "$test_dir" -name '*.java' -print >>"$d/inputs"
java -jar "$ecj" -17 -nowarn -encoding UTF-8 -proc:none -cp "$namedcp" -d "$d/classes" @"$d/inputs"
(cd "$d/classes" && zip -qr "$d/named.jar" dev)
remap named intermediary "$d/named.jar" "$d/test.jar" "${named_libs[@]}"
libs=("$cache"/libs/*.jar)
libcp="$(IFS=:; echo "${libs[*]}")"
commons="$ws/mod_debug/tools/gradle-8.10.2/lib/commons-io-2.15.1.jar"
runtime="$d/test.jar:$cache/client-intermediary.jar:$annotation:$loader:$libcp:$commons"
java -cp "$runtime" dev.jdguo.land.world.WarOwnerChangeTest

java -cp "$runtime" dev.jdguo.land.api.OfflineClaimOwnerGuardTest
