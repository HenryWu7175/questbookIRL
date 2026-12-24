# Development and recovery on Windows

For a normal launch, see [run.md](../run.md). Run commands from the project root.

## Offline guest mode

The packaged app runs without cloud services, passwords, or an internet connection. After building the Windows package, launch it from the project root with `.\target\release\IRLQuestBook\IRLQuestBook.exe`. For a disposable walkthrough that leaves your save untouched, use `.\target\release\IRLQuestBook\IRLQuestBook.exe --demo`. Demo mode always uses a guest profile.

With the project environment active and dependencies already cached, use `mvn -o -pl desktop -am test` to run desktop tests offline.

## Connect the desktop to staging

From the repository root, use PowerShell to launch the desktop against the shared staging service. No local server, Google Cloud CLI, developer credentials or Docker are needed.

```powershell
.\.venv\activate.ps1
Remove-Item Env:QUESTBOOK_API_URL -ErrorAction SilentlyContinue
.\mvnw.cmd -pl desktop -am -Prun-desktop -DskipTests package
```

Open **Account → Create account → Continue in browser**. Verify your email, then choose **Sign in** and enroll in Google Authenticator. Use a fresh code for each login. A lost authenticator cannot be recovered. The desktop creates a one-time browser handoff, so a direct visit to the portal cannot sign you in.

The [staging health check](https://questbook-staging-492848782511.us-central1.run.app/api/v1/health) should return `{"status":"UP"}`. Staging uses a real database. Use test data and keep your local backup. To return to guest-only mode, close the app, run `$env:QUESTBOOK_API_URL = 'off'` and relaunch.

## Preview the login portal offline

From the project root, run `.\scripts\preview-portal.ps1` in PowerShell. This opens a local HTML preview in your browser. Choose **Continue with email**, then enter the sample code `123456`. Use **Register** or **Forgot password?** to switch screens. The preview uses the portal layout with simulated interactions. It needs no API, Google credentials or Docker and cannot sign you in.

## Optional account setup

The website is limited to authentication. Open shared pages and invitations from the desktop app. If a previous backend is still running, stop it with Ctrl+C and restart it with the script below to remove the previous web viewer.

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

Remote API URLs require HTTPS. Set `QUESTBOOK_API_URL` to `off` to disable sign-in. An unset URL defaults to staging. A browser needs internet access to load the integrity-checked Firebase SDK. The [health endpoint](http://127.0.0.1:8080/api/v1/health) is public. Direct visits to `/api/v1/me` should return 401.

### Register or reset a password

Open **Account → Sign in → Continue in browser**. Choose **Register** for a new account or **Forgot password?** to request a password reset email. The reset link changes your password only. Use Google Authenticator for the next sign-in. Existing QuestBook sessions expire separately. Use **Devices** to sign out other devices. If the five-minute desktop handoff expires, start again from the desktop.

### Account checks

- Choose **Account → Create account → Continue in browser**. Verify email, return to **Sign in**, and scan the QR code with Google Authenticator. Confirm a six-digit code. The setup key can also be entered manually.
- Keep automatic time enabled. Codes change every 30 seconds. Wait for a fresh code after a successful login. Five failed attempts trigger a five-minute cooldown. Every new sign-in requires TOTP, including after restart or password change. **A lost authenticator cannot be recovered.**
- Each browser handoff has a five-minute desktop timeout. The one-time authorization code expires in 60 seconds and requires the desktop's SHA-256 proof. Sessions are held in memory and expire after eight hours. The API checks revocation on each request. Active desktops refresh device state every 30 seconds.
- Check profile changes, other-device sign-out, email password change and JSON export. Test permanent deletion only with a disposable account. It removes the QuestBook profile, cloud pages, authenticator and sessions and deletes the project's Identity Platform identity. It leaves your local guest book intact.

### Test private cloud storage

1. Sign in with the configured backend. The offline portal preview cannot create a session.
2. Under **Account → Cloud pages**, choose one local page and click **Upload page** twice. Confirm one entry appears and check the local backups in `$HOME\.irlquestbook\upload-backups`.
3. Open the page in two sessions signed in to the same account on the same backend. In the first, choose **Edit map**, edit a quest, select **Assigned to me** and click **Save changes**.
4. Make a different edit in the second session and try saving. Expect a conflict. Close the draft, refresh and reopen the page to see the first edit. Verify that the guest book on each device is unchanged.
- Older development builds may have left unused credentials at `~/.irlquestbook/<project-id>.dpapi` or in the macOS Keychain item `irlquestbook.<project-id>`. This version ignores them. Remove those specific entries if previously used.

### Test page permissions

Start Docker Desktop and run `.\mvnw.cmd -pl backend -am -Pintegration verify` from the repository root. The tests use disposable PostgreSQL databases and test accounts. They cover existing private pages, each role, stale saves, revocation, personal preferences and competing ownership transfers.

For a manual check, use a backend with migration V10 and two test accounts. The collaborative undo check also needs a third editor.

1. Upload a page as the owner. Choose **Share**, invite the second email twice as Viewer and refresh **Account → Cloud pages** on the second device. Expect one invitation. Decline it, resend it and accept. Verify that the page opens read-only.
2. Change the role to Editor and click **Apply**. Reopen the page as the member and edit a quest. Remove the member before saving. The save should fail and the page should disappear on refresh.
3. Create an Editor link. In a second signed-in desktop app, paste it into **Account → Cloud pages → Open link**. Replace the link and confirm the first link no longer works. Revoke the replacement and retry.
4. In two signed-in sessions with editor access, complete different tasks on one quest. The final contributor should see **Completed by You** and a light blue marker. Check that the other session sees the completer's display name, a green marker and no claim controls. Claim one reward and verify that both sessions are blocked from undoing completion.
5. Check **Activity**, the recipient's cloud XP and the second session's unchanged XP. Repeat with a quest without rewards and confirm that both markers are green.

### Test collaborative editing

1. Open the same page as an owner and two editors. Move a quest as the owner and save. After refreshing, have the second person add another quest and save. Have the third person complete the moved quest.
2. Wait for the owner to see both updates. In **Edit map**, undo the move. Verify that the new quest and completion remain, then redo the move. Have the third person claim a reward and confirm the completion stays locked.
3. Start two drafts from the same revision. Move the same quest to different positions. Save one draft. The second editor should see a conflict and retain the unsaved position. Select **Discard draft and reload** and confirm. Repeat with different quests and verify that both moves survive after saving.
4. Revoke an editor link. Verify that the next poll or save denies access even when retrying a previously successful operation.

### Test comments and notifications

1. Invite an account as Commenter. Post on the page and on a quest. Confirm that the page revision and quest progress remain unchanged.
2. Open the page as the owner. Expect two unread comments. In the quest discussion, choose **Mark shown as read**. The page should have one unread comment left.
3. Confirm the owner can moderate a post, a commenter cannot delete the owner's post, and a viewer can read but cannot post. Revoke the commenter's membership and verify access is denied. Repeat through a Commenter link and revoke the link.

For API checks, get the page ID and revision from `GET /api/v1/me/pages`. The following routes are relative to `/api/v1/me/pages/{pageId}` and require the acting account's bearer session. Keep sessions and link tokens private.

| Request | Body or behavior |
|---|---|
| `GET /members` | Owner reads the roster and roles. |
| `GET /changes?after=3` | Read ordered operation metadata and the current personalized snapshot. A reset flag marks gaps. An unchanged version header returns 204. |
| `POST /operations` | Send a fresh UUID in `id`, the current `expectedRevision` and exactly one of `page`, `progress` or `inverseOf`. Progress includes its matching revision. Undo references your own operation ID and redo references its inverse. |
| `GET /comments` | The 30 newest comments. Use `quest` for a single quest and `before` with the last ordinal for the next batch. |
| `POST /comments` | Send a UUID in `id`, plain `text` and optional `questId`. Use the same ID for a retry. |
| `POST /comments/read` | Send `ids` for up to 30 displayed comments. Only the current account's read receipts change. |
| `DELETE /comments/{id}` | Remove a comment as its author with posting rights, or as page owner. |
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

Recipients use `GET /api/v1/me/invitations`, `POST /api/v1/me/invitations/{inviteId}/accept` and `DELETE /api/v1/me/invitations/{inviteId}` to list, accept or decline. Use `questbook://<server>/page#<token>` in the desktop app. Legacy `/share.html#<token>` URLs are accepted as pasted text. Both formats require a signed-in session. The client sends the token in `X-Page-Link` on `POST /api/v1/shared` and on authenticated page updates. A link never grants permission to manage access.

Progress actions use `POST /api/v1/me/pages/{pageId}/progress` with an authenticated session. For link access, include `X-Page-Link`. A request such as `{"expectedRevision":4,"questId":"<UUID>","action":"CHECK","targetId":"<task UUID>"}` records one change. Use `CHECK` and `UNCHECK` with a task ID, `CLAIM` with a reward ID, or `COMPLETE`, `REOPEN` and `CLAIM_ALL` without a target. Refresh after a 409. The API derives the actor and amount from the session and stored quest. Page reads accept `X-QuestBook-Version` in the form `revision:xp:role:unreadComments` (older clients can omit the last field) and return 204 for an unchanged page after checking access.

## Test the staging image locally

Start Docker Desktop in Linux container mode. From the repository root in PowerShell, run these commands with Git for Windows and Python 3 installed. The checks use an isolated Docker network and a temporary PostgreSQL database. No host ports, local saves or cloud credentials are needed.

```powershell
docker build -t questbook:verify .
if ($LASTEXITCODE) { throw 'Image build failed' }
& 'C:\Program Files\Git\bin\bash.exe' deploy/check-image.sh questbook:verify
& 'C:\Program Files\Git\bin\bash.exe' deploy/test-gate.sh
python -B deploy/test_traffic.py
```

See [deploy/README.md](../deploy/README.md) for the separate, billable staging procedure.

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
