[Setup]
AppId=io.kanzei.orbit
AppName=Orbit
AppVersion=0.1.7
AppPublisher=Kanzei
UninstallDisplayIcon={app}\Orbit.exe
DefaultDirName={autopf}\Orbit
DisableDirPage=yes
DisableProgramGroupPage=yes
UsePreviousAppDir=no
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
MinVersion=10.0.19041
PrivilegesRequired=admin
WizardStyle=modern
SetupIconFile=orbit.ico
OutputDir=..\dist
OutputBaseFilename=Orbit-Windows-Setup
Compression=lzma2/fast
SolidCompression=yes
ChangesEnvironment=no
; PrepareToInstall stops the service before Restart Manager checks the UI.
CloseApplications=yes
CloseApplicationsFilter=Orbit.exe
RestartApplications=no

[Files]
Source: "..\.build\win\Orbit.exe"; DestDir: "{app}"; Flags: ignoreversion
Source: "..\LICENSE"; DestDir: "{app}\Notices"; DestName: "Orbit-GPL-3.0.txt"; Flags: ignoreversion
Source: "..\notices\Windows-*"; DestDir: "{app}\Notices"; Flags: ignoreversion
Source: "..\notices\dotnet-*"; DestDir: "{app}\Notices"; Flags: ignoreversion
Source: "..\notices\QRCoder-MIT.txt"; DestDir: "{app}\Notices"; Flags: ignoreversion
Source: "..\notices\Wintun.txt"; DestDir: "{app}\Notices"; Flags: ignoreversion
Source: "..\notices\EasyTier-LGPL3.txt"; DestDir: "{app}\Notices"; Flags: ignoreversion
Source: "..\notices\Apollo-GPL3.txt"; DestDir: "{app}\Notices"; Flags: ignoreversion
Source: "Engine\README.md"; DestDir: "{app}\Notices"; DestName: "Apollo-Setup.md"; Flags: ignoreversion

[UninstallDelete]
Type: files; Name: "{app}\Components\easytier-core.exe"
Type: files; Name: "{app}\Components\easytier-cli.exe"
Type: files; Name: "{app}\Components\wintun.dll"
Type: dirifempty; Name: "{app}\Components"

[Icons]
Name: "{autoprograms}\Orbit"; Filename: "{app}\Orbit.exe"
Name: "{autodesktop}\Orbit"; Filename: "{app}\Orbit.exe"

[Registry]
Root: HKCU; Subkey: "Software\Microsoft\Windows\CurrentVersion\Run"; ValueName: "Kanzei.Orbit"; Flags: dontcreatekey uninsdeletevalue

[Run]
Filename: "{app}\Orbit.exe"; Description: "打开 Orbit"; Flags: nowait postinstall skipifsilent runasoriginaluser

[Messages]
SetupWindowTitle=安装 %1
WizardReady=安装 Orbit
ReadyLabel1=Orbit 将安装到这台电脑。串流引擎和异地直连组件在首次启用时从 GitHub 下载。开源许可在安装目录的 Notices 文件夹中。
ReadyLabel2a=点击「安装」继续。
ButtonInstall=安装(&I)
ButtonCancel=取消
ButtonFinish=完成(&F)
FinishedHeadingLabel=Orbit 已安装
FinishedLabel=打开 Orbit，按提示配置串流引擎，再用平板扫码配对。

[Code]
const
  RecoveryKey = 'SYSTEM\CurrentControlSet\Services\OrbitRecovery';
  AlreadyStopped = 10;

var
  UpgradeDirect, RecoveryPaused, RecoveryRestoreFailed: Boolean;

function SameComponent(Name, Digest: String): Boolean;
var
  Path: String;
begin
  Path := ExpandConstant('{commonpf64}\Orbit\Components\') + Name;
  Result := FileExists(Path) and (CompareText(GetSHA256OfFile(Path), Digest) = 0);
end;

function InitializeSetup(): Boolean;
begin
  UpgradeDirect := RegKeyExists(HKLM64, 'SYSTEM\CurrentControlSet\Services\OrbitDirect');
  Result := not UpgradeDirect or (
    FileExists(ExpandConstant('{commonpf64}\Orbit\direct.toml')) and
    SameComponent('easytier-core.exe', '{#GetSHA256OfFile("..\.build\easytier-windows-x86_64\easytier-core.exe")}') and
    SameComponent('easytier-cli.exe', '{#GetSHA256OfFile("..\.build\easytier-windows-x86_64\easytier-cli.exe")}') and
    SameComponent('wintun.dll', '{#GetSHA256OfFile("..\.build\easytier-windows-x86_64\wintun.dll")}'));
  if not Result then MsgBox('现有异地直连组件与安装包不匹配，已停止更新并保留原配置。', mbError, MB_OK);
end;

function RecoveryInstalled(): Boolean;
begin
  Result := RegKeyExists(HKLM64, RecoveryKey);
end;

function RecoveryCommand(Command: String; var Status: Integer): Boolean;
var
  Exe, Registered: String;
begin
  Result := False;
  Exe := ExpandConstant('{commonpf64}\Orbit\Orbit.exe');
  if (CompareText(ExpandConstant('{app}\Orbit.exe'), Exe) <> 0) or
     not RegQueryStringValue(HKLM64, RecoveryKey, 'ImagePath', Registered) or
     (CompareText(Registered, '"' + Exe + '" --recovery-host') <> 0) then
  begin
    Log('OrbitRecovery registration does not match the installation path.');
    exit;
  end;
  Result := Exec(Exe, Command, ExpandConstant('{app}'), SW_HIDE, ewWaitUntilTerminated, Status);
  if Result then Log(Format('%s returned %d', [Command, Status]))
  else Log(Format('Could not launch %s (error %d)', [Command, Status]));
end;

function PrepareToInstall(var NeedsRestart: Boolean): String;
var
  Status: Integer;
begin
  Result := '';
  if not RecoveryInstalled() then exit;
  if not RecoveryCommand('--pause-recovery', Status) then
    Result := '无法核对或运行原有的平板重启服务管理程序，请检查 Orbit 安装路径。'
  else if Status = 0 then
    RecoveryPaused := True
  else if Status <> AlreadyStopped then
    Result := '未能停止平板重启服务，已暂停更新。请检查 Orbit Recovery 服务。';
  { Setup may prepare more than once. An already-stopped result must not erase a prior pause. }
end;

procedure RestoreRecovery();
var
  Status: Integer;
begin
  if not RecoveryPaused then exit;
  RecoveryPaused := False;
  if not RecoveryInstalled() then exit;
  if not RecoveryCommand('--resume-recovery', Status) or (Status <> 0) then
  begin
    RecoveryRestoreFailed := True;
    SuppressibleMsgBox('未能恢复平板重启服务。请在「后台与电源 → 平板重启电脑」中核对状态。', mbError, MB_OK, IDOK);
  end;
end;

procedure DeinitializeSetup();
begin
  { Also runs if the user cancels after preparation or Setup rolls back. }
  RestoreRecovery();
end;

function GetCustomSetupExitCode(): Integer;
begin
  if RecoveryRestoreFailed then Result := 1 else Result := 0;
end;

procedure CurStepChanged(Step: TSetupStep);
var
  Status: Integer;
begin
  if Step <> ssPostInstall then exit;
  try
    if UpgradeDirect then
      if not Exec(ExpandConstant('{app}\Orbit.exe'), '--enable-direct', ExpandConstant('{app}'),
          SW_HIDE, ewWaitUntilTerminated, Status) or (Status <> 0) then
        RaiseException('异地直连配置未成功更新。请检查 Orbit Direct 服务。');
  finally
    RestoreRecovery();
  end;
end;

function DirectInstalled(): Boolean;
begin
  Result := RegKeyExists(HKLM64, 'SYSTEM\CurrentControlSet\Services\OrbitDirect') or
    FileExists(ExpandConstant('{app}\direct.toml'));
end;

procedure CurUninstallStepChanged(Step: TUninstallStep);
var
  Status: Integer;
  Details: String;
begin
  { Wait for the uninstaller's confirmation before removing either service or its keys. }
  if Step <> usUninstall then exit;
  Details := '';
  if RecoveryInstalled() then Details := Details + '平板重启服务、授权和防火墙规则。'#13#10;
  if DirectInstalled() then Details := Details + 'Orbit Direct 服务和组网密钥。'#13#10;
  if Details <> '' then
  begin
    if MsgBox('卸载将同时移除以下内容。'#13#10#13#10 + Details + #13#10 +
      '独立安装的 Apollo 不受影响。若要停用串流，请另行卸载 Apollo。继续吗？',
      mbConfirmation, MB_YESNO or MB_DEFBUTTON2) <> IDYES then Abort;
  end
  else if RegKeyExists(HKLM64, 'SYSTEM\CurrentControlSet\Services\ApolloService') then
    MsgBox('卸载 Orbit 后，独立安装的 Apollo 仍会运行。若要停用远程访问请在 Windows 已安装的应用中另行卸载 Apollo。', mbInformation, MB_OK);
  if RecoveryInstalled() then
    if not RecoveryCommand('--disable-recovery', Status) or (Status <> 0) then
      RaiseException('未能清理平板重启服务，已停止卸载。请检查 Orbit Recovery 服务。');
  if DirectInstalled() then
    if not Exec(ExpandConstant('{app}\Orbit.exe'), '--disable-direct', ExpandConstant('{app}'),
        SW_HIDE, ewWaitUntilTerminated, Status) or (Status <> 0) then
      RaiseException('未能清理异地直连服务，已停止卸载。请检查 Orbit Direct 服务。');
end;

