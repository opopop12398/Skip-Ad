#!/bin/bash
# v2.1.19 分批串行 jvmTest（批1已跑完：237 tests 1 failed = MatchNodeReader 存量flaky）
cd /home/z/skip-ad-repo/skip-ad-v8 || exit 1

run_batch() {
  local name=$1; shift
  echo "=== BATCH $name START $(date +%T) ==="
  ./gradlew :gkd-app:jvmTest "$@" -Dorg.gradle.workers.max=1 --console=plain > /tmp/jt-batch$name.log 2>&1
  local rc=$?
  mkdir -p /tmp/jt-evidence/batch$name
  cp gkd-app/build/test-results/jvmTest/*.xml /tmp/jt-evidence/batch$name/ 2>/dev/null
  echo "=== BATCH $name END rc=$rc $(date +%T) ==="
}

run_batch 2 --tests "li.gkd.app.subscription.*" --tests "li.gkd.app.rule.*"
run_batch 3 --tests "li.gkd.app.ui.*" --tests "li.gkd.app.upload.*" --tests "li.gkd.app.app.AppCatalogTest"
run_batch 4 --tests "li.gkd.app.network.*" --tests "li.gkd.app.record.*" --tests "li.gkd.app.snapshot.*" --tests "li.gkd.app.state.MutexStateTest" --tests "li.gkd.app.time.TimeFormatTest"
run_batch 5 --tests "li.gkd.app.storage.*" --tests "li.gkd.app.backup.*" --tests "li.gkd.app.development.*" --tests "li.gkd.app.logging.*" --tests "li.gkd.app.ApplicationIntegrationTest" --tests "li.gkd.app.DesktopAppCatalogTest" --tests "li.gkd.app.DesktopServiceSimulationTest" --tests "li.gkd.app.DesktopSimulatorStorageTest" --tests "li.gkd.app.ImageCacheTest" --tests "li.gkd.app.PrivilegeRestrictionTest" --tests "li.gkd.app.SimulatorPersistenceTest" --tests "li.gkd.app.SimulatorStoreTest"
# 批6：MatchNodeReaderTest 单独重跑——证明批1那个失败是 flaky 而非本轮回归
run_batch 6 --tests "li.gkd.app.matching.query.MatchNodeReaderTest"
echo "ALL BATCHES DONE $(date +%T)"
