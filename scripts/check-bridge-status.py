#!/usr/bin/env python3
"""Exit 0 for a complete current snapshot, 2 while waiting, 1 on failure."""
import json
import sys

try:
    with open(sys.argv[1], encoding="utf-8") as stream:
        status = json.load(stream)
    state = status.get("state")
    if state in ("FAILED", "DISABLED"):
        raise ValueError("Bridge synchronization state: " + state)
    if state != "READY":
        sys.exit(2)
    for key in ("sourceUrl", "datasetVersion", "refreshedAt"):
        if not status.get(key):
            raise ValueError("Missing snapshot provenance: " + key)
    for key in ("schools", "programs", "employees", "disciplines"):
        if not isinstance(status.get(key), int) or status[key] <= 0:
            raise ValueError("Bridge snapshot has no " + key)
    print(json.dumps(status, ensure_ascii=False))
except (OSError, ValueError, TypeError) as error:
    print(str(error), file=sys.stderr)
    sys.exit(1)
