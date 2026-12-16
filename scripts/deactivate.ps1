$local = Join-Path (Split-Path -Parent $PSScriptRoot) '.venv'
if ($env:QUESTBOOK_ENV -ne $local) { return }
if (!$global:QuestBookPreviousEnvironment) {
    throw 'This shell inherited its environment. Deactivate in the original PowerShell session.'
}
foreach ($entry in $global:QuestBookPreviousEnvironment.GetEnumerator()) {
    [Environment]::SetEnvironmentVariable($entry.Key, $entry.Value, 'Process')
}
Remove-Variable -Name QuestBookPreviousEnvironment -Scope Global
Remove-Item Env:QUESTBOOK_ENV
