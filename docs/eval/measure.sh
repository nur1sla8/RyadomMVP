#!/bin/sh
# Замер качества разбора речи и порядка волонтёров. Отчёт: app/build/reports/quality.md
set -e
cd "$(dirname "$0")/../.."
# Gradle этого проекта не работает на слишком новой Java: берём ту, что внутри Android Studio.
STUDIO="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
[ -n "$JAVA_HOME" ] || { [ -d "$STUDIO" ] && export JAVA_HOME="$STUDIO"; }
sh ./gradlew -q testDebugUnitTest --tests '*QualityReportTest' --rerun
cat app/build/reports/quality.md
