[Setup]
AppId={{B7C1A0E2-5E1F-4C57-9C0B-5E717CAFE001}
AppName=SEYİR CAFE
AppVersion={#Surum}
AppPublisher=SEYİR CAFE
DefaultDirName={localappdata}\Programs\SeyirCafe
DisableProgramGroupPage=yes
DisableDirPage=yes
PrivilegesRequired=lowest
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
OutputDir=..
OutputBaseFilename=SeyirCafe-Kurulum
SetupIconFile=seyir.ico
UninstallDisplayIcon={app}\SeyirCafe.exe
Compression=lzma2
SolidCompression=yes
CloseApplications=yes

[Languages]
Name: "tr"; MessagesFile: "compiler:Languages\Turkish.isl"

[Files]
Source: "out\*"; DestDir: "{app}"; Excludes: "*.pdb,*.xml"; Flags: recursesubdirs ignoreversion

[Icons]
Name: "{autodesktop}\SEYİR CAFE"; Filename: "{app}\SeyirCafe.exe"
Name: "{autoprograms}\SEYİR CAFE"; Filename: "{app}\SeyirCafe.exe"

[Run]
Filename: "{app}\SeyirCafe.exe"; Description: "SEYİR CAFE programını aç"; Flags: nowait postinstall skipifsilent
