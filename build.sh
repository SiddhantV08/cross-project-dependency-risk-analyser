#!/bin/sh
# Compile only (used by run.sh, run-tests.sh and CI). Needs Java 17+.
set -e
cd "$(dirname "$0")"
rm -rf build/classes
mkdir -p build/classes
javac --release 17 -encoding UTF-8 -d build/classes $(find src/main/java -name '*.java')
cp -R src/main/resources/. build/classes/
