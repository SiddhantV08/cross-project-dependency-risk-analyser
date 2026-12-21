#!/bin/sh
# Runs the JUnit tests without Maven. Needs the JUnit console launcher:
#   JUNIT_JAR=/path/to/junit-platform-console-standalone-1.10.2.jar sh run-tests.sh
# (download: https://repo1.maven.org/maven2/org/junit/platform/junit-platform-console-standalone/1.10.2/)
set -e
cd "$(dirname "$0")"
if [ -z "$JUNIT_JAR" ] || [ ! -f "$JUNIT_JAR" ]; then
  echo "Set JUNIT_JAR to junit-platform-console-standalone-1.10.2.jar (or use: mvn test)"; exit 2
fi
SEP=":"
case "$(uname -s 2>/dev/null)" in MINGW*|MSYS*|CYGWIN*) SEP=";"; export MSYS_NO_PATHCONV=1;; esac
sh build.sh
rm -rf build/test-classes && mkdir -p build/test-classes
javac --release 17 -encoding UTF-8 -cp "build/classes${SEP}${JUNIT_JAR}" -d build/test-classes $(find src/test/java -name '*.java')
[ -d src/test/resources ] && cp -R src/test/resources/. build/test-classes/
java -Djava.awt.headless=true -jar "$JUNIT_JAR" execute -cp "build/classes${SEP}build/test-classes" --scan-classpath \
  --disable-banner --details=summary --details-theme=ascii "$@"
