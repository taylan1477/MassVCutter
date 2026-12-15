param(
    [switch]$Remove
)

$ErrorActionPreference = "Stop"
$InstallDir = $PSScriptRoot.TrimEnd('\')

if ($InstallDir -match '^[A-Za-z]:\\?$' -or $InstallDir.Contains(';')) {
    throw "Refusing unsafe installation directory for PATH modification: $InstallDir"
}
if (-not $Remove -and -not (Test-Path (Join-Path $InstallDir "mvc.exe"))) {
    throw "mvc.exe not found in '$InstallDir'. Run this script from your MassVideoCutter install folder."
}

$NormalizedInstall = $InstallDir.ToLowerInvariant()
$RegKey = [Microsoft.Win32.Registry]::CurrentUser.OpenSubKey("Environment", $true)
if (-not $RegKey) {
    throw "Could not open HKCU:\Environment registry key."
}

try {
    # Read with DoNotExpandEnvironmentNames so existing %USERPROFILE% / %VAR% values are preserved
    $RawPath = $RegKey.GetValue("Path", "", [Microsoft.Win32.RegistryValueOptions]::DoNotExpandEnvironmentNames)
    if ($null -eq $RawPath) { $RawPath = "" }
    $Entries = @($RawPath.ToString() -split ';' | Where-Object { $_ -and $_.Trim() -ne "" })

    if ($Remove) {
        $Filtered = @($Entries | Where-Object {
            $_.Trim().Trim('"').TrimEnd('\').ToLowerInvariant() -ne $NormalizedInstall
        })
        $RegKey.SetValue("Path", ($Filtered -join ';'), [Microsoft.Win32.RegistryValueKind]::ExpandString)
        Write-Host "Removed '$InstallDir' from user PATH." -ForegroundColor Yellow
        exit 0
    }

    $AlreadyPresent = $Entries | Where-Object {
        $_.Trim().Trim('"').TrimEnd('\').ToLowerInvariant() -eq $NormalizedInstall
    }
    if ($AlreadyPresent) {
        Write-Host "'$InstallDir' is already on your user PATH." -ForegroundColor Green
    } else {
        $Updated = ($Entries + $InstallDir) -join ';'
        $RegKey.SetValue("Path", $Updated, [Microsoft.Win32.RegistryValueKind]::ExpandString)
        Write-Host "Added '$InstallDir' to your user PATH (preserving REG_EXPAND_SZ)." -ForegroundColor Green
    }
} finally {
    $RegKey.Dispose()
}

Write-Host "Open a new PowerShell/Terminal window and run: mvc --help" -ForegroundColor Cyan
