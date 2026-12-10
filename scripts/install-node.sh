#!/bin/sh
# Installs the kourier node's software on this machine, from the synced source.
#
# The source is copied out of ~/ike-dev to the node's home and built there, so nothing is
# written into the synced folder and nothing is copied from another machine by hand. The
# node's home is ~/.ike/kourier unless IKE_KOURIER_HOME names another folder. A node that is
# running keeps the software it started with until it is started again.
#
# Run it here, or let the Kourier Dashboard run it on each machine over SSH.
set -eu

SOURCE=$(cd "$(dirname "$0")/.." && pwd)
NODE_HOME=${IKE_KOURIER_HOME:-"$HOME/.ike/kourier"}
case "$NODE_HOME" in
  */ike-dev|*/ike-dev/*) echo "A kourier node's home is never in the synced ike-dev folder: $NODE_HOME" >&2; exit 1 ;;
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
  MVN="$NODE_HOME/build/mvnw"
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

BUILD="$NODE_HOME/build"
mkdir -p "$BUILD" "$NODE_HOME/bin" "$NODE_HOME/app" "$NODE_HOME/log"
chmod 700 "$NODE_HOME"

echo "Copying the source from $SOURCE"
/usr/bin/rsync -a --delete --exclude target --exclude .git --exclude .idea --exclude .claude \
    "$SOURCE/" "$BUILD/"

echo "Building the node with $MVN"
rm -rf "$NODE_HOME/app/lib.new"
( cd "$BUILD" && "$MVN" -B -q -pl ike-kourier-core -DskipTests \
    package org.apache.maven.plugins:maven-dependency-plugin:copy-dependencies \
    -DincludeScope=runtime -DincludeTypes=jar -DoutputDirectory="$NODE_HOME/app/lib.new" )
cp "$BUILD"/ike-kourier-core/target/ike-kourier-core-*.jar "$NODE_HOME/app/lib.new/"
rm -f "$NODE_HOME"/app/lib.new/*-sources.jar "$NODE_HOME"/app/lib.new/*-javadoc.jar

rm -rf "$NODE_HOME/app/lib.old"
if [ -d "$NODE_HOME/app/lib" ]; then mv "$NODE_HOME/app/lib" "$NODE_HOME/app/lib.old"; fi
mv "$NODE_HOME/app/lib.new" "$NODE_HOME/app/lib"
rm -rf "$NODE_HOME/app/lib.old"

cat > "$NODE_HOME/bin/kourier.new" <<LAUNCHER
#!/bin/sh
# The kourier node's command. Written by install-node.sh; do not edit.
IKE_KOURIER_HOME="\${IKE_KOURIER_HOME:-$NODE_HOME}"
export IKE_KOURIER_HOME
exec "$JAVA_HOME/bin/java" --enable-preview --sun-misc-unsafe-memory-access=allow -cp "$NODE_HOME/app/lib/*" network.ike.kourier.node.app.NodeCommand "\$@"
LAUNCHER
chmod 755 "$NODE_HOME/bin/kourier.new"
mv "$NODE_HOME/bin/kourier.new" "$NODE_HOME/bin/kourier"

echo "Installed the kourier node at $NODE_HOME"
