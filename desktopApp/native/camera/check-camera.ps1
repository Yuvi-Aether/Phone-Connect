param([switch]$Live)
$ErrorActionPreference = 'Stop'
$vswhere = Join-Path ${env:ProgramFiles(x86)} 'Microsoft Visual Studio/Installer/vswhere.exe'
$msbuild = & $vswhere -latest -requires Microsoft.VisualStudio.Component.VC.Tools.x86.x64 -find 'MSBuild\**\Bin\MSBuild.exe' | Select-Object -First 1
if (!$msbuild) { throw 'Visual Studio C++ build tools are required for this capture check.' }
foreach ($arch in @('x64', 'Win32')) {
    & $msbuild (Join-Path $PSScriptRoot 'CameraCheck.vcxproj') /nologo /v:minimal /p:Configuration=Release "/p:Platform=$arch"
    if ($LASTEXITCODE -ne 0) { throw "Capture check build failed for $arch" }
    $classes = if ($arch -eq 'x64') { 'Software\Classes' } else { 'Software\Classes\WOW6432Node' }
    $key = [Microsoft.Win32.Registry]::CurrentUser.OpenSubKey("$classes\CLSID\{109BDE43-2661-43AC-94EE-B569D7291842}\InprocServer32")
    if (!$key) { throw 'Use Webcam > Install camera in the Windows app before running the capture check.' }
    try { $dll = $key.GetValue('') } finally { $key.Dispose() }
    $checkInput = if ($Live) { '--live' } else { $dll }
    & (Join-Path $PSScriptRoot "../../build/camera-check/$arch/CameraCheck.exe") $checkInput
    if ($LASTEXITCODE -ne 0) { throw "Camera capture check failed for $arch" }
}
