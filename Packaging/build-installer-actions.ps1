param(
    [Parameter(Mandatory)]
    [string]$OutputDirectory
)

$ErrorActionPreference = 'Stop'
New-Item -ItemType Directory -Force -Path $OutputDirectory | Out-Null
$OutputDirectory = (Resolve-Path -LiteralPath $OutputDirectory).ProviderPath
$vswhere = Join-Path ${env:ProgramFiles(x86)} 'Microsoft Visual Studio/Installer/vswhere.exe'
$studio = & $vswhere -latest -products '*' -requires Microsoft.VisualStudio.Component.VC.Tools.x86.x64 -property installationPath
if (-not $studio) { throw 'Install the Visual Studio C++ desktop tools and Windows SDK to build the Windows installers.' }
$environment = Join-Path $studio 'Common7/Tools/VsDevCmd.bat'
$native = Join-Path $PSScriptRoot 'installer-actions.cpp'
$tests = Join-Path $PSScriptRoot 'installer-actions-test.cpp'

Push-Location -LiteralPath $OutputDirectory
try {
    & cmd.exe /d /c "call ""$environment"" -arch=x64 -no_logo >nul && cl.exe /nologo /LD /std:c++17 /EHsc /MT /O2 /W4 ""$native"" /link /out:PhoneConnectInstaller.dll msi.lib shell32.lib ole32.lib uuid.lib user32.lib"
    if ($LASTEXITCODE -ne 0) { throw 'Windows installer actions build failed.' }
    & cmd.exe /d /c "call ""$environment"" -arch=x64 -no_logo >nul && cl.exe /nologo /std:c++17 /EHsc /MT /W4 ""$tests"" /link /out:installer-actions-test.exe msi.lib shell32.lib ole32.lib uuid.lib user32.lib"
    if ($LASTEXITCODE -ne 0) { throw 'Windows installer checks could not compile.' }
    & ./installer-actions-test.exe
    if ($LASTEXITCODE -ne 0) { throw 'Windows installer checks failed.' }
} finally {
    Pop-Location
}
