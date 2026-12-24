# Windows x64. Keep downloads, extracted tools and dependencies in this checkout.
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$local = Join-Path $root '.venv'
$jdk = Join-Path $local 'jdk-21'
$archive = Join-Path $local 'jdk.zip'
$url = 'https://github.com/adoptium/temurin21-binaries/releases/download/jdk-21.0.13.1%2B2/OpenJDK21U-jdk_x64_windows_hotspot_21.0.13.1_2.zip'
$sha256 = 'bbebea1469996b276683c9299c227b294f85c847039c82633218186a4ad4fbf2'

New-Item -ItemType Directory -Force -Path $local | Out-Null
if (!(Test-Path -LiteralPath "$jdk\bin\javac.exe")) {
    if (!(Test-Path -LiteralPath $archive) -or (Get-FileHash -LiteralPath $archive).Hash -ne $sha256) {
        curl.exe --fail --location --retry 3 --output $archive $url
        if ($LASTEXITCODE) { throw 'JDK download failed.' }
    }
    if ((Get-FileHash -LiteralPath $archive).Hash -ne $sha256) {
        throw 'JDK checksum mismatch. Archive was not extracted.'
    }
    New-Item -ItemType Directory -Force -Path $jdk | Out-Null
    tar.exe -xf $archive -C $jdk --strip-components 1
    if ($LASTEXITCODE) { throw 'JDK extraction failed.' }
    Remove-Item -LiteralPath $archive
}

Copy-Item -LiteralPath "$PSScriptRoot\activate.ps1","$PSScriptRoot\deactivate.ps1" -Destination $local
Set-Content -LiteralPath "$local\mvn.cmd" -Encoding Ascii -Value '@"%~dp0..\mvnw.cmd" %*'

$alreadyActive = $env:QUESTBOOK_ENV -eq $local
Push-Location -LiteralPath $root
try {
    & "$local\activate.ps1"
    & "$local\mvn.cmd" --version
    if ($LASTEXITCODE) { throw 'Maven Wrapper startup failed.' }
    & "$local\mvn.cmd" -B -ntp -pl desktop -am verify
    if ($LASTEXITCODE) { throw 'Maven verification failed.' }
} finally {
    Pop-Location
    if (!$alreadyActive -and $env:QUESTBOOK_ENV -eq $local) {
        & "$local\deactivate.ps1"
    }
}
Write-Host 'Ready. Run .\.venv\activate.ps1 from the project root.'
