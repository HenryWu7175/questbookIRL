# Render the portal's actual markup and styles without loading any provider or API code.
param([switch]$NoOpen)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$portal = Join-Path $root 'backend/src/main/resources/static/account'
$template = Get-Content -LiteralPath (Join-Path $portal 'index.html') -Raw -Encoding UTF8
$styles = Get-Content -LiteralPath (Join-Path $portal 'portal.css') -Raw -Encoding UTF8
$main = [regex]::Match($template, '(?s)<main>.*?</main>').Value
if (!$main) { throw 'Missing portal layout.' }
$preview = @"
<!doctype html><html lang="en"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; form-action 'none'; base-uri 'none'">
<title>QuestBook | Offline portal preview</title>
<style>$styles
[hidden]{display:none}footer{font-weight:600} #restart{margin-top:12px}
</style></head><body>$main
<script>
const get = id => document.getElementById(id);
const signup = location.hash === '#register';
const statusLine = get('status');
document.querySelector('footer').textContent = 'Offline preview only. No accounts, emails or sessions are created.';
get('email').value = 'reader@example.org';
get('password').value = 'preview';
get('email').disabled = get('password').disabled = true;
get('identity').hidden = false;
get('title').textContent = signup ? 'Create your account' : 'Sign in';
get('description').hidden = true;
get('emailAction').textContent = signup ? 'Create account with email' : 'Continue with email';
statusLine.textContent = '';
const toggle = document.createElement('button');
toggle.id = 'restart';
toggle.className = 'secondary';
toggle.textContent = signup ? 'Preview sign in' : 'Preview registration';
toggle.onclick = () => {location.hash = signup ? 'signin' : 'register'; location.reload();};
document.querySelector('main').append(toggle);
function next() {
    get('identity').hidden = true;
    get('steps').classList.add('active');
    get('title').textContent = signup ? 'Set up your authenticator' : 'Verify your identity';
    get('factor').hidden = false;
    statusLine.textContent = 'Preview code: 123456';
    get('code').autocomplete = 'off';
    get('code').focus();
}
get('identity').onsubmit = event => {event.preventDefault(); next();};
get('factor').onsubmit = event => {
    event.preventDefault();
    if(get('code').value !== '123456') {
        get('code').value = '';
        statusLine.textContent = 'Incorrect preview code. Try 123456.';
        return;
    }
    get('factor').hidden = true;
    get('title').textContent = 'Preview complete';
    statusLine.textContent = '';
};
</script></body></html>
"@
$directory = New-Item -ItemType Directory -Force -Path (Join-Path $root '.venv')
$outputFile = Join-Path $directory.FullName 'portal-preview.html'
Set-Content -LiteralPath $outputFile -Value $preview -Encoding UTF8
Write-Output $outputFile
if (!$NoOpen) { Invoke-Item -LiteralPath $outputFile }
