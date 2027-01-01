; VYRAN installer (Inno Setup 6+). Built by package-release.sh into website/VYRAN-Setup.exe.
; Installs for the current user only (no admin prompt) into %LOCALAPPDATA%\Programs\VYRAN, so VYRAN's
; self-updater can replace its own files later. Settings and game files stay in %APPDATA%\VYRAN.
#ifndef AppVersion
  #define AppVersion "0.0.0"
#endif

[Setup]
AppId={{6B0E5C1A-8F3D-4E57-9A2B-56C1D0A7F3E9}
AppName=VYRANS
AppVersion={#AppVersion}
AppVerName=VYRANS {#AppVersion}
AppPublisher=VYRANS
AppPublisherURL=https://izyrn.github.io/V-client/
DefaultDirName={autopf}\VYRAN
DisableDirPage=yes
DisableProgramGroupPage=yes
PrivilegesRequired=lowest
OutputDir=..\website
OutputBaseFilename=VYRAN-Setup
SetupIconFile=vyran.ico
UninstallDisplayIcon={app}\VYRAN.exe
UninstallDisplayName=VYRANS
Compression=lzma2/ultra64
SolidCompression=yes
WizardStyle=modern
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
CloseApplications=yes
RestartApplications=no

[Tasks]
Name: "desktopicon"; Description: "Create a desktop shortcut"; GroupDescription: "Shortcuts:"

[Files]
Source: "..\target\dist\VYRAN\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[InstallDelete]
; Shortcuts from before the launcher was renamed to VYRANS.
Type: files; Name: "{autoprograms}\VYRAN.lnk"
Type: files; Name: "{autodesktop}\VYRAN.lnk"

[Icons]
Name: "{autoprograms}\VYRANS"; Filename: "{app}\VYRAN.exe"
Name: "{autodesktop}\VYRANS"; Filename: "{app}\VYRAN.exe"; Tasks: desktopicon

[Run]
Filename: "{app}\VYRAN.exe"; Description: "Start VYRANS"; Flags: nowait postinstall skipifsilent

[UninstallDelete]
; Leftovers from self-updates (the updater swaps app\ and runtime\ in place).
Type: filesandordirs; Name: "{app}\app"
Type: filesandordirs; Name: "{app}\runtime"
Type: filesandordirs; Name: "{app}\app.old"
Type: filesandordirs; Name: "{app}\runtime.old"
Type: files; Name: "{app}\VYRAN.exe.old"
