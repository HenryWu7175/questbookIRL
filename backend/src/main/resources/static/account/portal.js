'use strict';
// Desktop handoff parameters stay in the fragment and never enter web access logs.
const params = new URLSearchParams(location.hash.slice(1));
history.replaceState(null, '', location.pathname);
const get = id => document.getElementById(id);
const mode = params.get('action');
const manage = ['PASSWORD', 'DELETE'].includes(mode);
const challenge = params.get('challenge');
const state = params.get('state');
const port = Number(params.get('port'));
let auth, bearer, enroll = false;

async function api(path, body) {
    const options = {cache: 'no-store', headers: {}};
    if (bearer) options.headers.Authorization = 'Bearer ' + bearer;
    if (body) {
        options.method = 'POST';
        options.headers['Content-Type'] = 'application/json';
        options.body = JSON.stringify(body);
    }
    const response = await fetch('/api/v1/' + path, options);
    if (!response.ok) throw new Error(String(response.status));
    return response.json();
}

function notice(text) { get('status').textContent = text; }
async function run(operation) {
    const buttons = document.querySelectorAll('button');
    buttons.forEach(button => button.disabled = true);
    notice('');
    try { await operation(); }
    catch (error) {
        if (error.message === '429') notice('Too many attempts. Wait five minutes before trying again.');
        else if (!get('factor').hidden) notice('Check your code. Wait for a new code if you just used one.');
        else notice('Could not continue. Check your account details and connection or reopen the portal.');
    } finally { buttons.forEach(button => button.disabled = false); }
}

async function done(result) {
    get('factor').remove();
    get('identity').remove();
    bearer = null;
    await auth.signOut();
    const callback = new URL('http://127.0.0.1:' + port + '/');
    callback.search = new URLSearchParams({state, code: result});
    location.replace(callback);
}

async function begin() {
    if (!Number.isInteger(port) || port < 1024 || port > 65535 ||
        ![challenge, state].every(value => /^[a-zA-Z0-9_-]{43}$/.test(value)) ||
        !['REGISTER', 'SIGN_IN', 'PASSWORD', 'DELETE'].includes(mode)) {
        notice('Open Account from the QuestBook desktop app to begin.');
        return;
    }
    const config = await api('portal');
    firebase.initializeApp(config);
    auth = firebase.auth();
    await auth.setPersistence(firebase.auth.Auth.Persistence.NONE);
    get('title').textContent = {REGISTER:'Create your account', SIGN_IN:'Sign in',
        PASSWORD:'Change password', DELETE:'Delete account'}[mode];
    if (manage) get('description').textContent = 'Sign in again to confirm this change to your current account.';
    if (mode === 'REGISTER') {
        get('password').autocomplete = 'new-password';
        get('emailAction').textContent = 'Create account with email';
        get('description').textContent = 'Verify your email, then set up Google Authenticator to finish creating your account.';
    }
    get('identity').hidden = false;
}

async function identify() {
    const method = mode === 'REGISTER' ? 'createUserWithEmailAndPassword' : 'signInWithEmailAndPassword';
    const result = await auth[method](get('email').value.trim(), get('password').value);
    get('password').value = '';
    if (!result.user.emailVerified) {
        await result.user.sendEmailVerification();
        return done('VERIFY');
    }
    bearer = await result.user.getIdToken();
    const info = await api('auth/start', {});
    enroll = Boolean(info.key);
    if (enroll && manage) throw new Error('wrong account');
    get('identity').hidden = true;
    get('steps').classList.add('active');
    get('title').textContent = enroll ? 'Set up your authenticator' : 'Verify your identity';
    get('description').textContent = enroll ? 'In Google Authenticator, tap + and scan this QR code. Enter the six-digit code below.' :
        'Enter the current six-digit code for ' + result.user.email + '.';
    if (enroll) {
        get('setup').hidden = false;
        get('qr').src = info.qr;
        get('secret').textContent = info.key;
    }
    if (mode === 'DELETE') {
        get('description').textContent += ' This permanently deletes your cloud account and cloud pages and signs out every device. Your local book is unaffected.';
        get('verify').textContent = 'Permanently delete my account';
    }
    if (mode === 'PASSWORD') {
        get('newLabel').hidden = false;
        get('newPassword').required = true;
        get('verify').textContent = 'Change password and sign out';
    }
    get('factor').hidden = false;
    get('code').focus();
}

async function confirmFactor() {
    const code = get('code').value;
    get('code').value = '';
    const result = await api('auth/confirm', {code, challenge, enroll,
        action: manage ? mode : null, proof: params.get('proof')});
    if (mode === 'PASSWORD') {
        try { await auth.currentUser.updatePassword(get('newPassword').value); }
        catch {
            get('factor').hidden = true;
            notice('Could not update the password. Sessions were closed. Sign in again to retry.');
            await auth.signOut();
            return;
        }
    }
    return done(result.code);
}

get('identity').onsubmit = event => { event.preventDefault(); run(identify); };
get('factor').onsubmit = event => { event.preventDefault(); run(confirmFactor); };
run(begin);
