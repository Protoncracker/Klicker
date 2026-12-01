# Checks the build graph and constraints before Gradle compilation.
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$modules = @('core-model', 'core-engine', 'core-store', 'backend-api', 'backend-a11y', 'backend-shizuku', 'backend-root', 'app')
$settingsPath = Join-Path $root 'settings.gradle.kts'
if (-not (Test-Path -LiteralPath $settingsPath)) { throw 'Missing settings.gradle.kts' }
$settings = Get-Content -Raw -LiteralPath $settingsPath
foreach ($module in $modules) {
    if (-not (Test-Path -LiteralPath (Join-Path $root "$module/build.gradle.kts"))) { throw "Missing build file: $module" }
    if (-not (Test-Path -LiteralPath (Join-Path $root "$module/INTENT.intb"))) { throw "Missing IntentBlueprint: $module" }
    if ($settings -notmatch [regex]::Escape(":$module")) { throw "Module absent from settings: $module" }
}
if (@([regex]::Matches($settings, 'include\(\s*":')).Count -ne $modules.Count) { throw 'Unexpected module count' }
$catalogPath = Join-Path $root 'gradle/libs.versions.toml'
if (-not (Test-Path -LiteralPath $catalogPath)) { throw 'Missing version catalog' }
$catalog = Get-Content -Raw -LiteralPath $catalogPath
foreach ($version in @('8.13.0', '2.3.21', '2026.05.00', '36', '29')) {
    if ($catalog -notmatch [regex]::Escape($version)) { throw "Missing required pinned version: $version" }
}
foreach ($module in @('core-model', 'core-engine', 'core-store', 'backend-api')) {
    $build = Get-Content -Raw -LiteralPath (Join-Path $root "$module/build.gradle.kts")
    if ($build -match 'com\.android\.') { throw "Android plugin in JVM module: $module" }
}
if (Test-Path -LiteralPath (Join-Path $root 'local.properties')) { throw 'Test requires local.properties to be absent' }
Write-Output 'Structure check OK'
