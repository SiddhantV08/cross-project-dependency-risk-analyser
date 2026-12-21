#!/bin/sh
# Builds and starts the app on Linux / macOS. Needs Java 17 or newer. No Maven needed.
#   sh run.sh                                   opens the window
#   sh run.sh --cli samples/sample3-vulnerable-hospital --html report.html
set -e
cd "$(dirname "$0")"
rm -rf build/classes
mkdir -p build/classes
javac --release 17 -encoding UTF-8 -d build/classes $(find src/main/java -name '*.java')
cp -R src/main/resources/. build/classes/
java -cp build/classes com.cpdra.Main "$@"
