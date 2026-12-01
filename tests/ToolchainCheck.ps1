# Verifies startup configuration before launching the Android build graph.
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$criteriaPath = Join-Path $root 'gradle/gradle-daemon-jvm.properties'
if (-not (Test-Path -LiteralPath $criteriaPath)) { throw 'Missing JDK 21 daemon criteria' }
$criteria = Get-Content -Raw -LiteralPath $criteriaPath
if ($criteria -notmatch '(?m)^toolchainVersion=21\r?$') { throw 'Gradle daemon must use JDK 21' }
$wrapper = Get-Content -Raw -LiteralPath (Join-Path $root 'gradle/wrapper/gradle-wrapper.properties')
if ($wrapper -notmatch '(?m)^distributionSha256Sum=[a-f0-9]{64}\r?$') { throw 'Missing Gradle distribution checksum' }
Write-Output 'Toolchain check OK'
