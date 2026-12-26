"""Plan the XL API and private-link pins as a pair. Never start services or print environment files."""
import re

REPOSITORY = "ghcr.io/mahmoudashraf/loomai-platform-backend@"


def check_pair(compose_image, link_environment, inspected_image):
    """Use the rendered Compose service and local Docker ID, not a tag or registry index."""
    entries = [line for line in link_environment.splitlines()
               if re.match(rb"\s*(?:export\s+)?IMAGE_ID\s*=", line)]
    if (not re.fullmatch(r"sha256:[0-9a-f]{64}", inspected_image)
            or compose_image != REPOSITORY + inspected_image
            or entries != [b"IMAGE_ID=" + inspected_image.encode()]):
        raise ValueError("API and private connection pins disagree; do not restart.")


def plan_pair(compose, link_environment, live, replacement):
    """Generate only the two reviewed substitutions. Check rendered configuration again before restart."""
    current = live["Config"]["Image"]
    check_pair(current, link_environment, live["Image"])
    candidate = replacement["Id"]
    target = REPOSITORY + candidate
    if (candidate == live["Image"] or target not in replacement["RepoDigests"]
            or replacement["Architecture"] != "amd64" or replacement["Os"] != "linux"
            or compose.count(current.encode()) != 1):
        raise ValueError("Expected one pinned API and a different, verified local image.")
    updated = compose.replace(current.encode(), target.encode())
    old_entry = b"IMAGE_ID=" + live["Image"].encode()
    changed = b"".join(line.replace(old_entry, b"IMAGE_ID=" + candidate.encode())
                       if line.rstrip(b"\r\n") == old_entry else line
                       for line in link_environment.splitlines(keepends=True))
    check_pair(target, changed, candidate)
    return updated, changed
