# 从仓库根 .env 注入 HERON_PASSWORD / HERON_DB_PASSWORD 后启动 dev（8085）
$ErrorActionPreference = 'Stop'
$root = Resolve-Path (Join-Path $PSScriptRoot '..' | Join-Path -ChildPath '..')
$envFile = Join-Path $root '.env'
if (-not (Test-Path $envFile)) {
    Write-Host "缺少 $envFile，请复制 .env.example 并填写密码。"
    exit 1
}
Get-Content $envFile | ForEach-Object {
    $line = $_.Trim()
    if ($line -eq '' -or $line.StartsWith('#')) { return }
    $i = $line.IndexOf('=')
    if ($i -lt 1) { return }
    $name = $line.Substring(0, $i).Trim()
    $value = $line.Substring($i + 1).Trim()
    Set-Item -Path "Env:$name" -Value $value
}
if (-not $env:HERON_DB_PASSWORD -and $env:HERON_PASSWORD) {
    $env:HERON_DB_PASSWORD = $env:HERON_PASSWORD
}
$jar = Join-Path $root 'ruoyi-admin\target\heron.jar'
if (-not (Test-Path $jar)) {
    Write-Host "缺少 $jar，请先 mvn -pl ruoyi-admin -am package -Pdev -DskipTests"
    exit 1
}
Set-Location $root
# 审稿模型用 z-ai/glm-5.3-flash（用户 2026-12-09 加入真实调用白名单），不在此处覆盖。
java -jar (Join-Path $root 'ruoyi-admin\target\heron.jar') --spring.profiles.active=dev --server.port=8085 --captcha.enable=false
