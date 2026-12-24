# IRLQuestBook

Organize tasks as quests on a map. Connect prerequisites, track subtasks and claim rewards as you finish work.

QuestBook is a **desktop application**. The website handles account authentication only. Local guest books work offline. Cloud pages, invitations, shared progress and rewards are managed in the desktop app.

## Run on Windows

See [run.md](run.md) for the PowerShell walkthrough. On Windows x64, run setup once from the repository root. It downloads a checksum-verified Temurin JDK 21 and Maven 3.9.11 into the ignored `.venv` directory. The first build requires internet access, curl.exe and tar.exe.

```powershell
.\scripts\setup-dev.ps1
```

In each new PowerShell session, run these commands from the project root.

```powershell
.\.venv\activate.ps1
mvn -pl desktop -am -Prun-desktop -DskipTests package
```

Close the app and run `.\.venv\deactivate.ps1` to restore the previous session settings. With JDK 21 already configured, replace `mvn` in the command above with `.\mvnw.cmd` on Windows or `sh ./mvnw` on Linux and macOS. The Nix development shell provides the JDK and Maven.

## Maven modules

Run commands from the repository root. The parent POM builds three Java 21 modules. The desktop and backend depend independently on the shared JAR.

| Module | Contents |
|---|---|
| [shared](shared/src/main/java/irlquestbook/shared) | Plain Java profile and access records, permissions, cooperative rewards, validation limits and a versioned quest movement command |
| [desktop](desktop/src/main/java/irlquestbook) | JavaFX application, local models, offline persistence, editor and account views |
| [backend](backend/src/main/java/irlquestbook/backend) | Spring Boot REST API, PostgreSQL, Flyway migrations, revision checks and Testcontainers tests |

Use `mvn -pl backend -am verify` to check the backend and shared module without JavaFX. The desktop runs without a local server. Adding `clean` to the full build also cleans `target/release`.

## Local development API

To test accounts and private pages, [connect the desktop to staging](run.md). Backend, shared library and deployment changes merged into `main` [deploy automatically to staging](deploy/README.md#automatic-releases-from-main). Desktop source and documentation changes alone skip deployment. The [local release checks](docs/development.md#test-the-staging-image-locally) use disposable Docker resources and require no Google Cloud account.

The desktop still uses its local JSON save. The API has a separate PostgreSQL database and never imports that save on startup. See [the development guide](docs/development.md#start-the-local-api) for PowerShell commands and a request example.

The API binds to `127.0.0.1:8080`. **Use the local profile only on a trusted development machine.** Its `/api/v1/pages` endpoints treat callers as one sandbox owner and provide no account isolation. The default profile keeps those sandbox routes closed. The health check is public. The `/account/index.html` portal uses verified Identity Platform credentials for the first step. Account APIs, including `/api/v1/me/pages`, require a separate QuestBook session issued after TOTP confirmation.

| Method | Route | Result |
|---|---|---|
| GET | `/api/v1/health` | Database and schema availability |
| GET | `/api/v1/me` | Account UUID, verified email, profile and active devices for a valid QuestBook session. |
| POST | `/api/v1/pages` | Create a named page at revision zero |
| GET | `/api/v1/pages` | Page summaries |
| GET | `/api/v1/pages/{page}` | Consistent page and quest snapshot |
| POST | `/api/v1/pages/{page}/quests` | Add a named quest at finite x and y coordinates, using the current page revision |
| POST | `/api/v1/pages/{page}/quests/{quest}/moves` | Apply a [move command](shared/src/main/java/irlquestbook/shared/MoveQuestCommand.java) using the current quest revision |

Set `expectedVersion` to the revision of the resource being changed. Adding a quest advances the page revision. Moving a quest advances both revisions. Retry an identical move with its original operation ID to receive the original receipt. A different move requires a fresh UUID. The server rejects stale writes with HTTP 409. Reload the page before deciding whether to retry. Error responses use `code` and `message`.

PostgreSQL 16 runs under [Compose](compose.yaml). Flyway applies [versioned migrations](backend/src/main/resources/db/migration) at local startup and through a dedicated job in staging. V1 creates pages and quests. V2 preserves their IDs and content, initializes revisions and adds move receipts. V3 maps issuer and subject to account IDs. V4 adds encrypted authenticator enrollment, profiles, one-time handoffs and revocable sessions. V5 through V8 add cloud pages, access rules, sharing and cooperative progress. V9 adds the operation log for collaborative editing. V10 adds page comments and per-account read receipts. Add a new migration for future schema changes. Keep this migration history separate from the desktop JSON version.

With Docker running, use `mvn -pl backend -am -Pintegration verify` for a disposable PostgreSQL integration suite, or `mvn -Pintegration verify` for the entire project. The normal desktop build and unit tests do not require Docker. Linux CI runs the integration profile.

## Try the example questline

Open **myquests** and click the red square. Follow the four connected quests to practice completing tasks, claiming rewards and adding your own quest. Gray means locked, red means available, light blue means rewards are waiting and green means finished. Quests without rewards turn green as soon as you complete them.

New books include the walkthrough. When upgrading a version 1 save, the app reuses an empty default page or adds one if missing. It leaves a populated default page alone. Version 2 and 3 books keep their existing pages, even if you deleted the walkthrough.

## Local profile and accounts

The desktop app starts in guest mode. No sign-in, database, API key or network connection is required to use the packaged application. The circular icon below the XP bar opens a menu with separate **Account** and **Avatar** views. Choose **Avatar** to preview an icon and select **Save avatar**. Guests save their choice locally. The **×** at the top right of either view or **Escape** returns to the same map.

Open **Settings** from the same menu to toggle the map legend and hover names, adjust scroll zoom, restrict dragging to edit mode or ask for confirmation before auto-formatting. **Shortcuts** lists keyboard and mouse controls. **Save settings** applies your choices to local maps and the cloud editor on this device. **Restore defaults** also requires saving. Closing the view discards pending changes. Preferences live in `~/.irlquestbook/settings.properties` and stay separate from your pages and account. Demo mode keeps them in memory.

Open **Account** and choose **Sign in** or **Create account**. The desktop uses staging by default. Set `QUESTBOOK_API_URL` to `off` for guest-only mode or [use a local API](docs/development.md#optional-account-setup). The hosted QuestBook portal accepts a verified email address and password. Scan the QR code in Google Authenticator or enter the setup key manually, then confirm the six-digit code. A verified provider identity alone cannot open a QuestBook account.

**Every sign-in requires a fresh authenticator code.** Use **Forgot password?** on the browser sign-in card to request an email reset link. Resetting the password keeps the authenticator requirement. Losing access to your authenticator can permanently lock you out.

The account sidebar has five sections that require sign-in. **Profile** edits your cloud display name. **Cloud pages** lets you upload a private copy of a local page and reopen it on another device. **Security** explains mandatory TOTP and lets email users change their password. **Devices** lists active sessions and supports remote sign-out. **Privacy** exports profile and device information or starts permanent deletion of your account and cloud pages. Changing a password or deleting an account requires a signed-in session, fresh browser login and TOTP. The back arrow on **Sign in** and **Create account** returns to the section you opened them from.

### Cloud pages and permissions

Choose **Account → Cloud pages**, select a local page and click **Upload page**. QuestBook first saves a one-page backup in `~/.irlquestbook/upload-backups/`. The copy includes quests, connections, tasks, rewards and their progress. Your guest profile, total XP and other pages stay on the device. The local and cloud copies are independent.

Uploads start private. Repeating an upload keeps one copy. **Pin** moves a page to the top of your own cloud list. Each page shows your role.

| Role | Available actions |
|---|---|
| Owner | Edit the page, update progress, post and moderate comments, and manage invitations, roles and links. Transfer ownership or delete through the API. |
| Editor | Edit the map, quests, assignments and progress. Post and remove their own comments. |
| Commenter | Browse the map, read discussions, post and remove their own comments |
| Viewer | Browse the map, inspect quests and read comments |

Choose **Open** to track progress. On desktop, use **Edit map** to change the layout, edit quests or select **Assigned to me**. **Save changes** publishes the draft. Switch back with **Progress**. On servers supporting collaboration, the editor checks for changes every six seconds. A move and another person?s completion can merge into one draft. Review the merged draft and save it. If two people change the same field, revert the overlapping change or choose **Discard draft and reload**. Reloading discards all unsaved edits after confirmation.

### Comments and notifications

Open **Comments** at the bottom of a cloud page to see the latest page and quest discussions together. Post there to comment on the whole page. For a specific quest, switch to **Progress**, select the quest and choose **Quest comments**. A comment can contain up to 2,000 characters of plain text. The author's display name and posting time appear with the comment. People with a valid page link can read discussions, so keep sensitive details out of them.

**Cloud pages** and the open page show unread counts for your account. Choose **Mark shown as read** to clear the notifications for the displayed batch of up to 30 comments. Use **Older** and **Newer** to browse. Your own posts never count as unread. Notifications stay in the desktop app.

Comments are independent of map revisions, rewards and undo. The page owner can delete any comment. Authors can delete their own while they have permission to comment. Removing a quest leaves its discussion in the page timeline under **Removed quest**. Deleting a page or account removes its associated comments. Servers predating V10 hide discussion controls.

### Collaborative undo and redo

In **Edit map**, use the arrows next to the tools or press Ctrl+Z / Cmd+Z to undo a saved change from this window. Redo with Ctrl+Y or Ctrl+Shift+Z on Windows, or Cmd+Shift+Z on macOS. Save a pending draft first. Undo targets your own saved edits and progress actions. A claim is final. An overlapping change can block undo. Closing the window clears its history.

The desktop posts a unique operation ID with each change to `/api/v1/me/pages/{id}/operations`. An identical retry returns the current page without applying the change twice. Each page retains inverse data for the latest 100 revisions. The `/changes?after={revision}` endpoint returns ordered changes and a personalized snapshot when the version changes. The snapshot covers missing history and writes from older clients. When a server lacks collaboration support, the desktop uses the previous save API and hides shared undo and redo.

### Cooperative progress

Open a cloud quest in the desktop app. Signed-in owners and editors can complete an unlocked quest or check individual tasks. These actions save immediately. Open pages check the current revision every six seconds. The **Activity** view shows members up to 20 recent events.

- **Only the person who completes the quest can claim its rewards.** For a checklist, this is whoever checks the final outstanding task. Assignment and earlier contributions do not grant rewards. The recipient sees light blue while rewards remain. Everyone else sees green and no claim controls. Quests without rewards go straight to green.
- The first reward claim locks completion for everyone. Before any claim an editor can reopen the quest. The next person to complete it becomes the recipient. Cloud XP goes to that person's account once per claimed reward and stays separate from guest XP.
- Quest details show **You** to the completer and their display name to others, including signed-in link recipients. An account without a display name appears as **Member**. Guest and historical completions without a recorded account appear as **Anonymous**. A local guest can claim locally. Uploading that page never transfers the guest's rewards to a cloud account.
- An unclaimed anonymous completion can be reopened and completed again. If a reward was already claimed before upload, the completion stays locked and no cloud user can claim the remaining historical rewards.

### Share a cloud page

Sign in and choose **Share** under **Account → Cloud pages**, or hover over a page in the sidebar and click **Share page**. The sidebar asks before uploading a local-only page. If a cloud copy exists, sharing applies to its saved revision. A server that omits the caller's role opens pages read-only.

- **Invite people** by entering their verified sign-in email and selecting a role. Invitations appear in the recipient's **Cloud pages** after refresh and expire in 14 days. No email is sent. The recipient must accept before the page appears in their library. Owners can cancel pending invitations, change roles or remove members.
- **Create link** makes a single desktop share link for 1, 7 or 30 days. Copy it before closing the dialog. Only a hash is stored on the server. **Replace link** immediately invalidates the previous link. **Revoke** disables link access while preserving memberships.
- **Open a link** by signing in on the same server and pasting it into **Account → Cloud pages → Open link**. Existing `/share.html#…` links can still be pasted here. New `questbook://` links are for copying into the app. Opening a link does not grant permanent membership.


Links can be forwarded. Removing a member leaves any share link active, so revoke or replace it too if that person has the URL. Transferring ownership cancels pending invitations and links. Previously downloaded copies remain available. See [sharing checks](docs/development.md#test-page-permissions).

In the detail panel, **Previous quest** and **Next quest** appear when there is exactly one connection in that direction. You can preview locked quests without completing anything. Choose ambiguous paths on the map.

Drag a quest to move it in normal mode or with the edit pointer. Right-click a marker to open its details, complete or reopen a manual quest, or claim rewards individually or together. Checklist changes are available only in the detail panel.

To correct an accidental completion, select **Undo completion** or uncheck a task. This locks dependent quests again until their prerequisites are met. Claiming even one reward on a quest blocks undo for that quest.

## Create your first quest

Right-drag to pan in either mode. A quick right-click opens a menu. Scroll over the map to zoom around the pointer, or use the percentage button beside the crosshair to zoom around the center from 50% to 200% in 25% steps. **Home** resets the camera. Each page remembers its view until you close the app.

Left-drag empty space to select quests whose centers fall inside the box. With the pointer tool, drag any selected quest to move the group. Copy the selection with **Ctrl+C** (**Command+C** on Mac), or press **Delete** or **Backspace** to review a deletion prompt. Click empty space or press **Escape** to clear the selection. A single click with the plus tool still creates a quest.

Right-click empty space to enter or exit edit mode. Hover over a quest to highlight it, or over a connector to highlight its entire questline. Hold the left mouse button on a connector and drag to move all connected quests together in either mode. Branches and shared prerequisites move with the group. With the trash tool selected, a click removes the connector and a drag moves the group.

The bottom-right controls work in both modes. **Crosshair** centers and fits the questline containing the marker nearest the middle of the screen. **Grid** arranges each questline from its root and saves the new positions while keeping your current pan and zoom. Move the root before formatting to choose where a chain starts. Overlapping roots are separated. Straight chains run at 45° and wider branches fan out. Press **Home** to restore the original camera scale and position.

1. Select the pencil to edit. Choose the plus tool and click empty space to add a quest.
2. Choose the pointer. Click the quest to edit its name, description, tasks or rewards. Drag it to move it.
3. To require A before B, choose Connect and click A then B. Escape cancels a pending connection. The trash tool removes a quest or an edge.
4. Leave edit mode to complete tasks or use **Complete quest** for a quest without subtasks. Finishing a quest unlocks its dependents. Claiming rewards is optional. Each XP reward pays once.

In normal mode, drag a page name in the sidebar and drop it above or below another page. The highlighted line shows where it will land. The app saves the new order and keeps your current page open. In edit mode, dragging in a page name selects text.

### Undo and redo

In edit mode, use the two arrows beside the four editing tools or the following shortcuts.

| Action | Windows | macOS |
|---|---|---|
| Undo | Ctrl+Z | Command+Z |
| Redo | Ctrl+Y or Ctrl+Shift+Z | Command+Shift+Z |

The editor remembers up to 50 steps across pages until you leave edit mode. Each drag, paste, group deletion or auto-format counts as one step. Closing a quest editor groups its changes into one step. Page additions, imports, renames and deletions also support undo. Making a new edit after undo clears redo. While typing, the shortcuts control the text field. Camera movements, quest completion and reward claims stay outside edit history.

## Copy quests and reuse pages

The **Quest colors** legend stays in the bottom-left corner of the map. Select its **ⓘ** icon for a quick guide.

Hover over a quest to copy just that quest, or hover over a connector to copy the entire highlighted questline. Press **Ctrl+C**, point to a destination on this page or another page, then press **Ctrl+V**. On macOS, use **Command+C** and **Command+V**. The copy stays available until you copy another selection or close the app.

Enter edit mode to see **Add Page** and **Import Page** below the scrolling page list. To save a reusable template, right-click empty space on the map and choose **Save page template...**. To import a page, select **Import Page** and open a template JSON file or an existing `questbook.json`. If the book has several pages, choose one. The app adds it as a new page.

Copies and imports keep quest descriptions, tasks, rewards and connections between the copied quests. A quest copied alone starts without prerequisites. Each copy starts with unchecked tasks, incomplete quests and unclaimed rewards. Your XP stays the same.

Use **Save page template...** to share an independent copy offline. For collaboration, [share a cloud page](#share-a-cloud-page).

### Editing and import limits

| Resource | Maximum |
|---|---:|
| Import file size | 5 MB (5,000,000 bytes) |
| Pages per imported book | 100 |
| Quests across an imported file | 5,000 |
| Quests per page | 1,000 |
| Prerequisites per quest | 50 |
| Subtasks per quest | 100 |
| Rewards per quest, including XP rewards | 50 |
| Page, quest, subtask or reward name | 150 characters |
| Quest description | 10,000 characters |
| XP per reward | 100,000 |
| JSON nesting depth, counting the root | 32 levels |
| JSON values per imported file | 250,000 |
| JSON field name length | 128 UTF-16 code units |

**Import Page** checks the entire file before offering a page chooser. Duplicate JSON field names are rejected. If a book exceeds a file limit, export just the desired page and check that it fits the limits.

The editor enforces the per-page, per-quest, text and XP limits. Removing a subtask or reward frees a slot. A paste that exceeds a limit is rejected in full. Older local saves still open so you can shorten text or remove excess items without losing progress.

## Saves and recovery

Version 3 keeps quest IDs and adds permanent IDs for pages, subtasks and rewards. Opening a valid version 1 or 2 book creates a byte-for-byte backup beside the save named `questbook.json.v1-<uuid>.bak` or `questbook.json.v2-<uuid>.bak`. The app writes the upgrade to a temporary file, reopens and validates it, then atomically replaces the original. Migration runs once. Importing a book as a template leaves its source file alone. Templates exclude the profile and give copied content fresh IDs and progress.

Earlier builds cannot open version 3 saves. Keep the backup if you may need to return to an older build. With the app closed, preserve the current file separately and copy the desired backup to `questbook.json`. The current build will upgrade it again on launch. See [Windows recovery steps](docs/development.md#recover-a-guest-book).

The app stores a single book per user at `~/.irlquestbook/questbook.json` (Windows `$HOME\.irlquestbook\questbook.json`). Keep only one copy of the app open for that book. Changed data is saved about every two seconds and flushed on normal window close. Use the window close button before ending a terminal session.

If a save cannot be read, startup stops before autosave starts. Close the app, copy the file to a safe location and restore a known-good backup. To start over while keeping the damaged file, rename it to a unique backup name and reopen the app. If writing fails, check free space and folder permissions. Cancel closing to retry without discarding changes.

For an isolated demonstration, run `mvn -pl desktop -am -Prun-desktop -DskipTests package "-Djavafx.args=--demo"`. Demo changes are discarded.

## Verify and package

Run `mvn clean verify` in the activated environment. CI verifies the full build and desktop startup on Windows and checks backend and shared separately on Linux. JavaFX editor tests require a Windows desktop toolkit. Data tests use temporary directories.

Build the Windows application image from an activated PowerShell session. The script cleans `target`, runs tests, links a runtime, builds the image and checks demo startup.

```powershell
.\scripts\package-windows.ps1
.\target\release\IRLQuestBook\IRLQuestBook.exe
```

Distribute the **entire IRLQuestBook folder** or a per-user MSI. The application image includes Java and JavaFX. The Maven JAR alone is not a desktop release. After checking the image, put WiX 3.14.1 tools (candle.exe and light.exe) on PATH and run the following command without cleaning the build.

```powershell
.\scripts\package-windows.ps1 -Installer
```

The MSI appears in `target\release`. On a clean Windows machine, install it, launch from the Start menu, create two connected quests, complete the first and reopen the app. Check that the second is available and that a claimed reward cannot pay again. Copy release artifacts elsewhere before the next clean build.

## Contributing

Include focused regression tests for behavior changes. Keep graph validation in Page, quest progression in Quest and save-format changes in BookData. Update the schema version and plan migration before changing persisted fields.
