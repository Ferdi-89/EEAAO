$ErrorActionPreference = "Stop"

$machinePath = [System.Environment]::GetEnvironmentVariable("Path","Machine")
$userPath = [System.Environment]::GetEnvironmentVariable("Path","User")
$env:PATH = "$env:USERPROFILE\.cargo\bin;$userPath;$machinePath"

$repoDir = Split-Path -Parent $PSScriptRoot
$targetDir = Join-Path $env:USERPROFILE ".eeaao-target"
$env:CARGO_TARGET_DIR = $targetDir

# Dev defaults (override these in your shell before calling this script)
if (-not $env:EEAAO_DATA_DIR) { $env:EEAAO_DATA_DIR = Join-Path $repoDir "data-dev" }
if (-not $env:EEAAO_MASTER_KEY) { $env:EEAAO_MASTER_KEY = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef" }
if (-not $env:EEAAO_JWT_SECRET) { $env:EEAAO_JWT_SECRET = "dev-jwt-secret-change-in-production-min32" }
if (-not $env:EEAAO_INTERNAL_TOKEN) { $env:EEAAO_INTERNAL_TOKEN = "dev-internal-token-change-in-production" }
if (-not $env:EEAAO_ADMIN_PASSWORD) { $env:EEAAO_ADMIN_PASSWORD = "change-me-dev" }
if (-not $env:EEAAO_AI_MODE) { $env:EEAAO_AI_MODE = "confirm_high_risk" }

Write-Host "==> Building EEAAO workspace (debug)..." -ForegroundColor Cyan
cargo build --workspace --manifest-path (Join-Path $repoDir "Cargo.toml")
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

$binDir = Join-Path $targetDir "debug"
$services = @("eeaao-gateway", "eeaao-notify", "eeaao-planner", "eeaao-telemetry", "eeaao-accounts", "eeaao-ai")

# Stop any previous dev instances cleanly
& (Join-Path $PSScriptRoot "stop_dev.ps1")

Write-Host "==> Starting 6 microservices..." -ForegroundColor Cyan
foreach ($svc in $services) {
    $exe = Join-Path $binDir "$svc.exe"
    $proc = Start-Process -FilePath $exe -WorkingDirectory $repoDir -WindowStyle Hidden -PassThru
    Write-Host "    $svc started (PID $($proc.Id))"
}

Start-Sleep -Seconds 2
Write-Host ""
Write-Host "EEAAO Web Control UI: http://127.0.0.1:8080" -ForegroundColor Green
Write-Host "Login: admin / $env:EEAAO_ADMIN_PASSWORD" -ForegroundColor Yellow
Write-Host "Stop all: .\scripts\stop_dev.ps1" -ForegroundColor DarkGray
