# Start the local development API with a project-specific PostgreSQL volume.
$ErrorActionPreference = 'Stop'
Push-Location (Split-Path -Parent $PSScriptRoot)
$previous = $env:QUESTBOOK_DB_PASSWORD
try {
    if (!(Get-Command docker -ErrorAction SilentlyContinue)) { throw 'Install Docker Desktop with Compose first.' }
    docker info --format '{{.ServerVersion}}' | Out-Null
    if ($LASTEXITCODE) { throw 'Start Docker Desktop in Linux container mode first.' }

    if (!$env:QUESTBOOK_DB_PASSWORD) {
        $path = Join-Path $PWD '.questbook-db-password'
        if (!(Test-Path -LiteralPath $path)) {
            New-Item -Path $path -ItemType File -Value ([guid]::NewGuid().ToString('N')) | Out-Null
        }
        $env:QUESTBOOK_DB_PASSWORD = [IO.File]::ReadAllText($path).Trim()
    }
    .\mvnw.cmd -B -ntp -pl backend -am package
    if ($LASTEXITCODE) { throw 'Backend build failed.' }
    docker compose up -d --wait postgres
    if ($LASTEXITCODE) { throw 'PostgreSQL did not start.' }
    $version = ([xml](Get-Content -Raw pom.xml)).project.version
    java -jar "backend/target/backend-$version.jar" --spring.profiles.active=local
    if ($LASTEXITCODE) { throw 'Backend exited with an error.' }
} finally {
    $env:QUESTBOOK_DB_PASSWORD = $previous
    Pop-Location
}
