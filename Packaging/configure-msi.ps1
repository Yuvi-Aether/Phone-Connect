param(
    [Parameter(Mandatory)]
    [string]$MsiDirectory,
    [Parameter(Mandatory)]
    [string]$ActionsDll
)

$ErrorActionPreference = 'Stop'
$packages = @(Get-ChildItem -LiteralPath $MsiDirectory -Filter '*.msi')
if ($packages.Count -ne 1) { throw 'Expected exactly one desktop MSI to configure.' }
$installer = New-Object -ComObject WindowsInstaller.Installer
$database = $installer.OpenDatabase($packages[0].FullName, 1)

function Invoke-MsiSql([string]$Query) {
    $view = $database.OpenView($Query)
    try { [void]$view.Execute() } catch { throw "MSI query failed: $Query ($($_.Exception.Message))" } finally { [void]$view.Close(); [void][Runtime.InteropServices.Marshal]::FinalReleaseComObject($view) }
}

function Get-MsiSequence([string]$Action) {
    $view = $database.OpenView("SELECT ``Sequence`` FROM ``InstallExecuteSequence`` WHERE ``Action`` = '$Action'")
    try {
        [void]$view.Execute()
        $record = $view.Fetch()
        if (-not $record) { throw "MSI action $Action was not found." }
        return $record.IntegerData(1)
    } finally { [void]$view.Close(); [void][Runtime.InteropServices.Marshal]::FinalReleaseComObject($view) }
}

try {
    Invoke-MsiSql 'DELETE FROM `Binary` WHERE `Name` = ''PhoneConnectInstaller'''
    $view = $database.OpenView('INSERT INTO `Binary` (`Name`, `Data`) VALUES (''PhoneConnectInstaller'', ?)')
    try {
        $record = $installer.CreateRecord(1)
        [void]$record.SetStream(1, (Resolve-Path -LiteralPath $ActionsDll).ProviderPath)
        [void]$view.Execute($record)
    } finally { [void]$view.Close(); [void][Runtime.InteropServices.Marshal]::FinalReleaseComObject($view) }
    foreach ($action in @('BrowseMsiFolder', 'ShowUninstallGuidance', 'ConfirmMsiUninstall', 'CleanupMsi')) {
        Invoke-MsiSql "DELETE FROM ``CustomAction`` WHERE ``Action`` = '$action'"
        Invoke-MsiSql "DELETE FROM ``InstallExecuteSequence`` WHERE ``Action`` = '$action'"
    }
    foreach ($action in @('BrowseMsiFolder', 'ShowUninstallGuidance')) {
        Invoke-MsiSql "INSERT INTO ``CustomAction`` (``Action``, ``Type``, ``Source``, ``Target``) VALUES ('$action', 1, 'PhoneConnectInstaller', '$action')"
    }
    $view = $database.OpenView('SELECT `Control` FROM `Control` WHERE `Dialog_` = ''InstallDirDlg'' AND `Control` = ''ChangeFolder''')
    try {
        [void]$view.Execute()
        if (-not $view.Fetch()) { throw 'The MSI destination Browse button was not found. Enable windows.dirChooser.' }
    } finally { [void]$view.Close(); [void][Runtime.InteropServices.Marshal]::FinalReleaseComObject($view) }
    Invoke-MsiSql 'DELETE FROM `ControlEvent` WHERE `Dialog_` = ''InstallDirDlg'' AND `Control_` = ''ChangeFolder'''
    $events = @(
        @('DoAction', 'BrowseMsiFolder', '1', 1),
        @('[INSTALLDIR]', '[PC_SELECTED_INSTALLDIR]', 'PC_SELECTED_INSTALLDIR', 2),
        @('SetTargetPath', 'INSTALLDIR', 'PC_SELECTED_INSTALLDIR', 3)
    )
    foreach ($browseEvent in $events) {
        $view = $database.OpenView('INSERT INTO `ControlEvent` (`Dialog_`, `Control_`, `Event`, `Argument`, `Condition`, `Ordering`) VALUES (''InstallDirDlg'', ''ChangeFolder'', ?, ?, ?, ?)')
        try {
            $record = $installer.CreateRecord(4)
            $record.StringData(1) = $browseEvent[0]
            $record.StringData(2) = $browseEvent[1]
            $record.StringData(3) = $browseEvent[2]
            $record.IntegerData(4) = $browseEvent[3]
            [void]$view.Execute($record)
        } finally { [void]$view.Close(); [void][Runtime.InteropServices.Marshal]::FinalReleaseComObject($view) }
    }
    $guidanceSequence = (Get-MsiSequence 'InstallFinalize') + 1
    $uninstallCondition = 'REMOVE="ALL" AND NOT UPGRADINGPRODUCTCODE AND UILevel >= 3'
    Invoke-MsiSql "INSERT INTO ``InstallExecuteSequence`` (``Action``, ``Condition``, ``Sequence``) VALUES ('ShowUninstallGuidance', '$uninstallCondition', $guidanceSequence)"
    [void]$database.Commit()
    Write-Output "Configured modern folder selection and manual cleanup guidance: $($packages[0].Name)"
} finally {
    [void][Runtime.InteropServices.Marshal]::FinalReleaseComObject($database)
    [void][Runtime.InteropServices.Marshal]::FinalReleaseComObject($installer)
}

$checks = Join-Path (Split-Path -Parent $ActionsDll) 'installer-actions-test.exe'
& $checks $packages[0].FullName
if ($LASTEXITCODE -ne 0) { throw 'MSI path selection regression checks failed.' }
