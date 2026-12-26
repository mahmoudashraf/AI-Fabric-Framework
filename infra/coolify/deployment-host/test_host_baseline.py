import base64
import json
import os
from pathlib import Path
import shutil
import stat
import subprocess
import tempfile
import unittest

from host_baseline import docker_package, files, render, validate


def configuration():
    algorithm = b'ssh-ed25519'
    payload = len(algorithm).to_bytes(4, 'big') + algorithm + (32).to_bytes(4, 'big') + b'x' * 32
    return {
        'schemaVersion': 1, 'hostName': 'loomai-worker-02', 'user': 'loomops',
        'sshPort': 22, 'sshAllowedCidrs': ['192.0.2.10/32'],
        'authorizedKeys': ['ssh-ed25519 ' + base64.b64encode(payload).decode() + ' test'],
        'dockerVersion': '27.5.1', 'dockerAddressPool': '172.30.0.0/16', 'dockerSubnetSize': 24,
    }


class HostBaselineTest(unittest.TestCase):
    def test_worker_only_plan_in_checkout_and_extracted_release(self):
        source = Path(__file__).resolve().parent
        launcher = source.parents[1] / 'self-hosted/loomai'
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            config = root / 'worker.json'
            config.write_text(json.dumps(configuration()))
            (root / 'worker').mkdir()
            for name in ('prepare-host.sh', 'host_baseline.py'):
                shutil.copy(source / name, root / 'worker' / name)
            package = root / 'loomai'
            shutil.copy(launcher, package)
            for entry in (launcher, package):
                with self.subTest(entry=entry):
                    result = subprocess.run(['sh', entry, 'worker', 'plan', config],
                        check=True, capture_output=True, text=True, cwd=root, env={'PATH': os.environ['PATH']})
                    plan = json.loads(result.stdout)
                    self.assertEqual(plan['role'], 'deployment-only')
                    self.assertTrue(plan['noControllerClone'])
                    self.assertTrue(plan['noDemoStartup'])
            link = root / 'linked.json'
            link.symlink_to(config)
            for args in ([], ['apply'], ['plan', link], ['plan', 'worker.json'],
                         ['plan', config, 'extra'], ['install', config]):
                with self.subTest(args=args):
                    self.assertNotEqual(subprocess.run(['sh', package, 'worker', *args],
                        cwd=root, capture_output=True).returncode, 0)

    def test_signed_repository_pair_uses_the_host_release(self):
        for release, suite in [('24.04', 'noble'), ('26.04', 'resolute'), ('31.10', 'future')]:
            with self.subTest(release=release):
                package = f'5:29.10.1-2~ubuntu.{release}~{suite}'
                rows = [f' {p} | {package} | https://download.docker.com/linux/ubuntu {suite}/stable amd64 Packages'
                        for p in ('docker-ce', 'docker-ce-cli')]
                self.assertEqual(docker_package('29.10.1', release, suite, rows), package)

    def test_no_fallback_to_another_suite_or_unreviewed_package(self):
        row = 'docker-ce | 5:29.10.1-1~ubuntu.26.04~resolute | https://download.docker.com/linux/ubuntu resolute/stable amd64 Packages'
        cli = row.replace('docker-ce', 'docker-ce-cli')
        for other in ['', cli.replace('26.04', '24.04'), cli.replace('resolute', 'noble'),
                      cli.replace('amd64', 'arm64'), cli.replace('29.10.1', '29.10.10'),
                      cli.replace('download.docker.com', 'other.invalid'), cli.replace('-1~', '-2~')]:
            with self.subTest(other=other), self.assertRaises(ValueError):
                docker_package('29.10.1', '26.04', 'resolute', [row, other])
        with self.assertRaises(ValueError):
            docker_package('29.10.1', '26.04', 'resolute stable', [row, cli])

    def test_explicit_public_key_and_restricted_ssh(self):
        self.assertEqual(validate(configuration())['user'], 'loomops')

    def test_invalid_fields_fail_before_render(self):
        cases = [
            ('schemaVersion', 2), ('hostName', 'worker\nmalicious'), ('user', '../root'),
            ('user', 'root'), ('sshPort', True), ('sshPort', 0),
            ('sshAllowedCidrs', []), ('sshAllowedCidrs', ['0.0.0.0/0']),
            ('sshAllowedCidrs', ['::/0']), ('authorizedKeys', []),
            ('authorizedKeys', ['-----BEGIN OPENSSH PRIVATE KEY-----']),
            ('authorizedKeys', ['ssh-ed25519 bogus']), ('authorizedKeys', ['ssh-ed25519 a\nb']),
            ('dockerVersion', 'latest'), ('dockerVersion', '27.5.1;reboot'),
            ('dockerAddressPool', '8.8.0.0/16'), ('dockerSubnetSize', 12),
        ]
        for field, value in cases:
            with self.subTest(field=field, value=value):
                config = configuration()
                config[field] = value
                with self.assertRaises(ValueError):
                    validate(config)

    def test_unknown_fields_rejected(self):
        config = configuration()
        config['token'] = 'must-not-enter-host-baseline'
        with self.assertRaises(ValueError):
            validate(config)

    def test_no_demo_or_controller_startup_config(self):
        self.assertEqual(len(files(configuration())), 4)
        self.assertFalse(any('compose' in name for name in files(configuration())))

    def test_render_is_idempotent(self):
        with tempfile.TemporaryDirectory() as root:
            self.assertEqual(len(render(configuration(), root)), 4)
            self.assertEqual(render(configuration(), root), [])

    def test_existing_keys_not_replaced(self):
        with tempfile.TemporaryDirectory() as root:
            keyfile = Path(root) / 'home/loomops/.ssh/authorized_keys'
            keyfile.parent.mkdir(parents=True)
            original = configuration()['authorizedKeys'][0] + '-existing'
            keyfile.write_text(original + '\n')
            render(configuration(), root)
            self.assertIn(original, keyfile.read_text().splitlines())
            self.assertIn(configuration()['authorizedKeys'][0], keyfile.read_text().splitlines())
            self.assertEqual(render(configuration(), root), [])

    def test_unrelated_daemon_options_preserved(self):
        with tempfile.TemporaryDirectory() as root:
            daemon = Path(root) / 'etc/docker/daemon.json'
            daemon.parent.mkdir(parents=True)
            daemon.write_text(json.dumps({'live-restore': True, 'registry-mirrors': ['https://mirror.example']}))
            render(configuration(), root)
            config = json.loads(daemon.read_text())
            self.assertTrue(config['live-restore'])
            self.assertEqual(config['registry-mirrors'], ['https://mirror.example'])
            self.assertEqual(config['log-opts']['max-size'], '10m')

    def test_sensitive_file_modes(self):
        with tempfile.TemporaryDirectory() as root:
            render(configuration(), root)
            for name, (_, mode) in files(configuration()).items():
                self.assertEqual(stat.S_IMODE((Path(root) / name).stat().st_mode), mode)

    def test_symlink_file_rejected(self):
        with tempfile.TemporaryDirectory() as root, tempfile.TemporaryDirectory() as outside:
            destination = Path(root) / 'etc/docker/daemon.json'
            destination.parent.mkdir(parents=True)
            target = Path(outside) / 'protected'
            target.write_text('not-json-and-not-managed')
            destination.symlink_to(target)
            with self.assertRaises(ValueError):
                render(configuration(), root)
            self.assertEqual(target.read_text(), 'not-json-and-not-managed')

    def test_invalid_existing_daemon_fails_before_other_writes(self):
        with tempfile.TemporaryDirectory() as root:
            daemon = Path(root) / 'etc/docker/daemon.json'
            daemon.parent.mkdir(parents=True)
            daemon.write_text('invalid-json')
            with self.assertRaises(ValueError):
                render(configuration(), root)
            self.assertFalse((Path(root) / 'etc/ssh').exists())
            self.assertFalse((Path(root) / 'home').exists())

    def test_ancestor_symlink_rejected(self):
        with tempfile.TemporaryDirectory() as root, tempfile.TemporaryDirectory() as outside:
            (Path(root) / 'etc').symlink_to(outside, target_is_directory=True)
            with self.assertRaises(ValueError):
                render(configuration(), root)
            self.assertEqual(list(Path(outside).iterdir()), [])


if __name__ == '__main__':
    unittest.main()
