# Run QuestBook on Windows

Open PowerShell in the project folder.

**First time only** — run `.\scripts\setup-dev.ps1`.

**Launch the app** with cloud sign-in enabled on staging.

```powershell
.\.venv\activate.ps1
.\mvnw.cmd -pl desktop -am -Prun-desktop -DskipTests package
```

Choose **Account → Sign in** or keep using the app as a guest. No Docker or local backend required.

[Local backend, testing and save recovery](docs/development.md)
