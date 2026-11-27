param(
    [Parameter(Mandatory)]
    [string]$ViGEmClientSource
)

$ErrorActionPreference = 'Stop'
$repo = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '../../../..')).ProviderPath
$output = Join-Path $repo 'desktopApp/build/vigem-gamepad-check'
$sdk = (Resolve-Path -LiteralPath $ViGEmClientSource).ProviderPath
$nativeSource = Join-Path $sdk 'src/ViGEmClient.cpp'
$headers = Join-Path $sdk 'include'
$license = Join-Path $sdk 'LICENSE'
$checker = Join-Path $PSScriptRoot 'ViGEmGamepadCheck.cpp'
$vswhere = Join-Path ([Environment]::GetEnvironmentVariable('ProgramFiles(x86)')) 'Microsoft Visual Studio/Installer/vswhere.exe'
$studio = & $vswhere -latest -products '*' -requires Microsoft.VisualStudio.Component.VC.Tools.x86.x64 -property installationPath
if (!$studio) { throw 'Visual Studio C++ desktop tools and Windows SDK 10.0.26100 are required.' }
$environment = Join-Path $studio 'Common7/Tools/VsDevCmd.bat'
$null = New-Item -Path $output -ItemType Directory -Force

Push-Location -LiteralPath $output
try {
    & cmd.exe /d /c "call ""$environment"" -arch=x64 -winsdk=10.0.26100.0 -no_logo >nul && cl.exe /nologo /c /std:c++17 /EHsc /MT /O2 /I""$headers"" ""$nativeSource"" /FoViGEmClient.obj"
    if ($LASTEXITCODE -ne 0) { throw 'ViGEmClient compilation failed.' }
    & cmd.exe /d /c "call ""$environment"" -arch=x64 -winsdk=10.0.26100.0 -no_logo >nul && cl.exe /nologo /std:c++17 /EHsc /W4 /WX /MT /O2 /I""$headers"" ""$checker"" ViGEmClient.obj /link /out:ViGEmGamepadCheck.exe setupapi.lib gameinput.lib xinput.lib user32.lib"
    if ($LASTEXITCODE -ne 0) { throw 'ViGEmBus checker compilation failed.' }
    Copy-Item -LiteralPath $license -Destination 'ViGEmClient-LICENSE.txt'
    & '.\ViGEmGamepadCheck.exe' --self-test
    if ($LASTEXITCODE -ne 0) { throw 'Xbox mapping self-test failed.' }
} finally {
    Pop-Location
}
