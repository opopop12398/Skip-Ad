#!/bin/bash
# v2.1.21 全量 jvmTest 分批串行（§四十三.3 永久纪律：4GB 容器 + 已腾内存环境；
# 新增 li.gkd.app.font.FontCatalogTest 随批4 network 附近跑；MatchNodeReaderTest
# 存量环境性 flaky 单独批6——失败按 §三十六.3 干净基线归因规约处理）
cd /home/z/my-project/skip-ad-repo/skip-ad-v8 || exit 1

run_batch() {
  local name=$1; shift
  echo "=== BATCH $name START $(date +%T) ==="
  # §四十八批跑器坑2的对称面：调用侧已带 --tests 对，"$@" 直接透传——
  # 不得再循环前置 --tests（对已含 flag 的元素前置 = 参数三连翻倍）
  ./gradlew :gkd-app:jvmTest "$@" \
    -Dorg.gradle.jvmargs="-Xmx1000m -XX:MaxMetaspaceSize=450m" \
    -Dorg.gradle.workers.max=1 --console=plain > /tmp/jt-v2122-batch$name.log 2>&1
  local rc=$?
  mkdir -p /tmp/jt-v2122-evidence/batch$name
  cp gkd-app/build/test-results/jvmTest/*.xml /tmp/jt-v2122-evidence/batch$name/ 2>/dev/null
  echo "=== BATCH $name END rc=$rc $(date +%T) ==="
}

run_batch 1 --tests "li.gkd.app.matching.query.*" --tests "li.gkd.app.matching.ForegroundRuleSnapshotTest" --tests "li.gkd.app.matching.MatchCoordinatorTest" --tests "li.gkd.app.matching.MatchDeadlinesTest" --tests "li.gkd.app.matching.MatchDiagnosticLifetimeTest" --tests "li.gkd.app.matching.RuleReconciliationTest" --tests "li.gkd.app.matching.RuleRuntimeTest" --tests "li.gkd.app.matching.action.*" --tests "li.gkd.app.matching.diagnostics.*" --tests "li.gkd.app.matching.input.*"
run_batch 2 --tests "li.gkd.app.matching.scenarios.*" --tests "li.gkd.app.subscription.*" --tests "li.gkd.app.rule.*"
run_batch 3 --tests "li.gkd.app.ui.*" --tests "li.gkd.app.upload.*" --tests "li.gkd.app.app.AppCatalogTest"
run_batch 4 --tests "li.gkd.app.network.*" --tests "li.gkd.app.font.*" --tests "li.gkd.app.record.*" --tests "li.gkd.app.snapshot.*" --tests "li.gkd.app.state.MutexStateTest" --tests "li.gkd.app.time.TimeFormatTest"
run_batch 5 --tests "li.gkd.app.storage.*" --tests "li.gkd.app.backup.*" --tests "li.gkd.app.development.*" --tests "li.gkd.app.logging.*" --tests "li.gkd.app.crash.*" --tests "li.gkd.app.external.*" --tests "li.gkd.app.ApplicationIntegrationTest" --tests "li.gkd.app.DesktopAppCatalogTest" --tests "li.gkd.app.DesktopServiceSimulationTest" --tests "li.gkd.app.DesktopSimulatorStorageTest" --tests "li.gkd.app.ImageCacheTest" --tests "li.gkd.app.PrivilegeRestrictionTest" --tests "li.gkd.app.SimulatorPersistenceTest" --tests "li.gkd.app.SimulatorStoreTest"
# 批6：MatchNodeReaderTest 单独再跑（存量环境性 flaky 对照）
run_batch 6 --tests "li.gkd.app.matching.query.MatchNodeReaderTest"
echo "ALL BATCHES DONE $(date +%T)"
