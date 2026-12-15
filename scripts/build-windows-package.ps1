param(
    [ValidatePattern('^$|^\d+\.\d+\.\d+$')]
    [string]$Version = "",
    [string]$FfmpegBinDir = "",
    [string]$OutputDir = "dist",
    [switch]$SkipTests,
    [switch]$SkipMsi
)

$ErrorActionPreference = "Stop"
$RepoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
Set-Location $RepoRoot

if ($OutputDir -match '(^|[\\/])\.\.([\\/]|$)') {
    throw "Refusing unsafe relative traversal in -OutputDir: $OutputDir"
}
$ResolvedOutDir = if ([System.IO.Path]::IsPathRooted($OutputDir)) {
    [System.IO.Path]::GetFullPath($OutputDir)
} else {
    [System.IO.Path]::GetFullPath((Join-Path $RepoRoot $OutputDir))
}

[xml]$pom = Get-Content (Join-Path $RepoRoot "pom.xml")
$PomVersion = $pom.project.version
if (-not $Version) {
    $Version = $PomVersion
}
if ($Version -notmatch '^\d+\.\d+\.\d+$') {
    throw "Version must match semantic pattern X.Y.Z, got: $Version"
}
Write-Host "=== Packaging MassVideoCutter v$Version ===" -ForegroundColor Cyan

# 1. Locate JDK 23 (jlink + jpackage)
if (-not $env:JAVA_HOME -or -not (Test-Path (Join-Path $env:JAVA_HOME "bin\jpackage.exe"))) {
    $JavaCmd = Get-Command java.exe -ErrorAction SilentlyContinue
    if ($JavaCmd) {
        $CandidateHome = Split-Path (Split-Path $JavaCmd.Source -Parent) -Parent
        if (Test-Path (Join-Path $CandidateHome "bin\jpackage.exe")) {
            $env:JAVA_HOME = $CandidateHome
        }
    }
}
if (-not $env:JAVA_HOME -or -not (Test-Path (Join-Path $env:JAVA_HOME "bin\jpackage.exe"))) {
    $JdksDir = Join-Path $env:USERPROFILE ".jdks"
    if (Test-Path $JdksDir) {
        $DetectedJdk = Get-ChildItem -Path $JdksDir -Directory -Filter "jdk-23*" | Select-Object -First 1
        if ($DetectedJdk -and (Test-Path (Join-Path $DetectedJdk.FullName "bin\jpackage.exe"))) {
            $env:JAVA_HOME = $DetectedJdk.FullName
        }
    }
}
if (-not $env:JAVA_HOME -or -not (Test-Path (Join-Path $env:JAVA_HOME "bin\jpackage.exe"))) {
    throw "JDK 23 with jpackage.exe not found. Set JAVA_HOME to JDK 23+."
}
$JlinkExe = Join-Path $env:JAVA_HOME "bin\jlink.exe"
$JpackageExe = Join-Path $env:JAVA_HOME "bin\jpackage.exe"
if (-not (Test-Path $JlinkExe)) { throw "Missing jlink.exe at $JlinkExe" }

# 2. Locate ffmpeg.exe + ffprobe.exe
if (-not $FfmpegBinDir) {
    $CmdFfmpeg = Get-Command ffmpeg.exe -ErrorAction SilentlyContinue
    if ($CmdFfmpeg) {
        $FfmpegBinDir = Split-Path $CmdFfmpeg.Source -Parent
    }
}
if (-not $FfmpegBinDir -or -not (Test-Path (Join-Path $FfmpegBinDir "ffmpeg.exe")) -or -not (Test-Path (Join-Path $FfmpegBinDir "ffprobe.exe"))) {
    throw "ffmpeg.exe and ffprobe.exe not found on PATH. Pass -FfmpegBinDir <path>."
}
Write-Host "Using JDK: $env:JAVA_HOME"
Write-Host "Using FFmpeg bin: $FfmpegBinDir"

# 3. Maven build & dependency staging
$MvnCmd = Join-Path $RepoRoot "mvnw.cmd"
$MvnArgs = @("clean", "package")
if ($SkipTests) {
    $MvnArgs += "-DskipTests"
}
& $MvnCmd @MvnArgs
if ($LASTEXITCODE -ne 0) { throw "Maven package failed with exit code $LASTEXITCODE" }

$StagingInput = Join-Path $RepoRoot "target\jpackage-input"
if (Test-Path $StagingInput) { Remove-Item -Recurse -Force $StagingInput }
New-Item -ItemType Directory -Path $StagingInput -Force | Out-Null

& $MvnCmd -q "dependency:copy-dependencies" "-DincludeScope=runtime" "-DoutputDirectory=$StagingInput"
if ($LASTEXITCODE -ne 0) { throw "Maven dependency staging failed with exit code $LASTEXITCODE" }

$MainJarName = "MassVideoCutter-$PomVersion.jar"
$BuiltJar = Join-Path $RepoRoot "target\$MainJarName"
if (-not (Test-Path $BuiltJar)) {
    throw "Expected main JAR not found at $BuiltJar"
}
Copy-Item $BuiltJar -Destination $StagingInput -Force

# 4. Build slim custom runtime image via jlink
$JlinkRuntime = Join-Path $RepoRoot "target\jlink-runtime"
if (Test-Path $JlinkRuntime) { Remove-Item -Recurse -Force $JlinkRuntime }
$Modules = "java.base,java.desktop,java.logging,java.naming,java.net.http,java.scripting,java.sql,java.xml,jdk.crypto.ec,jdk.httpserver,jdk.jfr,jdk.localedata,jdk.unsupported"
& $JlinkExe `
    --add-modules $Modules `
    --strip-debug `
    --no-man-pages `
    --no-header-files `
    --compress=zip-6 `
    --output $JlinkRuntime
if ($LASTEXITCODE -ne 0) { throw "jlink failed with exit code $LASTEXITCODE" }

# 5. Build self-contained app-image via jpackage (dual launcher: MassVideoCutter.exe + mvc.exe)
$JpackageOut = Join-Path $RepoRoot "target\jpackage-out"
if (Test-Path $JpackageOut) { Remove-Item -Recurse -Force $JpackageOut }
New-Item -ItemType Directory -Path $JpackageOut -Force | Out-Null

$IconPath = Join-Path $RepoRoot "packaging\app-icon.ico"
$LauncherProps = Join-Path $RepoRoot "packaging\mvc-launcher.properties"

$JpkgArgs = @(
    "--type", "app-image",
    "--name", "MassVideoCutter",
    "--app-version", $Version,
    "--vendor", "Taylan Ozgur Ozdemir",
    "--description", "Lossless batch anime & video OP/ED trimmer with TrimDB",
    "--input", $StagingInput,
    "--main-jar", $MainJarName,
    "--main-class", "io.github.taylan1477.massvideocutter.Launcher",
    "--runtime-image", $JlinkRuntime,
    "--add-launcher", "mvc=$LauncherProps",
    "--dest", $JpackageOut
)
if (Test-Path $IconPath) {
    $JpkgArgs += @("--icon", $IconPath)
}

& $JpackageExe @JpkgArgs
if ($LASTEXITCODE -ne 0) { throw "jpackage app-image failed with exit code $LASTEXITCODE" }

$AppImageDir = Join-Path $JpackageOut "MassVideoCutter"
$BundledBinDir = Join-Path $AppImageDir "app\bin"
New-Item -ItemType Directory -Path $BundledBinDir -Force | Out-Null
Copy-Item (Join-Path $FfmpegBinDir "ffmpeg.exe") -Destination $BundledBinDir -Force
Copy-Item (Join-Path $FfmpegBinDir "ffprobe.exe") -Destination $BundledBinDir -Force

$PathHelper = Join-Path $RepoRoot "packaging\add-to-path.ps1"
if (Test-Path $PathHelper) {
    Copy-Item $PathHelper -Destination $AppImageDir -Force
}

# 6. Prepare output directory & Portable ZIP
New-Item -ItemType Directory -Path $ResolvedOutDir -Force | Out-Null
$CreatedArtifacts = @()

$ZipPath = Join-Path $ResolvedOutDir "MassVideoCutter-v$Version-windows-portable.zip"
if (Test-Path $ZipPath) { Remove-Item -Force $ZipPath }
Compress-Archive -Path "$AppImageDir\*" -DestinationPath $ZipPath -CompressionLevel Optimal
Write-Host "Created Portable ZIP: $ZipPath" -ForegroundColor Green
$CreatedArtifacts += (Get-Item $ZipPath)

# 7. Build MSI installer when WiX Toolset is available
$HasWix = (Get-Command wix.exe -ErrorAction SilentlyContinue) -or
          ((Get-Command candle.exe -ErrorAction SilentlyContinue) -and (Get-Command light.exe -ErrorAction SilentlyContinue))
if (-not $SkipMsi -and $HasWix) {
    $MsiTempDir = Join-Path $RepoRoot "target\jpackage-msi"
    if (Test-Path $MsiTempDir) { Remove-Item -Recurse -Force $MsiTempDir }
    New-Item -ItemType Directory -Path $MsiTempDir -Force | Out-Null

    & $JpackageExe `
        --type msi `
        --app-image $AppImageDir `
        --name "MassVideoCutter" `
        --app-version $Version `
        --vendor "Taylan Ozgur Ozdemir" `
        --description "Lossless batch anime & video OP/ED trimmer with TrimDB" `
        --win-dir-chooser `
        --win-menu `
        --win-shortcut `
        --win-per-user-install `
        --dest $MsiTempDir
    if ($LASTEXITCODE -ne 0) { throw "jpackage MSI failed with exit code $LASTEXITCODE" }

    $GeneratedMsi = Get-ChildItem -Path $MsiTempDir -Filter "*.msi" | Select-Object -First 1
    if ($GeneratedMsi) {
        $TargetMsi = Join-Path $ResolvedOutDir "MassVideoCutter-v$Version-windows-x64.msi"
        Move-Item -Path $GeneratedMsi.FullName -Destination $TargetMsi -Force
        Write-Host "Created MSI Installer: $TargetMsi" -ForegroundColor Green
        $CreatedArtifacts += (Get-Item $TargetMsi)
    }
} elseif (-not $SkipMsi) {
    Write-Warning "WiX Toolset (wix.exe or candle.exe+light.exe) not found on PATH; skipping .msi generation (portable ZIP created)."
}

# 8. Generate BOM-less UTF-8 SHA256SUMS.txt covering only newly produced artifacts
$SumLines = @()
foreach ($file in ($CreatedArtifacts | Sort-Object Name)) {
    $hash = (Get-FileHash -Path $file.FullName -Algorithm SHA256).Hash.ToLowerInvariant()
    $SumLines += "$hash  $($file.Name)"
}
$SumFile = Join-Path $ResolvedOutDir "SHA256SUMS.txt"
[System.IO.File]::WriteAllLines($SumFile, $SumLines, (New-Object System.Text.UTF8Encoding $false))
Write-Host "Wrote checksums: $SumFile" -ForegroundColor Green
Get-Content $SumFile
