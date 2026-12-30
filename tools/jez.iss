; The installer for Windows, which tools/bundle.sh makes with Inno Setup. It installs jez for one person,
; so that it needs no administrator, and puts the command on that person's path.

[Setup]
AppId={{7D0C3B0E-5B0B-4C7E-9B52-3F1C9A6E2D41}
AppName=jez
AppVersion={#Version}
AppPublisher=jez-lang
AppPublisherURL=https://jez-lang.github.io/jez/
AppSupportURL=https://github.com/jez-lang/jez/issues
DefaultDirName={autopf}\jez
PrivilegesRequired=lowest
MinVersion=10.0.17134
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
DisableProgramGroupPage=yes
ChangesEnvironment=yes
LicenseFile={#Source}\LICENSE
Compression=lzma2/max
SolidCompression=yes
WizardStyle=modern
UninstallDisplayName=jez {#Version}
OutputDir={#Results}
OutputBaseFilename=jez-{#Version}-windows-x64-setup

[InstallDelete]
; Files of an older version would mix with the new ones.
Type: filesandordirs; Name: "{app}\lib"
Type: filesandordirs; Name: "{app}\java"
Type: filesandordirs; Name: "{app}\clang"

[Files]
Source: "{#Source}\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Messages]
FinishedLabelNoIcons=jez is installed. Open a new terminal and try "jez version".

[Code]
const
  Place = 'Environment';

{ Path with a separator at both ends, so that a whole entry can be found in it. }
function Padded(Path: String): String;
begin
  Result := ';' + Lowercase(Path) + ';';
end;

procedure AddToPath(Folder: String);
var
  Path: String;
begin
  if not RegQueryStringValue(HKCU, Place, 'Path', Path) then Path := '';
  if Pos(Padded(Folder), Padded(Path)) > 0 then exit;
  if (Path <> '') and (Path[Length(Path)] <> ';') then Path := Path + ';';
  RegWriteExpandStringValue(HKCU, Place, 'Path', Path + Folder);
end;

procedure RemoveFromPath(Folder: String);
var
  Path: String;
  Start: Integer;
begin
  if not RegQueryStringValue(HKCU, Place, 'Path', Path) then exit;
  Start := Pos(Padded(Folder), Padded(Path));
  if Start = 0 then exit;
  { In the padded text everything is one further, so this is where the entry starts. }
  Delete(Path, Start, Length(Folder) + 1);
  RegWriteExpandStringValue(HKCU, Place, 'Path', Path);
end;

procedure CurStepChanged(Step: TSetupStep);
begin
  if Step = ssPostInstall then AddToPath(ExpandConstant('{app}\bin'));
end;

procedure CurUninstallStepChanged(Step: TUninstallStep);
begin
  if Step = usPostUninstall then RemoveFromPath(ExpandConstant('{app}\bin'));
end;
