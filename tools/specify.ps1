param(
    [Parameter(ValueFromRemainingArguments = $true)]
    [string[]]$SpecKitArgs
)

$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$cachePath = Join-Path $projectRoot '.local/spec-kit/uv-cache'
$uvxPath = (Get-Command uvx -ErrorAction Stop).Source
$previousToolDir = $env:UV_TOOL_DIR

Push-Location $projectRoot
try {
    $env:UV_TOOL_DIR = Join-Path $projectRoot '.local/spec-kit/uv-tools'
    & $uvxPath --cache-dir $cachePath --no-build --no-python-downloads --from 'specify-cli==1.3.0' specify @SpecKitArgs
    $specKitExitCode = $LASTEXITCODE
}
finally {
    $env:UV_TOOL_DIR = $previousToolDir
    Pop-Location
}

exit $specKitExitCode
