#!/usr/bin/env bash
# 回归门禁：只跑 *GuardTest / *RegressionTest，防「修好的 bug 被后来的功能改回来」。
# 约定见 CLAUDE.md「验证」；无匹配测试时不算失败。
set -euo pipefail
cd "$(dirname "$0")/../.."

# GUI / IDE 拉起的 git 可能拿不到登录 shell 的 PATH，这里兜一层并在失败时说清原因
MVN=$(command -v mvn || command -v mvn.cmd || true)
if [ -z "$MVN" ] && [ -n "${MAVEN_HOME:-}" ]; then
  MVN="$MAVEN_HOME/bin/mvn"
fi
if [ -z "$MVN" ]; then
  echo "回归门禁：找不到 mvn（PATH 与 MAVEN_HOME 里都没有）。" >&2
  exit 1
fi

echo "回归门禁：跑 *GuardTest / *RegressionTest…" >&2

# -am: 单模块不编译依赖模块会用到 ~/.m2 旧 jar，报方法签名对不上的假错
exec "$MVN" -B -pl ruoyi-modules/ruoyi-heron -am test \
  -Dtest='*GuardTest,*RegressionTest' \
  -Dsurefire.failIfNoSpecifiedTests=false
