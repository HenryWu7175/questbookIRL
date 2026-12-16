# IRLQuestBook

Organize tasks as quests on a map. Connect prerequisites, track subtasks and claim rewards as you finish work.

## Run on Windows

See [run.md](run.md) for the PowerShell walkthrough. On Windows x64, run setup once from the repository root. It downloads a checksum-verified Temurin JDK 21 and Maven 3.9.11 into the ignored `.venv` directory. The first build requires internet access, curl.exe and tar.exe.

```powershell
.\scripts\setup-dev.ps1
```

In each new PowerShell session, run these commands from the project root.

```powershell
.\.venv\activate.ps1
mvn javafx:run
```

Close the app and run `.\.venv\deactivate.ps1` to restore the previous session settings. With JDK 21 already configured, you can also use `.\mvnw.cmd javafx:run` on Windows or `sh ./mvnw javafx:run` on Linux and macOS. The Nix development shell provides the JDK and Maven.

## Try the example questline

Open **myquests** and click the red square. Follow the four connected quests to practice completing tasks, claiming rewards and adding your own quest. Gray means locked, red means available, light blue means rewards are waiting and green means finished. Quests without rewards turn green as soon as you complete them.

New books include the walkthrough. The first time you open a version 1 save, the app reuses an empty default page or adds one if missing. It leaves a populated default page alone. The next save uses version 2, so older builds cannot open it. You can delete the examples without them returning.

In the detail panel, **Previous quest** and **Next quest** appear when there is exactly one connection in that direction. You can preview locked quests without completing anything. Choose ambiguous paths on the map.

Drag a quest to move it in normal mode or with the edit pointer. Right-click a marker to open its details, complete or reopen a manual quest, or claim rewards individually or together. Checklist changes are available only in the detail panel.

To correct an accidental completion, select **Undo completion** or uncheck a task. This locks dependent quests again until their prerequisites are met. Claiming even one reward on a quest blocks undo for that quest.

## Create your first quest

Drag empty space to pan in any direction, with or without edit mode. Press **Home** to return to the original view. Each page remembers its view until you close the app. Panning never moves the saved quests. With the plus tool, click to create a quest or drag to pan.

Right-click empty space to enter or exit edit mode. Hover over a quest to highlight it, or over a connector to highlight its entire questline. Hold the left mouse button on a connector and drag to move all connected quests together in either mode. Branches and shared prerequisites move with the group. With the trash tool selected, a click removes the connector and a drag moves the group.

The bottom-right controls work in both modes. **Crosshair** centers and fits the questline containing the marker nearest the middle of the screen. **Grid** arranges each questline from its root and saves the new positions while keeping your current pan and zoom. Move the root before formatting to choose where a chain starts. Overlapping roots are separated. Straight chains run at 45° and wider branches fan out. Press **Home** to restore the original camera scale and position.

1. Select the pencil to edit. Choose the plus tool and click empty space to add a quest.
2. Choose the pointer. Click the quest to edit its name, description, tasks or rewards. Drag it to move it.
3. To require A before B, choose Connect and click A then B. Escape cancels a pending connection. The trash tool removes a quest or an edge.
4. Leave edit mode to complete tasks or use **Complete quest** for a quest without subtasks. Finishing a quest unlocks its dependents. Claiming rewards is optional. Each XP reward pays once.

## Saves and recovery

The app stores a single book per user at `~/.irlquestbook/questbook.json` (Windows `$HOME\.irlquestbook\questbook.json`). Keep only one copy of the app open for that book. Changed data is saved about every two seconds and flushed on normal window close. Use the window close button before ending a terminal session.

If a save cannot be read, startup stops before autosave starts. Close the app, copy the file to a safe location and restore a known-good backup. To start over while keeping the damaged file, rename it to a unique backup name and reopen the app. If writing fails, check free space and folder permissions. Cancel closing to retry without discarding changes.

For an isolated demonstration, run `mvn javafx:run "-Djavafx.args=--demo"`. Demo changes are discarded.

## Verify and package

Run `mvn clean verify` in the activated environment. CI runs the Maven Wrapper with JDK 21 on Windows. JavaFX editor tests require a Windows desktop toolkit. Data tests use temporary directories.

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
