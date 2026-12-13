#!/usr/bin/env python3
"""Read the Bridge signing key from ENV_PROD and start the existing deployment."""

import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile


COMPOSE_CONFIG = """services:
  jwt-config:
    image: scratch
    environment:
      DU_JWT_SECRET: ${DU_JWT_SECRET:-}
      COMPOSE_DOLLAR_PROBE: ${COMPOSE_DOLLAR_PROBE}
"""


def read_signing_key(env_prod):
    if not env_prod.strip():
        raise ValueError("ENV_PROD is missing or empty")
    # GitLab supplies a path instead of the content for a File variable.
    if "\n" not in env_prod and "\r" not in env_prod and Path(env_prod).is_absolute():
        env_prod = Path(env_prod).read_text(encoding="utf-8-sig")

    # Use Compose's dotenv rules for quotes and comments and render only the needed key.
    # A separate environment variable must not override ENV_PROD during this read.
    docker_paths = {"PATH", "HOME", "DOCKER_CONFIG", "PROGRAMFILES", "PROGRAMW6432", "USERPROFILE", "SYSTEMROOT"}
    compose_env = {name: value for name, value in os.environ.items() if name.upper() in docker_paths}
    compose_env["COMPOSE_DOLLAR_PROBE"] = "$"
    with tempfile.TemporaryDirectory(prefix="esyllabus-ci-config-") as directory:
        env_path = Path(directory) / "production.env"
        env_path.write_text(env_prod.lstrip("\ufeff"), encoding="utf-8")
        rendered = subprocess.run(
            ["docker", "compose", "--env-file", str(env_path), "-f", "-", "config", "--format", "json"],
            input=COMPOSE_CONFIG, stdout=subprocess.PIPE, stderr=subprocess.PIPE, encoding="utf-8",
            env=compose_env, cwd=directory, timeout=20,
        )
    if rendered.returncode:
        raise ValueError("Docker Compose could not read ENV_PROD")
    environment = json.loads(rendered.stdout)["services"]["jwt-config"]["environment"]
    key = environment["DU_JWT_SECRET"]
    if not isinstance(key, str) or not key.strip() or any(c in key for c in "\r\n\0"):
        raise ValueError("ENV_PROD must contain a nonempty, single-line DU_JWT_SECRET")
    # Some Compose releases escape dollar signs when serializing the resolved model.
    if environment["COMPOSE_DOLLAR_PROBE"] == "$$":
        key = key.replace("$$", "$")
    elif environment["COMPOSE_DOLLAR_PROBE"] != "$":
        raise ValueError("Unexpected Compose interpolation result")
    return key


def main():
    try:
        key = read_signing_key(os.environ.get("ENV_PROD", ""))
    except (OSError, ValueError, KeyError, TypeError, subprocess.SubprocessError):
        # The dotenv parser may include credentials in error messages.
        sys.exit("Could not load DU_JWT_SECRET from ENV_PROD. Check the variable and dotenv syntax.")

    deploy_env = os.environ.copy()
    deploy_env.pop("ENV_PROD", None)
    deploy_env["DU_JWT_SECRET"] = key
    deploy_script = Path(__file__).with_name("deploy-production.sh").resolve()
    os.execvpe("bash", ["bash", str(deploy_script), *sys.argv[1:]], deploy_env)


if __name__ == "__main__":
    main()
