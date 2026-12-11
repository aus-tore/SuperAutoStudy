#define MyAppName "SuperAutoStudy"
#define MyAppVersion "1.0.0"
#define MyAppExeName "SuperAutoStudy.exe"

[Setup]
AppId={{A3B7E9C2-4F6A-4D51-9B8E-2C7D1F0A6B33}
AppName={#MyAppName}
AppVersion={#MyAppVersion}
AppPublisher=SuperAutoStudy
DefaultDirName=D:\SuperAutoStudy
DefaultGroupName=SuperAutoStudy
DisableProgramGroupPage=yes
PrivilegesRequired=lowest
OutputDir=..\dist
OutputBaseFilename=SuperAutoStudy-Setup-{#MyAppVersion}
SetupIconFile=..\dist\image\SuperAutoStudy\SuperAutoStudy.ico
Compression=lzma2/max
SolidCompression=yes
WizardStyle=modern
UninstallDisplayIcon={app}\app\{#MyAppExeName}
SetupLogging=yes
CloseApplications=no

[Languages]
Name: "cn"; MessagesFile: "ChineseSimplified.isl"

[Tasks]
Name: "desktopicon"; Description: "创建桌面快捷方式"; GroupDescription: "附加任务："

[Files]
Source: "..\dist\image\SuperAutoStudy\*"; DestDir: "{app}\app"; Flags: ignoreversion recursesubdirs createallsubdirs
Source: "..\dist\mysql\*"; DestDir: "{app}\mysql"; Flags: ignoreversion recursesubdirs createallsubdirs
Source: "deploy\*"; DestDir: "{app}\deploy"; Flags: ignoreversion recursesubdirs createallsubdirs
Source: "start.bat"; DestDir: "{app}"; Flags: ignoreversion
Source: "stop.bat"; DestDir: "{app}"; Flags: ignoreversion
Source: "launch.vbs"; DestDir: "{app}"; Flags: ignoreversion
Source: "watchdog.ps1"; DestDir: "{app}"; Flags: ignoreversion

[Icons]
Name: "{group}\SuperAutoStudy 控制台"; Filename: "{sys}\wscript.exe"; Parameters: """{app}\launch.vbs"""; WorkingDir: "{app}"; IconFilename: "{app}\app\{#MyAppExeName}"
Name: "{autodesktop}\SuperAutoStudy 控制台"; Filename: "{sys}\wscript.exe"; Parameters: """{app}\launch.vbs"""; WorkingDir: "{app}"; IconFilename: "{app}\app\{#MyAppExeName}"; Tasks: desktopicon
Name: "{group}\卸载 SuperAutoStudy"; Filename: "{uninstallexe}"; Comment: "卸载本程序（保留安装目录中的题库与日志，可在卸载后手动删除）"

[Run]
Filename: "powershell.exe"; Parameters: "-NoProfile -ExecutionPolicy Bypass -File ""{app}\deploy\setup-db.ps1"" -AppDir ""{app}"" -DbPassword ""{code:GetDbPassword}"" -DbName ""{code:GetDbName}"""; StatusMsg: "正在初始化随包 MySQL（数据保存在安装目录）…"; Flags: runhidden waituntilterminated
Filename: "powershell.exe"; Parameters: "-NoProfile -ExecutionPolicy Bypass -File ""{app}\deploy\check.ps1"" -AppDir ""{app}"""; StatusMsg: "正在执行安装后自检…"; Flags: runhidden waituntilterminated
Filename: "{sys}\wscript.exe"; Parameters: """{app}\launch.vbs"""; Description: "立即启动 SuperAutoStudy 控制台"; Flags: postinstall nowait skipifsilent

[UninstallRun]
Filename: "{app}\stop.bat"; Flags: runhidden; RunOnceId: "StopAll"

[UninstallDelete]
Type: filesandordirs; Name: "{app}\logs"
Type: filesandordirs; Name: "{app}\data"
Type: files; Name: "{app}\db-port.txt"
Type: filesandordirs; Name: "{app}\config"
Type: files; Name: "{app}\app\config\application-dev.yml"

[Code]
var
  DbPage: TInputQueryWizardPage;

procedure InitializeWizard;
begin
  CreateOutputMsgPage(wpWelcome, '使用边界与免责声明', '请务必在安装前阅读以下内容',
    '本程序仅供个人学习与技术探讨使用，禁止用于商业用途、代刷服务或任何违反所在院校规定的行为。' + #13#10 +
    '使用者应自行确认并遵守所在学校/机构的规定与当地法律法规；因使用本程序产生的一切后果（包括但不限于账号处罚、成绩异常、纠纷等）由使用者自行承担，与作者无关。' + #13#10 +
    '如需在学校、机构或其他业务场景中使用，请先自行厘清授权、合规与责任边界；未经许可的使用行为与作者无关。' + #13#10 + #13#10 +
    '【风险提示】挂机刷课在单一账号下本身没有额外风险；但若同一时间、同一 IP 下多个账号同时刷课，学习通后台可能出现日志报错或风控记录，由此导致的账号异常、成绩异常、账号处罚等后果由使用者自行负责。' + #13#10 + #13#10 +
    '【安装说明】' + #13#10 +    '1. 电脑端刷课时，请勿用手机同时刷同一门课，否则同一账号多设备同时播放容易被系统判定为异常。' + #13#10 +
    '2. 程序不包含任何人的 API Key 与题库数据；安装后请在控制台 AI 接入中填写你自己的接口。' + #13#10 +
    '3. 软件、运行环境、MySQL 数据（含题库）全部安装在所选目录（默认 D 盘），不写入系统盘。' + #13#10 +
    '4. 安装完成后会自动执行程序自检，报告保存在安装目录 logs\selfcheck.txt。' + #13#10 +
    '5. 请勿在同一 IP 下同时挂多个账号刷课；如需多账号，建议错开时间或使用不同网络环境，风险由使用者自行承担。' + #13#10 +
    '6. 不想继续使用时，可在开始菜单点击“卸载 SuperAutoStudy”，或到“设置 → 应用”中卸载。');

  DbPage := CreateInputQueryPage(wpSelectDir, '数据库设置',
    '随包 MySQL（数据保存在安装目录）',
    '本程序使用随包 MySQL，数据目录固定在安装目录内，避免把题库写入系统盘。3306 被占用时会自动改用 3307-3310。');
  DbPage.Add('root 密码：', True);
  DbPage.Add('数据库名：', False);
  DbPage.Values[0] := ExpandConstant('{param:DBPASSWORD|123456}');
  DbPage.Values[1] := ExpandConstant('{param:DBNAME|tihai}');
end;

function NextButtonClick(CurPageID: Integer): Boolean;
begin
  Result := True;
  if CurPageID = DbPage.ID then
  begin
    if Trim(DbPage.Values[0]) = '' then
    begin
      MsgBox('请填写 MySQL root 密码。', mbError, MB_OK);
      Result := False;
      Exit;
    end;
    if Trim(DbPage.Values[1]) = '' then
    begin
      MsgBox('请填写数据库名。', mbError, MB_OK);
      Result := False;
      Exit;
    end;
  end;
end;

function GetDbPassword(Param: String): String;
begin
  Result := DbPage.Values[0];
end;

function GetDbName(Param: String): String;
begin
  Result := Trim(DbPage.Values[1]);
end;
