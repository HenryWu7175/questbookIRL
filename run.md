# Run IRLQuestBook on Windows

Open PowerShell and paste these three commands. The first line uses the project's current location under your Windows Downloads folder. Skip it if your terminal is already in the folder containing `pom.xml`.

```powershell
Set-Location -LiteralPath "$HOME\Downloads\school projects\questbookIRL"
.\.venv\activate.ps1
mvn javafx:run
```

Maven compiles the project and opens the **IRL Quest Book** window. The first launch may need internet access to download the JavaFX plugin. Keep PowerShell open while using the app.

Close the app window to return to the prompt. To launch again in the same session, run `mvn javafx:run`. When you're finished, run this command to restore your usual Java settings.

```powershell
.\.venv\deactivate.ps1
```

## First run after cloning or deleting .venv

Open PowerShell in the project root and run the following commands. Setup downloads JDK 21, Maven and the project dependencies, so it requires internet access. Skip setup on subsequent runs.

```powershell
.\scripts\setup-dev.ps1
.\.venv\activate.ps1
mvn javafx:run
```
