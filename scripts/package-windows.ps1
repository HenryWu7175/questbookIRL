# Build the app image first. Pass -Installer after checking that image on Windows.
param([switch]$Installer)
$ErrorActionPreference = 'Stop'
Push-Location (Split-Path -Parent $PSScriptRoot)
try {
    $name = 'IRLQuestBook'
    $version = ([xml](Get-Content -Raw pom.xml)).project.version
    $image = "target\release\$name"
    if ($Installer) {
        if (!(Test-Path "$image\$name.exe")) { throw 'Build and check the app image first.' }
        if (!(Get-Command candle.exe -ErrorAction SilentlyContinue)) {
            throw 'Add the WiX 3 tools directory to this session PATH first.'
        }
        jpackage --type msi --name $name --app-version $version --app-image $image --dest target\release --win-per-user-install --win-menu --win-shortcut
    } else {
        .\mvnw.cmd -B -ntp -pl desktop -am clean verify -Plink-desktop
        if ($LASTEXITCODE) { throw 'Build or verification failed.' }
        jpackage --type app-image --name $name --app-version $version --runtime-image desktop\target\runtime --module irlquestbook/irlquestbook.App --dest target\release
        if ($LASTEXITCODE) { throw 'Packaging failed.' }
        $check = Start-Process -FilePath "$image\$name.exe" -ArgumentList '--check-startup' -WindowStyle Hidden -PassThru -Wait
        if ($check.ExitCode) { throw 'Packaged startup check failed.' }
    }
    if ($LASTEXITCODE) { throw 'Packaging failed.' }
} finally {
    Pop-Location
}
