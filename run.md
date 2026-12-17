# Run IRLQuestBook on Windows

Open PowerShell and paste these three commands. The first line uses the project's current location under your Windows Downloads folder. Skip it if your terminal is already in the folder containing `pom.xml`.

```powershell
Set-Location -LiteralPath "$HOME\Downloads\school projects\questbookIRL"
.\.venv\activate.ps1
mvn -pl desktop -am -Prun-desktop -DskipTests package
```

Maven compiles the project and opens the **IRL Quest Book** window. The first launch may need internet access to download the JavaFX plugin. Keep PowerShell open while using the app.

Close the app window to return to the prompt. Run the last command again to relaunch. The command builds shared and desktop together and skips tests for startup. It does not start a server. Use `mvn clean verify` to run the full build and tests.

When you're finished, restore your previous Java settings.

```powershell
.\.venv\deactivate.ps1
```

## Offline guest mode

The packaged app runs without cloud services, passwords, or an internet connection. After building the Windows package, launch it from the project root with `.\target\release\IRLQuestBook\IRLQuestBook.exe`. For a disposable walkthrough that leaves your save untouched, use `.\target\release\IRLQuestBook\IRLQuestBook.exe --demo`. The account icon opens your local profile. Browser sign-in, registration, recovery and online sharing are previews.

With the project environment active and dependencies already cached, use `mvn -o test` to run tests offline.

## Recover a guest book

On first launch with an older valid save, the app backs up version 1 or 2 before replacing it with version 3. To see the backups, close the app and run these PowerShell commands.

```powershell
$folder = Join-Path $HOME '.irlquestbook'
Get-ChildItem -LiteralPath $folder -Filter 'questbook.json.v*.bak' |
    Sort-Object LastWriteTime -Descending |
    Select-Object Name, Length, LastWriteTime
```

Copy the desired backup filename from the list. The following commands preserve the current file under a unique name before restoring the backup. Restoring returns progress to the backup date.

```powershell
$name = Read-Host 'Backup filename'
$backup = Get-ChildItem -LiteralPath $folder -Filter 'questbook.json.v*.bak' -File |
    Where-Object Name -eq $name
if (-not $backup) { throw 'Backup not found. No files changed.' }
$save = Join-Path $folder 'questbook.json'
if (Test-Path -LiteralPath $save) {
    Copy-Item -LiteralPath $save -Destination "$save.$([guid]::NewGuid()).preserved" -ErrorAction Stop
}
Copy-Item -LiteralPath $backup.FullName -Destination $save -ErrorAction Stop
```

Launch the app again. The current build will create another backup and migrate the restored book. To use a previous build, open its matching backup with that build before launching the current version.

## First run after cloning or deleting .venv

Open PowerShell in the project root and run the following commands. Setup downloads JDK 21, Maven and the project dependencies, so it requires internet access. Skip setup on subsequent runs.

```powershell
.\scripts\setup-dev.ps1
.\.venv\activate.ps1
mvn -pl desktop -am -Prun-desktop -DskipTests package
```
