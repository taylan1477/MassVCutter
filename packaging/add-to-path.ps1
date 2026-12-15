param(
    [switch]$Remove
)

$ErrorActionPreference = "Stop"
$InstallDir = $PSScriptRoot.TrimEnd('\')
$CurrentUserPath = [Environment]::GetEnvironmentVariable("Path", "User")
if (-not $CurrentUserPath) { $CurrentUserPath = "" }

$Entries = @($CurrentUserPath -split ';' | Where-Object { $_ -and $_.Trim() -ne "" })
$NormalizedInstall = $InstallDir.ToLowerInvariant()

if ($Remove) {
    $Filtered = @($Entries | Where-Object { $_.Trim().TrimEnd('\').ToLowerInvariant() -ne $NormalizedInstall })
    [Environment]::SetEnvironmentVariable("Path", ($Filtered -join ';'), "User")
    Write-Host "Removed '$InstallDir' from user PATH." -ForegroundColor Yellow
    exit 0
}

$AlreadyPresent = $Entries | Where-Object { $_.Trim().TrimEnd('\').ToLowerInvariant() -eq $NormalizedInstall }
if ($AlreadyPresent) {
    Write-Host "'$InstallDir' is already on your user PATH." -ForegroundColor Green
} else {
    $Updated = ($Entries + $InstallDir) -join ';'
    [Environment]::SetEnvironmentVariable("Path", $Updated, "User")
    Write-Host "Added '$InstallDir' to your user PATH." -ForegroundColor Green
}

Write-Host "Open a new PowerShell/Terminal window and run: mvc --help" -ForegroundColor Cyan
