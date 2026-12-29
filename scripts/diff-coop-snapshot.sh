#!/usr/bin/env bash
# Coop snapshot (docs/system-code-analyzer-coop-branch) vs repo src
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
COOP="$ROOT/docs/system-code-analyzer-coop-branch"
LIVE="$ROOT/src"

if [[ ! -f "$COOP/pom.xml" ]]; then
  echo "Coop snapshot yok: $COOP/pom.xml bulunamadı"
  echo "Masaüstü projesini docs/system-code-analyzer-coop-branch/ altına kopyalayın."
  exit 1
fi

FILES=(
  main/java/com/scanner/complexity/ViolationFlagsJson.java
  main/java/com/scanner/complexity/HealthScoreEngine.java
  main/java/com/scanner/complexity/MethodMetric.java
  main/java/com/scanner/complexity/PmdFileMetricsBuilder.java
  main/java/com/scanner/complexity/AnalysisReportJsonWriter.java
  main/java/com/scanner/complexity/HealthScoreMeasurement.java
  main/resources/config/health-score-catalog.yaml
  main/resources/config/pmd-ruleset-complexity.xml
)

for f in "${FILES[@]}"; do
  c="$COOP/src/$f"
  l="$LIVE/${f#main/}"
  if [[ ! -f "$c" ]]; then
    echo "MISSING in coop: $f"
    continue
  fi
  if [[ ! -f "$l" ]]; then
    echo "MISSING in main: $f"
    continue
  fi
  if diff -q "$c" "$l" >/dev/null 2>&1; then
    echo "SAME  $f"
  else
    echo "DIFF  $f"
    diff -u "$c" "$l" | head -40 || true
    echo "---"
  fi
done