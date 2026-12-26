#!/usr/bin/env python3
"""Wrap a verified control-only backup on one.com. Only ciphertext leaves this host."""
import base64
import hashlib
import json
import os
from pathlib import Path
import runpy
import secrets
import sys

HERE = Path(__file__).resolve().parent
m = runpy.run_path(str(HERE / 'staging-recovery.py'))
require, run = m['require'], m['run']
KEYRING = HERE.parent / 'recovery-public'
GPG = ['gpg', '--homedir', str(KEYRING), '--batch', '--no-tty', '--no-symkey-cache']
RECIPIENT = '36A4A82DF7DC28DE15B694F306EAF7D5752952CA'
# Keep these tables' definitions but never export the old chat and linked
# action history as part of an ordinary control-only rehearsal.
LOCAL_HISTORY = ('thinker_issue_sessions', 'thinker_evidence_items', 'thinker_resolution_plans',
                 'thinker_session_audit_events', 'resolver_intent_proposals', 'resolver_executions',
                 'resolver_dry_runs', 'resolver_policy_decisions')


def boundary(client):
    status = m['query'](client, """
    BEGIN READ ONLY;
    SELECT count(*) FROM public.platform_secrets WHERE secret_value NOT LIKE 'loomai-secret:v1:%';
    SELECT count(*) FROM public.platform_authoring_sessions;
    SELECT count(*) FROM pg_attribute a JOIN pg_class c ON c.oid=a.attrelid
      WHERE c.relnamespace='public'::regnamespace AND a.attnum>0 AND NOT a.attisdropped
      AND (a.atttypid::regtype::text LIKE 'vector%' OR a.attname IN ('embedding','embeddings'));
    WITH RECURSIVE linked(id) AS (
      SELECT 'public.thinker_issue_sessions'::regclass::oid
      UNION SELECT conrelid FROM pg_constraint JOIN linked ON confrelid=id WHERE contype='f'
    ) SELECT relname FROM linked JOIN pg_class ON oid=id ORDER BY relname COLLATE "C";
    ROLLBACK;""")
    require(status[:3] == ['0', '0', '0'] and status[3:] == sorted(LOCAL_HISTORY),
            'Unreviewed credentials, authoring inputs, vector or history dependencies')


def symmetric(secret, payload, decrypt=False):
    require(len(secret) == 64 and all(c in '0123456789abcdef' for c in secret), 'Invalid archive key')
    return run(*GPG, '--pinentry-mode', 'loopback', '--passphrase-fd', '0',
               *(['--decrypt'] if decrypt else ['--cipher-algo', 'AES256', '--symmetric']),
               '--output', '-', data=secret.encode() + b'\n' + payload)


def seal(service):
    if (m['ROOT'] / 'control-rds.active').exists():
        rds = runpy.run_path(str(HERE / 'staging-rds.py'))
        with rds['backup_client'](service) as source:
            return seal_from(source,service,False)
    return seal_from(m['local'](service),service,True)


def recovery_root():
    """Export only the staging installation root, wrapped to the offline operator."""
    from cryptography.hazmat.primitives.ciphers.aead import AESGCM
    rds = runpy.run_path(str(HERE / 'staging-rds.py'))
    rds['require_cloud']()
    key = rds['seal']['read_sealed'](m['ROOT'] / 'stage-next-secrets.private.cred')['key']
    decoded = base64.b64decode(key, validate=True)
    require(len(decoded) == 32, 'Unexpected key length')
    # Match PlatformSecretValueConverter. No real credential leaves the host.
    nonce = secrets.token_bytes(12)
    test = nonce + AESGCM(decoded).encrypt(nonce, b'staging-control-recovery', b'loomai-platform-secret-v1')
    record = dict(version=1, installation='cloud-server-00000001', database='loomai_staging',
                  key=key, test=base64.b64encode(test).decode())
    return run(*GPG, '--encrypt', '--trust-model', 'always', '--recipient', RECIPIENT,
               '--output', '-', data=json.dumps(record).encode())


def seal_from(source, service, local):
    if service == 'platform' and local:
        boundary(source)
    dump, summary = m['capture'](source, service, LOCAL_HISTORY if service == 'platform' and local else ())
    # Check the precise snapshot again. The live source can change between
    # the initial policy check and creation of the repeatable-read snapshot.
    m['verify_restore'](dump, service, summary, boundary if service == 'platform' and local else None)
    return wrap(dump,service,summary)


def wrap(dump, service, summary):
    secret = secrets.token_hex(32)
    encrypted = symmetric(secret, dump)
    receipt = dict(version=1, service=service, secret=secret, summary=summary,
                   sha256=hashlib.sha256(encrypted).hexdigest())
    wrapped = run(*GPG, '--encrypt', '--trust-model', 'always', '--recipient', RECIPIENT,
                  '--output', '-', data=json.dumps(receipt).encode())
    return base64.b64encode(wrapped) + b'\n' + encrypted


def restore(service, payload):
    line, encrypted = payload.split(b'\n', 1)
    receipt = json.loads(line)
    require(receipt['version'] == 1 and receipt['service'] == service and
            receipt['sha256'] == hashlib.sha256(encrypted).hexdigest(), 'Archive does not match')
    m['verify_restore'](symmetric(receipt['secret'], encrypted, True), service, receipt['summary'])
    print(service, receipt['summary']['tables'], 'tables,', receipt['summary']['rows'], 'rows, restored and verified')


if __name__ == '__main__':
    os.umask(0o077)
    m['host']()
    if sys.argv[1:] == ['recovery-root']:
        sys.stdout.buffer.write(recovery_root())
        sys.exit(0)
    require(len(sys.argv) == 3 and sys.argv[2] in m['SOURCES'], 'Select platform or operations')
    cmd, service = sys.argv[1:]
    if cmd == 'seal':
        sys.stdout.buffer.write(seal(service))
    elif cmd == 'restore':
        restore(service, sys.stdin.buffer.read())
    else:
        raise SystemExit('Expected seal or restore')
