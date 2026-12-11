' SuperAutoStudy silent launcher.
' Starts the watchdog hidden; the watchdog then boots bundled MySQL, the
' backend, and opens the console page in the default browser.
Dim fso, sh, baseDir
Set fso = CreateObject("Scripting.FileSystemObject")
Set sh = CreateObject("WScript.Shell")
baseDir = fso.GetParentFolderName(WScript.ScriptFullName)
sh.CurrentDirectory = baseDir
sh.Run "powershell.exe -NoProfile -ExecutionPolicy Bypass -WindowStyle Hidden -File """ & baseDir & "\watchdog.ps1"" -AppDir """ & baseDir & """", 0, False
