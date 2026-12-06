$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$releaseDirectory = Join-Path $projectRoot 'artifacts'
New-Item -ItemType Directory -Force -Path $releaseDirectory | Out-Null

if (-not $env:JAVA_HOME -or -not (Test-Path (Join-Path $env:JAVA_HOME 'bin/jpackage.exe'))) {
    throw 'Set JAVA_HOME to JDK 21 before building the release packages.'
}

$compilerCandidates = @(
    (Join-Path $env:LOCALAPPDATA 'Programs/Inno Setup 7/ISCC.exe')
    (Join-Path $env:ProgramFiles 'Inno Setup 7/ISCC.exe')
    (Join-Path ${env:ProgramFiles(x86)} 'Inno Setup 7/ISCC.exe')
    (Get-Command ISCC.exe -CommandType Application -ErrorAction SilentlyContinue | Select-Object -ExpandProperty Source)
)
$compiler = $compilerCandidates | Where-Object { $_ -and (Test-Path -LiteralPath $_) } | Select-Object -First 1
if (-not $compiler) {
    throw 'Install Inno Setup 7, or add its ISCC.exe directory to PATH.'
}
$compilerVersion = [version]'0.0'
$reportedVersion = (& $compiler --version) -join "`n"
if ($LASTEXITCODE -ne 0 -or -not [version]::TryParse($reportedVersion.Trim(), [ref]$compilerVersion) -or
    $compilerVersion.Major -lt 7) {
    throw 'The packaging script requires Inno Setup 7 or later.'
}

$desktopBuild = Get-Content (Join-Path $projectRoot 'desktopApp/build.gradle.kts') -Raw
$version = [regex]::Match($desktopBuild, 'packageVersion\s*=\s*"(\d+\.\d+\.\d+)"').Groups[1].Value
if (-not $version) { throw 'Could not read the Windows package version from desktopApp/build.gradle.kts.' }

Push-Location $projectRoot
try {
    & ./gradlew.bat :desktopApp:createDistributable :desktopApp:packageMsi :androidApp:assembleDebug --max-workers=2 `
        '-Pkotlin.compiler.execution.strategy=in-process'
    if ($LASTEXITCODE -ne 0) { throw "Application build failed ($LASTEXITCODE)." }

    $image = Join-Path $projectRoot 'desktopApp/build/compose/binaries/main/app/phoneconnect'
    if (-not (Test-Path (Join-Path $image 'phoneconnect.exe'))) {
        throw 'The Windows application image is missing its launcher.'
    }

    & $compiler "/DAppVersion=$version" (Join-Path $PSScriptRoot 'phone-connect.iss')
    if ($LASTEXITCODE -ne 0) { throw "Inno Setup compilation failed ($LASTEXITCODE)." }

    $installer = Join-Path $releaseDirectory "Phone-Connect-Setup-$version-x64.exe"
    if (-not (Test-Path -LiteralPath $installer)) { throw 'Inno Setup did not produce the expected installer.' }

    $msi = Join-Path $projectRoot "desktopApp/build/compose/binaries/main/msi/phoneconnect-$version.msi"
    $releaseMsi = Join-Path $releaseDirectory "Phone-Connect-$version-x64.msi"
    Copy-Item -LiteralPath $msi -Destination $releaseMsi
    if ((Get-FileHash -LiteralPath $msi).Hash -ne (Get-FileHash -LiteralPath $releaseMsi).Hash) {
        throw 'The copied Windows MSI failed its integrity check.'
    }

    $apk = Join-Path $projectRoot 'androidApp/build/outputs/apk/debug/androidApp-debug.apk'
    $releaseApk = Join-Path $releaseDirectory 'Phone-Connect.apk'
    Copy-Item -LiteralPath $apk -Destination $releaseApk
    if ((Get-FileHash -LiteralPath $apk).Hash -ne (Get-FileHash -LiteralPath $releaseApk).Hash) {
        throw 'The copied Android APK failed its integrity check.'
    }

    Write-Output "Windows installer: $installer"
    Write-Output "Windows MSI: $releaseMsi"
    Write-Output "Android debug APK: $releaseApk"
} finally {
    Pop-Location
}
