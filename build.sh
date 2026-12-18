#!/usr/bin/env bash
# Build mcdata: bump version, compile with Maven, zip the resource pack into the jar.
# MCDATA se compile contre le plugin VMC (Futiax/VMC) : son clone doit etre a cote, ou dans VMC_DIR.
# On l'installe dans le depot Maven local (sans bump de sa version) avant de compiler.
set -euo pipefail
cd "$(dirname "$0")"

# --- bump patch version in pom.xml ---
VER=$(grep -m1 '<version>' pom.xml | sed -E 's/.*<version>([^<]+)<\/version>.*/\1/')
MAJOR=$(echo "$VER" | cut -d. -f1)
MINOR=$(echo "$VER" | cut -d. -f2)
PATCH=$(echo "$VER" | cut -d. -f3)
NEWPATCH=$((PATCH + 1))
NEWVER="$MAJOR.$MINOR.$NEWPATCH"
sed -i -E "0,/<version>[^<]+<\/version>/s|<version>[^<]+</version>|<version>$NEWVER</version>|" pom.xml
echo "version: $VER -> $NEWVER"

# --- build the resource pack zip (if pack/ has content) ---
if [ -f pack/pack.mcmeta ]; then
	./make-pack.sh
else
	echo "no pack/ directory, skipping pack.zip"
	rm -f src/main/resources/pack.zip
fi

# --- VMC (dependance provided) ---
VMC_DIR=${VMC_DIR:-../VMC}
[ -f "$VMC_DIR/pom.xml" ] || { echo "VMC introuvable dans $VMC_DIR (clone Futiax/VMC a cote, ou VMC_DIR=...)" >&2; exit 1; }
VMC_VER=$(grep -m1 '<version>' "$VMC_DIR/pom.xml" | sed -E 's/.*<version>([^<]+)<\/version>.*/\1/')
( cd "$VMC_DIR" && ./make-pack.sh >/dev/null && mvn -q -DskipTests install )
echo "VMC $VMC_VER installe dans ~/.m2"

# --- compile ---
mvn -q -DskipTests -Dvmc.version="$VMC_VER" package
echo "built target/mcdata-$NEWVER.jar"
