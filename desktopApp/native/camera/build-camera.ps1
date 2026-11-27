$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path (Split-Path $PSScriptRoot -Parent) -Parent
$cameraBuild = Join-Path $projectRoot 'build/camera'
$revision = 'd1acde4617782f87a3929d7a7528fa3e524ec56b'
$archiveHash = '62D6052C3A3812CB028827CDBE6767368DBCC14B31D68C043467635EB4D1951E'
$archive = Join-Path $cameraBuild 'softcam.zip'
New-Item -ItemType Directory -Path $cameraBuild -Force | Out-Null
if (!(Test-Path -LiteralPath $archive)) {
    Invoke-WebRequest -Uri "https://codeload.github.com/tshino/softcam/zip/$revision" -OutFile $archive
}
if ((Get-FileHash -LiteralPath $archive -Algorithm SHA256).Hash -ne $archiveHash) { throw 'Softcam source checksum mismatch' }
Expand-Archive -LiteralPath $archive -DestinationPath $cameraBuild -Force
$source = Join-Path $cameraBuild "softcam-$revision"
$filter = Join-Path $source 'src/softcam/softcam.cpp'
$code = Get-Content -LiteralPath $filter -Raw
$code = $code.Replace('0xaef3b972, 0x5fa5, 0x4647, 0x95, 0x71, 0x35, 0x8e, 0xb4, 0x72, 0xbc, 0x9e',
    '0x109bde43, 0x2661, 0x43ac, 0x94, 0xee, 0xb5, 0x69, 0xd7, 0x29, 0x18, 0x42')
$code.Replace('DirectShow Softcam', 'Phone Connect Camera') | Set-Content -LiteralPath $filter -Encoding UTF8
$buffer = Join-Path $source 'src/softcamcore/FrameBuffer.cpp'
(Get-Content -LiteralPath $buffer -Raw).Replace('DirectShow Softcam/', 'Phone Connect Camera/') |
    Set-Content -LiteralPath $buffer -Encoding UTF8
$stream = Join-Path $source 'src/softcamcore/DShowSoftcam.cpp'
# Never retain a recognizable last camera image after the sender stops.
$streamCode = (Get-Content -LiteralPath $stream -Raw).Replace('pData[i] /= 4;', 'pData[i] = 0;')
# Expose a stable format even when the phone has not started streaming yet.
$streamCode = $streamCode.Replace('m_valid(m_frame_buffer ? true : false)', 'm_valid(true)').
    Replace('m_width(m_frame_buffer.width())', 'm_width(640)').
    Replace('m_height(m_frame_buffer.height())', 'm_height(480)').
    Replace('m_framerate(m_frame_buffer.framerate())', 'm_framerate(60.0f)').
    Replace('std::memcpy(pData, m_screenshot.get(), size);', 'ZeroMemory(pData, size);')
$streamCode |
    Set-Content -LiteralPath $stream -Encoding UTF8
Get-ChildItem -LiteralPath (Join-Path $source 'src') -Filter '*.vcxproj' -Recurse | ForEach-Object {
    [xml]$project = Get-Content -LiteralPath $_.FullName
    $ns = New-Object System.Xml.XmlNamespaceManager($project.NameTable)
    $ns.AddNamespace('m', 'http://schemas.microsoft.com/developer/msbuild/2003')
    foreach ($event in @($project.SelectNodes('//m:PostBuildEvent', $ns))) { [void]$event.ParentNode.RemoveChild($event) }
    foreach ($compile in $project.SelectNodes('//m:ItemDefinitionGroup/m:ClCompile', $ns)) {
        $runtime = $compile.SelectSingleNode('m:RuntimeLibrary', $ns)
        if ($null -eq $runtime) { $runtime = $project.CreateElement('RuntimeLibrary', $ns.LookupNamespace('m')); [void]$compile.AppendChild($runtime) }
        $runtime.InnerText = 'MultiThreaded'
    }
    foreach ($deps in $project.SelectNodes('//m:AdditionalDependencies', $ns)) {
        $deps.InnerText = $deps.InnerText.Replace('msvcrt.lib;', '').Replace('msvcrtd.lib;', '')
    }
    $project.Save($_.FullName)
}
$vswhere = Join-Path ${env:ProgramFiles(x86)} 'Microsoft Visual Studio/Installer/vswhere.exe'
$msbuild = & $vswhere -latest -requires Microsoft.VisualStudio.Component.VC.Tools.x86.x64 -find 'MSBuild\**\Bin\MSBuild.exe' | Select-Object -First 1
if (!$msbuild) { throw 'Install Visual Studio 2022 Desktop development with C++ and the Windows SDK to build Webcam.' }
$resources = Join-Path $projectRoot 'src/main/resources/camera'
New-Item -ItemType Directory -Path $resources -Force | Out-Null
foreach ($arch in @('x64', 'Win32')) {
    & $msbuild (Join-Path $source 'src/softcam/softcam.vcxproj') /nologo /v:minimal /m:2 /p:Configuration=Release "/p:Platform=$arch"
    if ($LASTEXITCODE -ne 0) { throw "Camera build failed for $arch" }
    $dll = Join-Path $source "src/softcam/$arch/Release/softcam.dll"
    Copy-Item -LiteralPath $dll -Destination (Join-Path $resources "camera-$arch.dll") -Force
}
Copy-Item -LiteralPath (Join-Path $source 'LICENSE') -Destination (Join-Path $resources 'SOFTCAM-LICENSE.txt') -Force
Copy-Item -LiteralPath (Join-Path $PSScriptRoot 'MICROSOFT-LICENSE.txt') -Destination $resources -Force
Write-Output 'Built Phone Connect Camera for 64-bit and 32-bit meeting apps.'
