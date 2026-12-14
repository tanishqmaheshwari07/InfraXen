<#
.SYNOPSIS
    Stops any running Cloudflare Quick Tunnel (cloudflared) processes without touching local dev services.
#>

$ErrorActionPreference = 'Stop'

$procs = Get-Process -Name 'cloudflared' -ErrorAction SilentlyContinue
if (-not $procs) {
    Write-Host '[INFO] No running cloudflared tunnel process found.' -ForegroundColor Gray
    exit 0
}

foreach ($proc in $procs) {
    Stop-Process -Id $proc.Id -Force
    Write-Host "[OK] Stopped cloudflared process (PID $($proc.Id))." -ForegroundColor Green
}

Write-Host 'Localhost Vite (5173), Spring Boot (8080), PostgreSQL, and RabbitMQ were left untouched.' -ForegroundColor Cyan
