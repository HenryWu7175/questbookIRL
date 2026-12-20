"""Check a tagged staging revision before changing traffic. Never transmit tokens to arbitrary URLs."""
import argparse
import base64
from datetime import datetime
import hashlib
import http.server
import secrets
import time
import urllib.parse
import webbrowser
import json
import re
import subprocess
import sys
import urllib.error
import urllib.request
import uuid

SERVICE = "questbook-staging"
GCLOUD = "gcloud.cmd" if sys.platform == "win32" else "gcloud"


def wait_for_turn(build_id):
    """Order releases by creation time, even when a later build finishes its tests first."""
    deadline = time.monotonic() + 600
    while True:
        builds = json.loads(subprocess.check_output([
            GCLOUD, "builds", "list", "--project=questbookirl", "--region=us-central1",
            "--limit=100", "--format=json(id,createTime,status,substitutions._DEPLOY)",
        ], text=True))
        def order(build):
            return (datetime.fromisoformat(build["createTime"].replace("Z", "+00:00")), build["id"])
        current = next((build for build in builds if build["id"] == build_id), None)
        if not current:
            raise RuntimeError("Cannot establish the release order")
        if not any(order(build) < order(current)
                   and build.get("substitutions", {}).get("_DEPLOY") == "true"
                   and build["status"] in ("QUEUED", "WORKING", "PENDING")
                   for build in builds):
            return
        if time.monotonic() >= deadline:
            raise TimeoutError("A previous release is still running")
        print("Waiting for earlier staging builds", flush=True)
        time.sleep(15)


def run(*args):
    return subprocess.check_output(
        [GCLOUD, "run", "services", *args, "--project=questbookirl", "--region=us-central1", "--quiet"],
        text=True,
    )


class NoRedirect(urllib.request.HTTPRedirectHandler):
    """Reject redirects so that the bearer token stays on the selected revision."""

    def redirect_request(self, *args):
        return None


def login(url):
    """Use the same one-time browser handoff as the desktop, without printing credentials."""
    if not re.fullmatch(r"https://[a-z0-9.-]+\.run\.app", url):
        raise ValueError("Unexpected portal origin")
    state, verifier = secrets.token_urlsafe(32), secrets.token_urlsafe(32)
    challenge = base64.urlsafe_b64encode(hashlib.sha256(verifier.encode()).digest()).decode().rstrip("=")
    codes = []

    class Callback(http.server.BaseHTTPRequestHandler):
        def log_message(self, *args):
            pass

        def do_GET(self):
            fields = urllib.parse.parse_qs(urllib.parse.urlsplit(self.path).query)
            if fields.get("state") != [state] or not fields.get("code"):
                self.send_error(403)
                return
            codes.append(fields["code"][0])
            self.send_response(200)
            self.end_headers()
            self.wfile.write(b"Return to the release terminal.")

    with http.server.HTTPServer(("127.0.0.1", 0), Callback) as server:
        server.timeout = 1
        port = server.server_port
        if not webbrowser.open(f"{url}/account/index.html#action=SIGN_IN&state={state}&challenge={challenge}&port={port}"):
            raise RuntimeError("Run promotion on a computer with a browser.")
        deadline = time.monotonic() + 300
        while not codes and time.monotonic() < deadline:
            server.handle_request()
    if not codes:
        raise TimeoutError("Sign-in expired.")
    body = json.dumps({"code": codes[0], "verifier": verifier, "device": "Staging release"}).encode()
    request = urllib.request.Request(url + "/api/v1/exchange", body, {"Content-Type": "application/json"})
    with urllib.request.build_opener(NoRedirect).open(request, timeout=35) as response:
        return json.load(response)["token"]


def logout(url, token):
    request = urllib.request.Request(url + "/api/v1/me/session", headers={"Authorization": "Bearer " + token}, method="DELETE")
    with urllib.request.build_opener(NoRedirect).open(request, timeout=35):
        pass


def probe(url, route, expected, token=None):
    if not re.fullmatch(r"https://[a-z0-9.-]+\.run\.app", url):
        raise ValueError("Expected a Cloud Run service URL")
    headers = {"Authorization": "Bearer " + token} if token else {}
    request = urllib.request.Request(url + "/api/v1/" + route, headers=headers)
    try:
        with urllib.request.build_opener(NoRedirect).open(request, timeout=35) as response:
            status = response.status
            data = json.load(response)
    except urllib.error.HTTPError as error:
        status, data = error.code, {}
    if status != expected:
        raise RuntimeError(f"{route} returned {status}, expected {expected}")
    return data


def check(url, token=None):
    if probe(url, "health", 200).get("status") != "UP":
        raise RuntimeError("Unhealthy database")
    probe(url, "me", 401)
    probe(url, "me", 401, "invalid")
    probe(url, "pages", 401)
    probe(url, "me/pages", 401)
    if token is not None:
        if not token:
            raise ValueError("Complete portal sign-in")
        uuid.UUID(probe(url, "me", 200, token)["id"])


def check_portal(url):
    """Check public browser configuration and assets without a CI account or TOTP seed."""
    config = probe(url, "portal", 200)
    if config.get("projectId") != "questbookirl" or not config.get("apiKey"):
        raise RuntimeError("Missing staging portal configuration")
    for asset, content_type in (("index.html", "text/html"), ("portal.js", "javascript"),
                                ("portal.css", "text/css")):
        with urllib.request.build_opener(NoRedirect).open(
                url + "/account/" + asset, timeout=35) as response:
            if (response.status != 200 or content_type not in response.headers.get_content_type()
                    or not response.read(1)):
                raise RuntimeError(f"Invalid portal asset: {asset}")


def switch(revision):
    run("update-traffic", SERVICE, "--to-revisions=" + revision + "=100")


def release(action, revision):
    if not re.fullmatch(SERVICE + r"-r[a-f0-9-]{12}", revision):
        raise ValueError("Unexpected staging revision")
    state = json.loads(run("describe", SERVICE, "--format=json"))["status"]
    targets = state["traffic"]
    tagged = next(t["url"] for t in targets if t.get("revisionName") == revision and t.get("url"))
    token = login(tagged) if action == "promote" else None
    try:
        rollout(state, targets, action, revision, tagged, token)
    finally:
        if token:
            logout(tagged, token)


def rollout(state, targets, action, revision, tagged, token):
    check(tagged, token)
    if action == "auto":
        if state.get("latestReadyRevisionName") != revision:
            raise RuntimeError("A different revision is ready, refusing stale promotion")
        check_portal(tagged)
    print(f"Checked {revision} at {tagged}")
    if action == "check":
        return
    # Refuse to replace an existing traffic split. Operators serialize releases.
    previous = next((t["revisionName"] for t in targets if t.get("percent") == 100), None)
    if not previous:
        raise RuntimeError("Expected one serving revision, refusing to overwrite a traffic split")
    if previous != revision:
        print("Previous revision:", previous)
        switch(revision)
    try:
        check(state["url"], token)
        if action == "auto":
            check_portal(state["url"])
    except Exception:
        if previous != revision:
            switch(previous)
            check(state["url"])
            print("Restored", previous)
        raise
    print("Serving", revision)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=["check", "promote", "rollback", "auto", "wait"])
    parser.add_argument("revision")
    args = parser.parse_args()
    if args.action == "wait":
        wait_for_turn(args.revision)
    else:
        release(args.action, args.revision)
