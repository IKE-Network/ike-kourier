#!/bin/sh
# Installs the kourier station's software on this machine, from the synced source.
#
# The source is copied out of ~/ike-dev to the station's home and built there, so nothing is
# written into the synced folder and nothing is copied from another machine by hand. The
# station's home is ~/.ike/kourier unless IKE_KOURIER_HOME names another folder. A station that is
# running keeps the software it started with until it is started again.
#
# Run it here, or let the Kourier Dashboard run it on each machine over SSH.
set -eu

SOURCE=$(cd "$(dirname "$0")/.." && pwd)
STATION_HOME=${IKE_KOURIER_HOME:-"$HOME/.ike/kourier"}
case "$STATION_HOME" in
  */ike-dev|*/ike-dev/*) echo "A kourier station's home is never in the synced ike-dev folder: $STATION_HOME" >&2; exit 1 ;;
esac

# The JDK every machine of the fleet keeps at one path (scripts/install-jdk.sh).
JAVA_HOME=${IKE_KOURIER_JAVA_HOME:-"$HOME/Library/Java/JavaVirtualMachines/jdk-27.jdk/Contents/Home"}
if [ ! -x "$JAVA_HOME/bin/java" ]; then
  echo "No JDK at $JAVA_HOME. Run ~/ike-dev/scripts/setup-machine.sh on this machine first." >&2
  exit 1
fi
export JAVA_HOME

# The project's own Maven wrapper builds it with the Maven version the project names. Only
# without it is Maven looked for where the fleet keeps it, since a shell started over SSH has
# a short PATH.
MVN=${IKE_KOURIER_MVN:-}
if [ -z "$MVN" ] && [ -f "$SOURCE/mvnw" ]; then
  MVN="$STATION_HOME/build/mvnw"
fi
if [ -z "$MVN" ]; then
  MVN=$(command -v mvn || true)
fi
if [ -z "$MVN" ]; then
  for candidate in /Library/Java/apache-maven-*/bin/mvn /opt/homebrew/bin/mvn /usr/local/bin/mvn; do
    if [ -x "$candidate" ]; then MVN=$candidate; fi
  done
fi
if [ -z "$MVN" ]; then
  echo "Maven was not found on this machine." >&2
  exit 1
fi

BUILD="$STATION_HOME/build"
mkdir -p "$BUILD" "$STATION_HOME/bin" "$STATION_HOME/app" "$STATION_HOME/log"
chmod 700 "$STATION_HOME"

echo "Copying the source from $SOURCE"
/usr/bin/rsync -a --delete --exclude target --exclude .git --exclude .idea --exclude .claude \
    "$SOURCE/" "$BUILD/"

echo "Building the station with $MVN"
rm -rf "$STATION_HOME/app/lib.new"
( cd "$BUILD" && "$MVN" -B -q -pl ike-kourier-core -DskipTests \
    package org.apache.maven.plugins:maven-dependency-plugin:copy-dependencies \
    -DincludeScope=runtime -DincludeTypes=jar -DoutputDirectory="$STATION_HOME/app/lib.new" )
cp "$BUILD"/ike-kourier-core/target/ike-kourier-core-*.jar "$STATION_HOME/app/lib.new/"
rm -f "$STATION_HOME"/app/lib.new/*-sources.jar "$STATION_HOME"/app/lib.new/*-javadoc.jar

rm -rf "$STATION_HOME/app/lib.old"
if [ -d "$STATION_HOME/app/lib" ]; then mv "$STATION_HOME/app/lib" "$STATION_HOME/app/lib.old"; fi
mv "$STATION_HOME/app/lib.new" "$STATION_HOME/app/lib"
rm -rf "$STATION_HOME/app/lib.old"

cat > "$STATION_HOME/bin/kourier.new" <<LAUNCHER
#!/bin/sh
# The kourier station's command. Written by install-station.sh; do not edit.
IKE_KOURIER_HOME="\${IKE_KOURIER_HOME:-$STATION_HOME}"
export IKE_KOURIER_HOME
exec "$JAVA_HOME/bin/java" --enable-preview --sun-misc-unsafe-memory-access=allow -cp "$STATION_HOME/app/lib/*" network.ike.kourier.station.app.StationCommand "\$@"
LAUNCHER
chmod 755 "$STATION_HOME/bin/kourier.new"
mv "$STATION_HOME/bin/kourier.new" "$STATION_HOME/bin/kourier"

echo "Installed the kourier station at $STATION_HOME"
