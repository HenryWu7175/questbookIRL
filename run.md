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

## Connect the desktop to staging

From the repository root, use PowerShell to launch the desktop against the shared staging service. No local server, Google Cloud CLI, developer credentials or Docker are needed.

```powershell
.\.venv\activate.ps1
$env:QUESTBOOK_API_URL = 'https://questbook-staging-492848782511.us-central1.run.app'
.\mvnw.cmd -pl desktop -am -Prun-desktop -DskipTests package
```

Open **Account → Create account → Continue in browser**. Verify your email, then choose **Sign in** and enroll in Google Authenticator. Use a fresh code for each login. A lost authenticator cannot be recovered. The desktop creates a one-time browser handoff, so a direct visit to the portal cannot sign you in.

The [staging health check](https://questbook-staging-492848782511.us-central1.run.app/api/v1/health) should return `{"status":"UP"}`. Staging uses a real database. Use test data and keep your local backup. To return to guest-only mode, close the app, run `Remove-Item Env:QUESTBOOK_API_URL` and relaunch.

## Preview the login portal offline

From the project root, run `.\scripts\preview-portal.ps1` in PowerShell. This opens a local HTML preview in your browser. Choose **Continue with email**, then enter the sample code `123456`. Use **Register** or **Forgot password?** to switch screens. The preview uses the portal layout with simulated interactions. It needs no API, Google credentials or Docker and cannot sign you in.

## Optional account setup

Skip this section for guest use. The backend hosts the account portal at `/account/index.html`. Start from the desktop Account menu so the portal receives the one-time handoff parameters. The browser sends passwords to Google and sends a verified provider token to the QuestBook API. The API enforces its own mandatory Google Authenticator step. Enabling a second provider-side MFA challenge would require an additional flow.

1. Enable Identity Platform and email/password sign-in. Use email verification and authorize the portal hostname in the project settings. Keep other sign-in providers disabled.
2. Obtain a web API key for those authentication APIs. This key is public browser configuration. Limit API usage to the required services and allow the backend’s Identity Toolkit deletion request. Never supply a private key or service account credential.
3. Start Docker Desktop. Stop any previously running backend with Ctrl+C. Run the following in a PowerShell window at the project root.

```powershell
.\.venv\activate.ps1
$env:QUESTBOOK_PROJECT_ID = 'questbookirl'
$env:QUESTBOOK_API_KEY = Read-Host 'Firebase web API key'
.\scripts\start-backend.ps1
```

The script generates an ignored `.questbook-totp-key` for local development unless `QUESTBOOK_TOTP_KEY` is set. Protect this Base64-encoded 32-byte AES key and back it up separately from PostgreSQL. Losing or replacing it makes enrolled seeds unreadable. Keep production keys in Secret Manager. Google Authenticator setup QR codes and manual keys are secrets. Never log or share them.

4. Open a second PowerShell window at the project root.

```powershell
.\.venv\activate.ps1
$env:QUESTBOOK_API_URL = 'http://127.0.0.1:8080'
.\mvnw.cmd -pl desktop -am -Prun-desktop -DskipTests package
```

Remote API URLs require HTTPS. Leave `QUESTBOOK_API_URL` unset to disable browser actions. A browser needs internet access to load the integrity-checked Firebase SDK. The [health endpoint](http://127.0.0.1:8080/api/v1/health) is public. Direct visits to `/api/v1/me` should return 401.

### Register or reset a password

Open **Account ? Sign in ? Continue in browser**. Choose **Register** for a new account or **Forgot password?** to request a password reset email. The reset link changes your password only. Use Google Authenticator for the next sign-in. Existing QuestBook sessions expire separately. Use **Devices** to sign out other devices. If the five-minute desktop handoff expires, start again from the desktop.

### Account checks

- Choose **Account → Create account → Continue in browser**. Verify email, return to **Sign in**, and scan the QR code with Google Authenticator. Confirm a six-digit code. The setup key can also be entered manually.
- Keep automatic time enabled. Codes change every 30 seconds. Wait for a fresh code after a successful login. Five failed attempts trigger a five-minute cooldown. Every new sign-in requires TOTP, including after restart or password change. **A lost authenticator cannot be recovered.**
- Each browser handoff has a five-minute desktop timeout. The one-time authorization code expires in 60 seconds and requires the desktop's SHA-256 proof. Sessions are held in memory and expire after eight hours. The API checks revocation on each request. Active desktops refresh device state every 30 seconds.
- Check profile changes, other-device sign-out, email password change and JSON export. Test permanent deletion only with a disposable account. It removes the QuestBook profile, cloud pages, authenticator and sessions and deletes the project's Identity Platform identity. It leaves your local guest book intact.

### Test private cloud storage

1. Sign in with the configured backend. The offline portal preview cannot create a session.
2. Under **Account → Cloud pages**, choose one local page and click **Upload page** twice. Confirm one entry appears and check the local backups in `$HOME\.irlquestbook\upload-backups`.
3. Open the page in two sessions signed in to the same account on the same backend. In the first, edit a quest, select **Assigned to me** and click **Save changes**.
4. Make a different edit in the second session and try saving. Expect a conflict. Close the draft, refresh and reopen the page to see the first edit. Verify that the guest book on each device is unchanged.
- Older development builds may have left unused credentials at `~/.irlquestbook/<project-id>.dpapi` or in the macOS Keychain item `irlquestbook.<project-id>`. This version ignores them. Remove those specific entries if previously used.

### Test page permissions

Start Docker Desktop and run `.\mvnw.cmd -pl backend -am -Pintegration verify` from the repository root. The tests use disposable PostgreSQL databases and test accounts. They cover existing private pages, each role, stale saves, revocation, personal preferences and competing ownership transfers.

For a manual check, use a backend with migration V7 and two test accounts.

1. Upload a page as the owner. Choose **Share**, invite the second email twice as Viewer and refresh **Account → Cloud pages** on the second device. Expect one invitation. Decline it, resend it and accept. Verify that the page opens read-only.
2. Change the role to Editor and click **Apply**. Reopen the page as the member and edit a quest. Remove the member before saving. The save should fail and the page should disappear on refresh.
3. Create an Editor link. Open it in a signed-out browser for the read-only quest list. Use **Open link** in the signed-in desktop app to edit. Replace the link and confirm that the first URL fails on reload and save. Revoke the replacement and reload it too.

For API checks, get the page ID and revision from `GET /api/v1/me/pages`. The following routes are relative to `/api/v1/me/pages/{pageId}` and require the acting account's bearer session. Keep sessions and link tokens private.

| Request | Body or behavior |
|---|---|
| `GET /members` | Owner reads the roster and roles. |
| `GET /sharing` | Owner sees the revision, roster, pending invitations and active link metadata. |
| `POST /invitations` | Owner invites with `{"email":"reader@example.org","role":"VIEWER"}`. A page can have up to 100 pending invitations. |
| `DELETE /invitations/{inviteId}` | Cancel a pending invitation. |
| `PUT /members/{accountId}` | Owner changes an existing member's role with `{"expectedRevision":2,"role":"VIEWER"}`. Other choices are `COMMENTER` and `EDITOR`. |
| `PUT /link` | Issue or replace the link with `{"role":"VIEWER","days":7}`. The API accepts 1–30 days. |
| `DELETE /link` | Revoke the current link. |
| `PUT /sidebar` | Any member saves personal preferences with `{"pinned":true,"position":0}`. Pinned entries sort first, then lower positions. |
| `DELETE /members/{accountId}?revision=2` | Owner revokes access or a member leaves. The owner must transfer ownership before leaving. |
| `PUT /owner` | Owner transfers to an existing member with `{"expectedRevision":2,"accountId":"<member UUID>"}`. The former owner becomes an editor. |
| `DELETE ?revision=3` | Owner permanently deletes the page for everyone. |

Replace sample revisions with the current value. Refresh **Account → Cloud pages** on the second device after each change. Pinning leaves the shared revision unchanged. Membership changes advance it. A stale revision or duplicate source ID in a recipient's library returns 409. A read-only save returns 403. After removal, reading the page or retrying an earlier edit returns 404. Revocation cannot erase a copy already downloaded to a device.

Recipients use `GET /api/v1/me/invitations`, `POST /api/v1/me/invitations/{inviteId}/accept` and `DELETE /api/v1/me/invitations/{inviteId}` to list, accept or decline. Link URLs use `/share.html#<token>`. The client sends the token in `X-Page-Link` on `POST /api/v1/shared` and on authenticated page updates. A link never grants permission to manage access.

## Test the staging image locally

Start Docker Desktop in Linux container mode. From the repository root in PowerShell, run these commands with Git for Windows and Python 3 installed. The checks use an isolated Docker network and a temporary PostgreSQL database. No host ports, local saves or cloud credentials are needed.

```powershell
docker build -t questbook:verify .
if ($LASTEXITCODE) { throw 'Image build failed' }
& 'C:\Program Files\Git\bin\bash.exe' deploy/check-image.sh questbook:verify
& 'C:\Program Files\Git\bin\bash.exe' deploy/test-gate.sh
python -B deploy/test_traffic.py
```

See [deploy/README.md](deploy/README.md) for the separate, billable staging procedure.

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
