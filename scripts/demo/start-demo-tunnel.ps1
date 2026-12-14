<#
.SYNOPSIS
    Starts a temporary Cloudflare Quick Tunnel for the locally running InfraXen frontend (localhost:5173).
.DESCRIPTION
    Non-destructive demo helper:
    - Verifies local frontend (5173) and backend (8080/actuator/health) are already running.
    - Checks that no other cloudflared process is already running.
    - Exposes ONLY localhost:5173 (which proxies /api to localhost:8080).
    - Never touches Docker, PostgreSQL, RabbitMQ, or project source files.
#>

$ErrorActionPreference = 'Stop'

$FrontendUrl = 'http://localhost:5173'
$BackendHealthUrl = 'http://localhost:8080/actuator/health'
$CloudflaredDefaultPath = 'C:\Program Files (x86)\cloudflared\cloudflared.exe'

function Resolve-CloudflaredPath {
    if (Test-Path $CloudflaredDefaultPath) {
        return $CloudflaredDefaultPath
    }
    $cmd = Get-Command cloudflared -ErrorAction SilentlyContinue
    if ($cmd) {
        return $cmd.Source
    }
    return $null
}

Write-Host '=== InfraXen Cloudflare Demo Tunnel Startup ===' -ForegroundColor Cyan

# 1. Verify frontend is running
try {
    $feResponse = Invoke-WebRequest -Uri $FrontendUrl -UseBasicParsing -TimeoutSec 5
    if ($feResponse.StatusCode -ne 200) {
        throw "Unexpected HTTP status $($feResponse.StatusCode)"
    }
    Write-Host "[OK] Frontend reachable at $FrontendUrl" -ForegroundColor Green
}
catch {
    Write-Host "[MISSING] Frontend is not reachable at $FrontendUrl" -ForegroundColor Red
    Write-Host 'Start the frontend first (with demo allowedHosts enabled):'
    Write-Host '  cd C:\Users\ACER\Documents\InfraXen\frontend'
    Write-Host '  $env:VITE_ALLOWED_HOSTS = ".trycloudflare.com"'
    Write-Host '  npm run dev'
    exit 1
}

# 2. Verify backend health is UP
try {
    $beResponse = Invoke-RestMethod -Uri $BackendHealthUrl -Method Get -TimeoutSec 5
    if ($beResponse.status -ne 'UP') {
        throw "Backend status is $($beResponse.status)"
    }
    Write-Host "[OK] Backend healthy at $BackendHealthUrl" -ForegroundColor Green
}
catch {
    Write-Host "[MISSING] Backend is not healthy at $BackendHealthUrl" -ForegroundColor Red
    Write-Host 'Start Docker (Postgres/RabbitMQ) and the Spring Boot backend first:'
    Write-Host '  cd C:\Users\ACER\Documents\InfraXen\backend'
    Write-Host '  .\mvnw.cmd spring-boot:run'
    exit 1
}

# 3. Ensure no existing cloudflared Quick Tunnel is running
$existingTunnel = Get-Process -Name 'cloudflared' -ErrorAction SilentlyContinue
if ($existingTunnel) {
    Write-Host "[WARN] cloudflared is already running (PID: $($existingTunnel.Id -join ', '))." -ForegroundColor Yellow
    Write-Host 'Stop it first with .\scripts\demo\stop-demo-tunnel.ps1 before starting a new tunnel.'
    exit 1
}

# 4. Locate cloudflared executable
$cloudflared = Resolve-CloudflaredPath
if (-not $cloudflared) {
    Write-Host '[MISSING] cloudflared.exe was not found.' -ForegroundColor Red
    Write-Host "Expected at: $CloudflaredDefaultPath (or on PATH)."
    exit 1
}

Write-Host ''
Write-Host 'SECURITY NOTICE:' -ForegroundColor Yellow
Write-Host ' - Anyone with the generated *.trycloudflare.com URL can reach the InfraXen UI and /api proxy.'
Write-Host ' - Do NOT use real production AWS credentials or sensitive personal data in demo accounts.'
Write-Host ' - Quick Tunnel URLs are temporary/ephemeral and subject to Cloudflare rate limits (HTTP 429).'
Write-Host ' - If browser requests return CORS 403, restart the backend with:'
Write-Host '   $env:CORS_ALLOWED_ORIGINS = "http://localhost:5173,https://<your-tunnel>.trycloudflare.com"'
Write-Host ''
Write-Host "Starting Quick Tunnel -> $FrontendUrl (press Ctrl+C or run stop-demo-tunnel.ps1 to stop)..." -ForegroundColor Cyan

& $cloudflared tunnel --url $FrontendUrl
