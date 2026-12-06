#ifndef AppVersion
  #error AppVersion must be supplied by build-release.ps1
#endif

#define AppName "Phone Connect"
#define AppExeName "phoneconnect.exe"
#define AppImage "..\desktopApp\build\compose\binaries\main\app\phoneconnect"
#define AppIcon "..\desktopApp\src\main\resources\icons\phone-connect.ico"
#define AppLogo "..\desktopApp\src\main\resources\icons\phone-connect.png"
#define CleanupNotice "You can remove remaining data manually. Paste these paths into File Explorer:%n%nApp data (resets settings and pairings):%n%%LOCALAPPDATA%%\PhoneConnect%n%nCamera cache only (close camera apps first):%n%%LOCALAPPDATA%%\PhoneConnect\camera%n%nReceived files (keep any files you need):%n%%USERPROFILE%%\Downloads\Phone Connect%n%nViGEmBus: Settings > Apps > Installed apps > Nefarius Virtual Gamepad Emulation Bus Driver > Uninstall.%nOnly remove ViGEmBus if no other controller apps need it."

[Setup]
AppId=application.phoneconnect
AppName={#AppName}
AppVersion={#AppVersion}
AppPublisher={#AppName}
DefaultDirName={localappdata}\Programs\{#AppName}
DefaultGroupName={#AppName}
PrivilegesRequired=lowest
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
MinVersion=10.0
DisableWelcomePage=no
DisableDirPage=no
DisableProgramGroupPage=yes
WizardStyle=modern dynamic windows11
WizardSmallImageFile={#AppLogo}
SetupIconFile={#AppIcon}
UninstallDisplayIcon={app}\{#AppExeName}
UninstallDisplayName={#AppName}
LicenseFile=..\LICENSE
OutputDir=..\artifacts
OutputBaseFilename=Phone-Connect-Setup-{#AppVersion}-x64
Compression=lzma2
SolidCompression=yes

[Messages]
WelcomeLabel1=Welcome to Phone Connect
WelcomeLabel2=Connect your Android phone and Windows PC over your local network.%n%nShare files and clipboard text, mirror your screen, and use your phone as a webcam or controller.%n%nSetup will install Phone Connect for your Windows account.
UninstalledAll=%1 was successfully removed.%n%n{#CleanupNotice}
UninstalledMost=%1 uninstall complete. Some application files could not be removed.%n%n{#CleanupNotice}
UninstalledAndNeedsRestart=Restart Windows to finish removing %1.%n%n{#CleanupNotice}%n%nWould you like to restart now?

[Tasks]
Name: "desktopicon"; Description: "Create a &desktop shortcut"; Flags: unchecked

[Files]
Source: "{#AppImage}\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
Name: "{autoprograms}\{#AppName}"; Filename: "{app}\{#AppExeName}"; WorkingDir: "{app}"
Name: "{autodesktop}\{#AppName}"; Filename: "{app}\{#AppExeName}"; WorkingDir: "{app}"; Tasks: desktopicon

[Run]
Filename: "{app}\{#AppExeName}"; Description: "Launch {#AppName}"; Flags: nowait postinstall skipifsilent

[Code]
procedure BrowseInstallDirectory(Sender: TObject);
var
  Directory: String;
begin
  Directory := WizardForm.DirEdit.Text;
  if BrowseForFolder(SetupMessage(msgBrowseDialogTitle), Directory, False) then begin
    Directory := RemoveBackslashUnlessRoot(Directory);
    if not SameText(ExtractFileName(Directory), '{#AppName}') then
      Directory := AddBackslash(Directory) + '{#AppName}';
    WizardForm.DirEdit.Text := Directory;
  end;
end;

procedure InitializeWizard;
begin
  WizardForm.DirBrowseButton.OnClick := @BrowseInstallDirectory;
end;
