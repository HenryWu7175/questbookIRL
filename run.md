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

The packaged app runs without cloud services, passwords, or an internet connection. After building the Windows package, launch it from the project root with `.\target\release\IRLQuestBook\IRLQuestBook.exe`. For a disposable walkthrough that leaves your save untouched, use `.\target\release\IRLQuestBook\IRLQuestBook.exe --demo`. Demo mode always uses a guest profile.

With the project environment active and dependencies already cached, use `mvn -o test` to run tests offline.

## Optional account setup

Skip this section for offline use. No cloud resources are provisioned by the launch scripts.

1. In a dedicated Google Cloud project, enable Identity Platform and the email/password provider. Configure verification and password reset email templates. Obtain the project's client API key for Identity Toolkit and Secure Token requests. The browser uses a random loopback port on `127.0.0.1`. Check API restrictions against both browser and native client calls.
2. For Google sign-in, configure the [Google provider](https://cloud.google.com/identity-platform/docs/web/google) and OAuth consent screen. Create a separate [Desktop app OAuth client](https://developers.google.com/identity/protocols/oauth2/native-app) and add its client ID to the provider’s allowed external clients. Add test users if required. The desktop binds a temporary `http://127.0.0.1:<port>/` redirect and uses state and PKCE with S256. The provider exchanges the resulting Google ID token using [signInWithIdp](https://cloud.google.com/identity-platform/docs/reference/rest/v1/accounts/signInWithIdp).
3. Stop any previously running backend with Ctrl+C before rebuilding on Windows. In one PowerShell terminal at the project root, start Docker Desktop and run the commands below. Replace the project ID with your actual ID.

```powershell
.\.venv\activate.ps1
$env:QUESTBOOK_PROJECT_ID = 'your-project-id'
.\scripts\start-backend.ps1
```

4. In a second PowerShell terminal at the same location, set the same project ID. Leave the two Google client variables unset for email-only use. Supply the desktop client secret only if issued for that desktop client. Keep all configuration outside version control. Never use a service account key or web client secret in the desktop app.

```powershell
.\.venv\activate.ps1
$env:QUESTBOOK_PROJECT_ID = 'your-project-id'
$env:QUESTBOOK_API_KEY = Read-Host 'Identity Platform client API key'
$env:QUESTBOOK_GOOGLE_CLIENT_ID = Read-Host 'Google desktop client ID (optional)'
$secret = Read-Host 'Google desktop client secret (optional)' -AsSecureString
if ($secret.Length) { $env:QUESTBOOK_GOOGLE_CLIENT_SECRET = [System.Net.NetworkCredential]::new('', $secret).Password }
.\mvnw.cmd -pl desktop -am -Prun-desktop -DskipTests package
```

The desktop defaults to `http://127.0.0.1:8080`. If you change the API port, set `QUESTBOOK_API_URL` in the desktop terminal too. Remote servers require HTTPS. The backend needs only the project ID for [ID token verification](https://firebase.google.com/docs/auth/admin/verify-id-tokens). Its public health check is at [GET /api/v1/health](http://127.0.0.1:8080/api/v1/health). Opening `/api/v1/me` directly without a bearer token should return 401.

### Live checks after configuration

Use a test account on Windows and macOS. Open **Account → Create account**, finish in the browser within five minutes, then follow the email verification link and sign in again. Check recovery using **Recover account**. Test Google sign-in and cancellation. Confirm the desktop shows the verified email. Select **Remember me on this device** during sign-in, restart and choose **Resume saved session**. Verify that signing out removes the saved session. Switch accounts and confirm that the local book and guest XP remain unchanged.

Windows stores DPAPI ciphertext under `~/.irlquestbook/<project-id>.dpapi`. macOS uses a login Keychain item named `irlquestbook.<project-id>`. If the app reports a failed logout cleanup, remove only that credential. Signing out is local to this installation. Other devices and the browser’s Google session remain signed in. Already issued bearer tokens remain valid until expiry.

## Start the local API

This optional development service is independent of the desktop. Start Docker Desktop in Linux container mode with Compose v2. From the repository root, run these commands in PowerShell after the initial setup.

```powershell
.\.venv\activate.ps1
.\scripts\start-backend.ps1
```

The script builds the executable JAR, starts PostgreSQL on loopback port 55432 and runs Spring Boot on loopback port 8080 with the `local` profile. Flyway initializes or upgrades the database. The first run downloads dependencies and a PostgreSQL image. No Google Cloud account is needed. This unauthenticated sandbox is for local development only.

The script generates an ignored `.questbook-db-password` file unless you provide `QUESTBOOK_DB_PASSWORD`. Keep the password with the database volume. Changing it alone cannot reset an existing database password. To change ports before startup, set `$env:QUESTBOOK_DB_PORT` or `$env:QUESTBOOK_API_PORT` and adjust the example URL.

In a second PowerShell window, try the following requests. These create an example page and quest in the development database.

```powershell
$api = 'http://127.0.0.1:8080/api/v1'
Invoke-RestMethod "$api/health"
$page = Invoke-RestMethod "$api/pages" -Method Post -ContentType application/json -Body '{"name":"Reading"}'
$url = "$api/pages/$($page.id)"
$body = @{ name='Chapter 1'; x=40; y=90; expectedVersion=$page.revision } | ConvertTo-Json
$quest = Invoke-RestMethod "$url/quests" -Method Post -ContentType application/json -Body $body
$move = @{
    operationId = [guid]::NewGuid().ToString()
    pageId = $page.id
    questId = $quest.id
    expectedVersion = $quest.revision
    x = 100
    y = 140
} | ConvertTo-Json
Invoke-RestMethod "$url/quests/$($quest.id)/moves" -Method Post -ContentType application/json -Body $move
Invoke-RestMethod $url | ConvertTo-Json -Depth 5
```

Press Ctrl+C in the first window to stop the API. From the repository root, stop the database while retaining its volume with these commands.

```powershell
if (!$env:QUESTBOOK_DB_PASSWORD) {
    $env:QUESTBOOK_DB_PASSWORD = (Get-Content -Raw .questbook-db-password).Trim()
}
docker compose down
```

Run the integration suite with Docker running. Testcontainers creates an isolated database without needing the local service or its password.

```powershell
.\.venv\activate.ps1
.\mvnw.cmd -B -ntp -pl backend -am -Pintegration verify
```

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
