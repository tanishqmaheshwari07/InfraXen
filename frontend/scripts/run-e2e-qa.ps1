param(
  [string]$AdminEmail,
  [string]$MemberEmail,
  [string]$TargetConnection = "AWS Mumbai Lab",
  [string]$TargetOrg = "InfraXen AWS Lab"
)

$ErrorActionPreference = "Stop"

if (-not $AdminEmail) {
  $AdminEmail = Read-Host "Enter InfraXen ADMIN test account email (e.g. tanishq@gmail.com)"
}
if (-not $AdminEmail.Trim()) {
  throw "ADMIN email is required to execute authenticated QA."
}

$secureAdminPwd = Read-Host "Enter ADMIN password (hidden)" -AsSecureString
$adminBstr = [System.Runtime.InteropServices.Marshal]::SecureStringToBSTR($secureAdminPwd)

$memberBstr = [IntPtr]::Zero
if ($MemberEmail -and $MemberEmail.Trim()) {
  $secureMemberPwd = Read-Host "Enter MEMBER password for $MemberEmail (hidden)" -AsSecureString
  $memberBstr = [System.Runtime.InteropServices.Marshal]::SecureStringToBSTR($secureMemberPwd)
}

try {
  $env:INFRAXEN_QA_EMAIL = $AdminEmail.Trim()
  $env:INFRAXEN_QA_PASSWORD = [System.Runtime.InteropServices.Marshal]::PtrToStringAuto($adminBstr)
  $env:INFRAXEN_QA_CONNECTION = $TargetConnection
  $env:INFRAXEN_QA_ORG = $TargetOrg

  if ($MemberEmail -and $MemberEmail.Trim() -and $memberBstr -ne [IntPtr]::Zero) {
    $env:INFRAXEN_QA_MEMBER_EMAIL = $MemberEmail.Trim()
    $env:INFRAXEN_QA_MEMBER_PASSWORD = [System.Runtime.InteropServices.Marshal]::PtrToStringAuto($memberBstr)
  }

  Push-Location (Join-Path $PSScriptRoot "..")
  try {
    npm run test:e2e
    exit $LASTEXITCODE
  } finally {
    Pop-Location
  }
} finally {
  if ($adminBstr -ne [IntPtr]::Zero) {
    [System.Runtime.InteropServices.Marshal]::ZeroFreeBSTR($adminBstr)
  }
  if ($memberBstr -ne [IntPtr]::Zero) {
    [System.Runtime.InteropServices.Marshal]::ZeroFreeBSTR($memberBstr)
  }
  Remove-Item Env:\INFRAXEN_QA_PASSWORD -ErrorAction SilentlyContinue
  Remove-Item Env:\INFRAXEN_QA_MEMBER_PASSWORD -ErrorAction SilentlyContinue
  Remove-Item Env:\INFRAXEN_QA_EMAIL -ErrorAction SilentlyContinue
  Remove-Item Env:\INFRAXEN_QA_MEMBER_EMAIL -ErrorAction SilentlyContinue
}
