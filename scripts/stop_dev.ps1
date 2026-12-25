$services = @("eeaao-gateway", "eeaao-notify", "eeaao-planner", "eeaao-telemetry", "eeaao-accounts", "eeaao-ai")
foreach ($svc in $services) {
    Get-Process -Name $svc -ErrorAction SilentlyContinue | Stop-Process -Force
}
Write-Host "Stopped all EEAAO dev microservices."
