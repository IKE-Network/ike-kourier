#!/bin/bash
# Renders the Kourier Dashboard's icons from the SVGs beside this script, and writes them where the
# build reads them. Run on macOS (swift, iconutil) after changing an SVG; the build itself only reads
# the files written here, which are committed.
#
#   src/main/jpackage-resources/mac/Kourier Dashboard.icns               the app's icon
#   src/main/resources/network/ike/kourier/dashboard/icon-<n>.png        the window's icon
set -euo pipefail

here=$(cd "$(dirname "$0")" && pwd)
main=$(dirname "$here")
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

render() {
    swift "$here/render-svg.swift" "$@"
}

# macOS: the icon set iconutil turns into an .icns, at 1x and 2x of each size.
iconset="$work/Kourier Dashboard.iconset"
mkdir -p "$iconset"
for points in 16 32 128 256 512; do
    render "$here/kourier-dashboard-icon.svg" "$iconset/icon_${points}x${points}.png" "$points"
    render "$here/kourier-dashboard-icon.svg" "$iconset/icon_${points}x${points}@2x.png" $((points * 2))
done
mkdir -p "$main/jpackage-resources/mac"
iconutil -c icns -o "$main/jpackage-resources/mac/Kourier Dashboard.icns" "$iconset"

# The window: the full-bleed icon.
window="$main/resources/network/ike/kourier/dashboard"
mkdir -p "$window"
for pixels in 16 32 48 64 128 256; do
    render "$here/kourier-dashboard-icon-full.svg" "$window/icon-$pixels.png" "$pixels"
done
