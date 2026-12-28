#!/usr/bin/env bash
# Renders every screen without a TV (Robolectric) and refreshes the README's pictures in docs/screenshots/.
#   tools/screenshots.sh
set -euo pipefail
cd "$(dirname "$0")/.."
OUT=app/build/outputs/roborazzi
./gradlew --quiet testDebugUnitTest --tests '*ScreenshotTest*' --rerun
for s in dark-home light-home dark-home-moving dark-apps light-apps dark-controls-sound-picture dark-controls-watch-from \
         dark-controls-living-room-slider light-controls-living-room dark-controls-now-playing dark-controls-appearance \
         dark-colour-home light-colour-apps; do
  cp "$OUT/$s.png" docs/screenshots/
done
echo "All screens: $OUT/    README's: docs/screenshots/"
