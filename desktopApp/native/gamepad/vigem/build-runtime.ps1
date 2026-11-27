param(
    [Parameter(Mandatory)]
    [string]$BuildDir
)

$ErrorActionPreference = 'Stop'
$revision = 'b66d02d57e32cc8595369c53418b843e958649b4'
$sha256 = 'F1D34DE29007E0FB17A15F1656C8B84C500BF33AEE4E30D8317DF1368E76E36C'
$archive = Join-Path $BuildDir 'ViGEmClient.zip'
$sdk = Join-Path $BuildDir "ViGEmClient-$revision"
$output = Join-Path $BuildDir 'resources/gamepad/x64'
$null = New-Item -Path $output -ItemType Directory -Force
if (!(Test-Path -LiteralPath $archive)) {
    Invoke-WebRequest -Uri "https://codeload.github.com/nefarius/ViGEmClient/zip/$revision" -OutFile $archive -TimeoutSec 60
}
if ((Get-FileHash -LiteralPath $archive).Hash -ne $sha256) {
    throw 'The ViGEmClient source archive did not match its pinned SHA-256.'
}
[IO.Compression.ZipFile]::ExtractToDirectory($archive, $BuildDir, $true)

$driverName = 'ViGEmBus_1.22.0_x64_x86_arm64.exe'
$driverHash = '89220A7865076B342892F98865F3499FB7C4CFD673159E89D352C360FD014C6A'
$driver = Join-Path $BuildDir $driverName
if (!(Test-Path -LiteralPath $driver) -or (Get-FileHash -LiteralPath $driver).Hash -ne $driverHash) {
    $download = "$driver.download"
    Invoke-WebRequest -Uri "https://github.com/nefarius/ViGEmBus/releases/download/v1.22.0/$driverName" -OutFile $download -TimeoutSec 60
    if ((Get-FileHash -LiteralPath $download).Hash -ne $driverHash) {
        throw 'The ViGEmBus package did not match its pinned SHA-256.'
    }
    Move-Item -LiteralPath $download -Destination $driver -Force
}
$driverLicense = Join-Path $BuildDir 'ViGEmBus-LICENSE.txt'
if (!(Test-Path -LiteralPath $driverLicense)) {
    Invoke-WebRequest -Uri 'https://raw.githubusercontent.com/nefarius/ViGEmBus/v1.22.0/LICENSE' -OutFile $driverLicense -TimeoutSec 30
}

$vswhere = Join-Path ([Environment]::GetEnvironmentVariable('ProgramFiles(x86)')) 'Microsoft Visual Studio/Installer/vswhere.exe'
$studio = & $vswhere -latest -products '*' -requires Microsoft.VisualStudio.Component.VC.Tools.x86.x64 -property installationPath
if (!$studio) { throw 'Install the Visual Studio C++ desktop tools and Windows SDK 10.0.26100 to build Windows GameMode.' }
$environment = Join-Path $studio 'Common7/Tools/VsDevCmd.bat'
$native = Join-Path $PSScriptRoot 'PhoneConnectGamepad.cpp'

Push-Location -LiteralPath $BuildDir
try {
    & cmd.exe /d /c "call ""$environment"" -arch=x64 -winsdk=10.0.26100.0 -no_logo >nul && cl.exe /nologo /LD /std:c++17 /EHsc /MT /O2 /I""$sdk/include"" ""$sdk/src/ViGEmClient.cpp"" ""$native"" /link /out:""$output/PhoneConnectGamepad.dll"" /implib:PhoneConnectGamepad.lib setupapi.lib"
    if ($LASTEXITCODE -ne 0) { throw 'Windows GameMode native build failed.' }
    Copy-Item -LiteralPath (Join-Path $sdk 'LICENSE') -Destination (Join-Path $output 'ViGEmClient-LICENSE.txt')
    Copy-Item -LiteralPath $driver,$driverLicense -Destination $output
} finally {
    Pop-Location
}
