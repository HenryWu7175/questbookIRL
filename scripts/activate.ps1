$local = Join-Path (Split-Path -Parent $PSScriptRoot) '.venv'
if ($env:QUESTBOOK_ENV -eq $local) { return }
if ($env:QUESTBOOK_ENV) { throw 'Deactivate the other QuestBook environment first.' }
if (!(Test-Path -LiteralPath "$local\jdk-21\bin\javac.exe")) {
    throw 'Run .\scripts\setup-dev.ps1 first.'
}

$global:QuestBookPreviousEnvironment = @{}
foreach ($key in 'JAVA_HOME','MAVEN_USER_HOME','MAVEN_OPTS','Path') {
    $global:QuestBookPreviousEnvironment[$key] = [Environment]::GetEnvironmentVariable($key)
}
$env:QUESTBOOK_ENV = $local
$env:JAVA_HOME = "$local\jdk-21"
$env:MAVEN_USER_HOME = "$local\maven"
$env:MAVEN_OPTS = "$env:MAVEN_OPTS `"-Dmaven.repo.local=$local\repository`""
$env:Path = "$local\jdk-21\bin;$local;$env:Path"
