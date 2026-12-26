#!/usr/bin/env python3
"""Render a reviewed deployment-host baseline; rendering does not run services."""

import argparse
import base64
import ipaddress
import json
import os
from pathlib import Path
import re
import sys
import tempfile


def docker_package(version, release, codename, packages):
    """Choose a matching engine/CLI pair from the host's own Ubuntu suite."""
    if not re.fullmatch(r'[0-9]+\.[0-9]+', release) or not re.fullmatch('[a-z][a-z0-9-]*', codename):
        raise ValueError('Invalid Ubuntu release metadata')
    source = f'https://download.docker.com/linux/ubuntu {codename}/stable amd64 Packages'
    pattern = re.compile(r'(?:[0-9]+:)?' + re.escape(version) + r'-[0-9]+~ubuntu\.'
                         + re.escape(release) + '~' + re.escape(codename))
    pairs = {}
    for line in packages:
        fields = [part.strip() for part in line.split('|')]
        if len(fields) != 3 or fields[2] != source or not pattern.fullmatch(fields[1]):
            continue
        pairs.setdefault(fields[1], set()).add(fields[0])
    for revision, names in pairs.items():
        if {'docker-ce', 'docker-ce-cli'} <= names:
            return revision
    raise ValueError(f'Docker {version} engine and CLI not available together for Ubuntu {release} ({codename})')


def validate(config):
    if not isinstance(config, dict) or set(config) != {
        'schemaVersion', 'hostName', 'user', 'sshPort', 'sshAllowedCidrs',
        'authorizedKeys', 'dockerVersion', 'dockerAddressPool', 'dockerSubnetSize',
    }:
        raise ValueError('Exact versioned host configuration fields required')
    if config['schemaVersion'] != 1:
        raise ValueError('Unsupported host configuration schema')
    for key in ('hostName', 'user'):
        if not isinstance(config[key], str) or not re.fullmatch(r'[a-z][a-z0-9-]{0,62}', config[key]):
            raise ValueError('Invalid host or user name')
    if config['user'] == 'root':
        raise ValueError('Dedicated non-root deployment user required')
    if type(config['sshPort']) is not int or not 1 <= config['sshPort'] <= 65535:
        raise ValueError('Valid SSH port required')
    if not isinstance(config['dockerVersion'], str) or not re.fullmatch(r'\d+\.\d+\.\d+', config['dockerVersion']):
        raise ValueError('Exact Docker version required')
    cidrs = config['sshAllowedCidrs']
    if not isinstance(cidrs, list) or not 1 <= len(cidrs) <= 32:
        raise ValueError('Explicit SSH network allowlist required')
    for cidr in cidrs:
        if not isinstance(cidr, str) or '/' not in cidr:
            raise ValueError('Explicit network CIDR strings required')
        net = ipaddress.ip_network(cidr, strict=True)
        if net.prefixlen == 0:
            raise ValueError('Public-internet SSH access prohibited')
    if not isinstance(config['dockerAddressPool'], str) or '/' not in config['dockerAddressPool']:
        raise ValueError('Explicit Docker address-pool CIDR string required')
    pool = ipaddress.ip_network(config['dockerAddressPool'], strict=True)
    if pool.version != 4 or not pool.is_private:
        raise ValueError('Private IPv4 Docker address pool required')
    if type(config['dockerSubnetSize']) is not int or not pool.prefixlen < config['dockerSubnetSize'] <= 28:
        raise ValueError('Docker subnet size must fit its address pool')
    keys = config['authorizedKeys']
    if not isinstance(keys, list) or not 1 <= len(keys) <= 16:
        raise ValueError('At least one public SSH key required')
    for key in keys:
        if not isinstance(key, str) or '\n' in key or '\r' in key:
            raise ValueError('Single-line public SSH keys required')
        parts = key.split()
        if len(parts) < 2 or parts[0] not in ('ssh-ed25519', 'ssh-rsa', 'ecdsa-sha2-nistp256'):
            raise ValueError('Recognized public SSH key required; no private key or options')
        try:
            raw = base64.b64decode(parts[1], validate=True)
            size = int.from_bytes(raw[:4], 'big')
            if raw[4:4 + size].decode('ascii') != parts[0] or len(raw) < size + 12:
                raise ValueError('Invalid SSH public key payload')
        except (ValueError, UnicodeError) as exc:
            raise ValueError('Invalid SSH public key payload') from exc
    return config


def files(config):
    c = validate(config)
    user = c['user']
    return {
        'etc/ssh/sshd_config.d/00-loomai-deployment.conf': (
            '\n'.join([
                '# Managed by LoomAI deployment-host baseline v1.',
                f"Port {c['sshPort']}", 'PasswordAuthentication no',
                'KbdInteractiveAuthentication no', 'PermitRootLogin no',
                'PubkeyAuthentication yes', 'X11Forwarding no',
                'AllowTcpForwarding yes', 'MaxAuthTries 3',
                'ClientAliveInterval 300', 'ClientAliveCountMax 2', '',
            ]), 0o644),
        f'etc/sudoers.d/90-loomai-{user}': (f'{user} ALL=(ALL) NOPASSWD:ALL\n', 0o440),
        f'home/{user}/.ssh/authorized_keys': ('\n'.join(c['authorizedKeys']) + '\n', 0o600),
        'etc/docker/daemon.json': (json.dumps({
            'log-driver': 'json-file',
            'log-opts': {'max-size': '10m', 'max-file': '3'},
            'default-address-pools': [{'base': c['dockerAddressPool'], 'size': c['dockerSubnetSize']}],
        }, indent=2) + '\n', 0o644),
    }


def render(config, root):
    root = Path(root).resolve()
    prepared = []
    for relative, (content, mode) in files(config).items():
        destination = root / relative
        for candidate in (destination, *destination.parents):
            if candidate == root:
                break
            if candidate.is_symlink():
                raise ValueError('Symlinked host configuration path prohibited')
        if relative.endswith('/authorized_keys') and destination.exists():
            old = destination.read_text()
            existing = old.splitlines()
            missing = [key for key in config['authorizedKeys'] if key not in existing]
            content = old + ('\n' if old and not old.endswith('\n') else '')
            content += ''.join(key + '\n' for key in missing)
        elif destination.exists() and destination.read_text() != content:
            # Preserve unfamiliar Docker options; changing them requires an explicit review.
            if relative == 'etc/docker/daemon.json':
                current = json.loads(destination.read_text())
                if not isinstance(current, dict):
                    raise ValueError('Existing Docker daemon configuration must be an object')
                desired = json.loads(content)
                desired['log-opts'] = {**current.get('log-opts', {}), **desired['log-opts']}
                current.update(desired)
                content = json.dumps(current, indent=2) + '\n'
        prepared.append((relative, destination, content, mode))
    written = []
    for relative, destination, content, mode in prepared:
        destination.parent.mkdir(parents=True, exist_ok=True)
        if destination.exists() and destination.read_text() == content:
            os.chmod(destination, mode)
            continue
        fd, temporary = tempfile.mkstemp(prefix='.loomai-', dir=destination.parent)
        try:
            os.fchmod(fd, mode)
            with os.fdopen(fd, 'w') as handle:
                handle.write(content)
                handle.flush()
                os.fsync(handle.fileno())
            os.replace(temporary, destination)
        finally:
            if os.path.exists(temporary):
                os.unlink(temporary)
        written.append(relative)
    return written


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('operation', choices=('plan', 'render', 'docker-package'))
    parser.add_argument('--ubuntu', nargs=2, metavar=('VERSION', 'CODENAME'))
    parser.add_argument('--config', required=True, type=Path)
    parser.add_argument('--root', type=Path)
    args = parser.parse_args()
    config = validate(json.loads(args.config.read_text()))
    if args.operation == 'docker-package':
        if not args.ubuntu:
            parser.error('Supply the Ubuntu version and codename from os-release')
        try:
            print(docker_package(config['dockerVersion'], *args.ubuntu, sys.stdin))
        except ValueError as error:
            parser.error(str(error))
        return
    if args.operation == 'render':
        if args.root is None:
            parser.error('Rendering requires an explicit filesystem root')
        result = {'rendered': render(config, args.root)}
    else:
        result = {'hostName': config['hostName'], 'role': 'deployment-only',
                  'dockerVersion': config['dockerVersion'], 'managedFiles': list(files(config)),
                  'noControllerClone': True, 'noDemoStartup': True}
    print(json.dumps(result))


if __name__ == '__main__':
    main()
