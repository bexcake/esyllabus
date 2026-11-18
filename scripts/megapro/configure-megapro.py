#!/usr/bin/env python3
"""Configure the existing production .env; never print secrets or restart services."""
import copy
import datetime
import getpass
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import uuid
import warnings


SETTINGS = {
    "MEGAPRO_ENABLED": "false",
    "MEGAPRO_DB_ENABLED": "true",
    "MEGAPRO_SYNC_ENABLED": "true",
    "MEGAPRO_DEMO_DATA_ENABLED": "false",
    "MEGAPRO_DB_SYNC_ON_STARTUP": "true",
    "MEGAPRO_DB_URL": (
        "jdbc:sqlserver://10.1.18.14:1433;databaseName=books;encrypt=true;"
        "trustServerCertificate=true;applicationIntent=ReadOnly;"
        "loginTimeout=5;socketTimeout=30000"
    ),
    "MEGAPRO_DB_USER": "esyllabus_reader",
    "MEGAPRO_DB_QUERY": "SELECT external_id, marc_record, fallback_title FROM dbo.esyllabus_books",
}
BEGIN = "# BEGIN ESYLLABUS MEGAPRO CONNECTION"
END = "# END ESYLLABUS MEGAPRO CONNECTION"


class SetupError(Exception):
    pass


def run_checked(command, cwd):
    # Compose diagnostics may contain credentials; never relay raw stdout/stderr.
    result = subprocess.run(command, cwd=str(cwd), stdout=subprocess.PIPE,
                            stderr=subprocess.PIPE, encoding="utf-8", timeout=60)
    if result.returncode:
        raise SetupError("Docker command failed; raw output withheld to protect secrets. .env was not changed.")
    return result.stdout


def compose_command(app_dir, project, env_path):
    return ["docker", "compose", "-p", project, "-f", str(app_dir / "docker-compose.prod.yml"),
            "--env-file", str(env_path)]


def read_config(app_dir, project, env_path):
    return json.loads(run_checked(compose_command(app_dir, project, env_path)
                                  + ["config", "--format", "json"], app_dir))


def render_env(original, values):
    # Keep existing dotenv text (including unrelated multiline values) intact.
    # An existing block is replaced only if it is exactly the block we generate.
    if BEGIN in original or END in original:
        if original.count(BEGIN) != 1 or original.count(END) != 1:
            raise SetupError("Ambiguous managed block; .env was not changed.")
        start = original.index(BEGIN)
        finish = original.index(END) + len(END)
        previous = original[start:finish]
        if not previous.startswith(BEGIN + "\n") or finish < start:
            raise SetupError("Invalid managed block; .env was not changed.")
        middle = previous.splitlines()[1:-1]
        expected_keys = set(values)
        actual_keys = [line.split("=", 1)[0] for line in middle]
        if len(actual_keys) != len(expected_keys) or set(actual_keys) != expected_keys:
            raise SetupError("Edited managed block; .env was not changed.")
        # Generated values are JSON strings with Compose's literal-dollar escape.
        for line in middle:
            json.loads(line.split("=", 1)[1])
        if start and original[start - 1] != "\n":
            raise SetupError("Managed block is not on its own line; .env was not changed.")
        if original[finish:].strip():
            raise SetupError("Managed block is not last; review .env before rerunning.")
        original = original[:start]
    lines = [BEGIN]
    for key, value in values.items():
        encoded = json.dumps(value, ensure_ascii=False).replace("$", "$$")
        lines.append(key + "=" + encoded)
    lines.append(END)
    return original.rstrip("\r\n") + "\n\n" + "\n".join(lines) + "\n"


def validate_change(before, after, values):
    actual = after["services"]["app"]["environment"]
    # Compose's serialized model escapes dollars for later reuse as Compose input.
    # Versions may emit either raw or escaped values. Check dotenv parsing below too.
    if any(actual.get(key) not in (value, value.replace("$", "$$")) for key, value in values.items()):
        raise SetupError("Compose did not preserve the requested values exactly; .env was not changed.")
    left, right = copy.deepcopy(before), copy.deepcopy(after)
    for config in (left, right):
        for key in values:
            config["services"]["app"]["environment"].pop(key, None)
    if left != right:
        raise SetupError("Other Compose settings would change; .env was not changed.")


def validate_interpolation(app_dir, project, env_path, values):
    output = run_checked(compose_command(app_dir, project, env_path)
                         + ["config", "--environment"], app_dir)
    parsed = dict(line.split("=", 1) for line in output.splitlines() if "=" in line)
    if any(parsed.get(key) != value for key, value in values.items()):
        raise SetupError("Compose dotenv parsing changed a value; .env was not changed.")


def configure(app_dir, backup_root, project, password):
    env_path = app_dir / ".env"
    if env_path.is_symlink() or not env_path.is_file():
        raise SetupError("Expected a regular .env file in the existing deployment.")
    original = env_path.read_bytes()
    metadata = env_path.stat()
    before = read_config(app_dir, project, env_path)
    values = dict(SETTINGS, MEGAPRO_DB_PASSWORD=password)
    updated = render_env(original.decode("utf-8"), values).encode("utf-8")
    descriptor, temporary = tempfile.mkstemp(prefix=".megapro-env-", dir=str(app_dir))
    candidate = Path(temporary)
    try:
        with os.fdopen(descriptor, "wb") as stream:
            stream.write(updated)
            stream.flush()
            os.fsync(stream.fileno())
        after = read_config(app_dir, project, candidate)
        validate_change(before, after, values)
        validate_interpolation(app_dir, project, candidate, values)
        stamp = datetime.datetime.now(datetime.timezone.utc).strftime("%Y%m%dT%H%M%SZ")
        backup = backup_root / ("megapro-config-" + stamp + "-" + uuid.uuid4().hex[:8])
        backup.mkdir(parents=True, mode=0o700)
        with (backup / "env.backup").open("xb") as stream:
            os.chmod(str(backup / "env.backup"), 0o600)
            stream.write(original)
            stream.flush()
            os.fsync(stream.fileno())
        if env_path.is_symlink() or env_path.read_bytes() != original:
            raise SetupError(".env changed during setup; application configuration was not replaced.")
        os.chown(str(candidate), metadata.st_uid, metadata.st_gid)
        os.chmod(str(candidate), 0o600)
        os.replace(str(candidate), str(env_path))
        return backup
    finally:
        if candidate.exists():
            candidate.unlink()


def main():
    if os.name != "posix" or os.geteuid() != 0:
        raise SetupError("Run on the Linux application server: sudo python3 /tmp/configure-megapro.py")
    os.umask(0o077)
    app_dir = Path("/opt/esyllabus").resolve(strict=True)
    if not (app_dir / "docker-compose.prod.yml").is_file():
        raise SetupError("Existing production deployment was not found.")
    # Read only identity/state, never inspect container environment variables.
    project = run_checked(["docker", "inspect", "-f",
                           '{{index .Config.Labels "com.docker.compose.project"}}',
                           "esyllabus-app"], app_dir).strip()
    if not re.fullmatch(r"[a-z0-9][a-z0-9_-]*", project):
        raise SetupError("Could not identify the existing Compose project.")
    for name, service in (("esyllabus-app", "app"), ("esyllabus-postgres", "postgres")):
        identity = run_checked(["docker", "inspect", "-f",
                                '{{index .Config.Labels "com.docker.compose.project"}}|'
                                '{{index .Config.Labels "com.docker.compose.service"}}|{{.State.Running}}',
                                name], app_dir).strip()
        if identity != project + "|" + service + "|true":
            raise SetupError("Existing application/database container identity check failed.")
    # Refuse fallback input that could echo the password into logs or history.
    with open("/dev/tty", "w", encoding="utf-8") as terminal:
        if not terminal.isatty():
            raise SetupError("An interactive SSH terminal is required.")
        with warnings.catch_warnings():
            warnings.simplefilter("error", getpass.GetPassWarning)
            password = getpass.getpass("SQL password for esyllabus_reader (hidden): ", stream=terminal)
            confirmation = getpass.getpass("Repeat SQL password (hidden): ", stream=terminal)
    if not password or password != confirmation or any(ord(c) < 32 or ord(c) == 127 for c in password):
        raise SetupError("Passwords differ, are empty, or contain control characters. .env was not changed.")
    backup = configure(app_dir, Path("/root/esyllabus-backups"), project, password)
    print("MEGAPRO_CONFIG_READY")
    print("Compose project: " + project)
    print("Protected previous configuration: " + str(backup / "env.backup"))
    print("Password was not printed. Services have not been restarted.")
    print("Next: recreate only the app service and verify the MegaPro import.")


if __name__ == "__main__":
    try:
        main()
    except (KeyboardInterrupt, EOFError):
        print("Setup interrupted. Check for MEGAPRO_CONFIG_READY before restarting.", file=sys.stderr)
        sys.exit(1)
    except SetupError as error:
        print(str(error), file=sys.stderr)
        sys.exit(1)
    except Exception as error:
        # Exception messages from parsing/Compose can embed secrets.
        print("Setup stopped (" + type(error).__name__ + "). Details withheld to protect secrets.", file=sys.stderr)
        sys.exit(1)
