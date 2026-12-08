#!/bin/bash
# v2.1.20 全量 jvmTest 分批串行（用户永久记录的 4GB 容器生存纪律：
#   单进程全量连续两次被系统击杀（OOM + SIGTERM，第二次跑 1h46m）——
#   96 类分 6 批，每批独立 gradle 调用（~34s/批），挂了只重跑该批；
#   构建期暂停非必要内存大户（next-server ~760MB））
cd /home/z/my-project/skip-ad-repo/skip-ad-v8 || exit 1

run_batch() {
  local name=$1; shift
  echo "=== BATCH $name START $(date +%T) ==="
  ./gradlew :gkd-app:jvmTest "$@" \
    -Dorg.gradle.jvmargs="-Xmx1000m -XX:MaxMetaspaceSize=450m" \
    -Dorg.gradle.workers.max=1 --console=plain > /tmp/jt-v2120-batch$name.log 2>&1
  local rc=$?
  mkdir -p /tmp/jt-v2120-evidence/batch$name
  cp gkd-app/build/test-results/jvmTest/*.xml /tmp/jt-v2120-evidence/batch$name/ 2>/dev/null
  echo "=== BATCH $name END rc=$rc $(date +%T) ==="
}

run_batch 1 --tests "li.gkd.app.matching.query.*" --tests "li.gkd.app.matching.ForegroundRuleSnapshotTest" --tests "li.gkd.app.matching.MatchCoordinatorTest" --tests "li.gkd.app.matching.MatchDeadlinesTest" --tests "li.gkd.app.matching.MatchDiagnosticLifetimeTest" --tests "li.gkd.app.matching.RuleReconciliationTest" --tests "li.gkd.app.matching.RuleRuntimeTest" --tests "li.gkd.app.matching.action.*" --tests "li.gkd.app.matching.diagnostics.*" --tests "li.gkd.app.matching.input.*" --tests "li.gkd.app.matching.gkd.*"
run_batch 2 --tests "li.gkd.app.subscription.*" --tests "li.gkd.app.rule.*"
run_batch 3 --tests "li.gkd.app.ui.*" --tests "li.gkd.app.upload.*" --tests "li.gkd.app.app.AppCatalogTest"
run_batch 4 --tests "li.gkd.app.network.*" --tests "li.gkd.app.record.*" --tests "li.gkd.app.snapshot.*" --tests "li.gkd.app.state.MutexStateTest" --tests "li.gkd.app.time.TimeFormatTest"
run_batch 5 --tests "li.gkd.app.storage.*" --tests "li.gkd.app.backup.*" --tests "li.gkd.app.development.*" --tests "li.gkd.app.logging.*" --tests "li.gkd.app.ApplicationIntegrationTest" --tests "li.gkd.app.DesktopAppCatalogTest" --tests "li.gkd.app.DesktopServiceSimulationTest" --tests "li.gkd.app.DesktopSimulatorStorageTest" --tests "li.gkd.app.ImageCacheTest" --tests "li.gkd.app.PrivilegeRestrictionTest" --tests "li.gkd.app.SimulatorPersistenceTest" --tests "li.gkd.app.SimulatorStoreTest"
# 批6：MatchNodeReaderTest 单独再跑——存量 flaky 的对照证据（本轮树 vs 基线树）
run_batch 6 --tests "li.gkd.app.matching.query.MatchNodeReaderTest"
echo "ALL BATCHES DONE $(date +%T)"
