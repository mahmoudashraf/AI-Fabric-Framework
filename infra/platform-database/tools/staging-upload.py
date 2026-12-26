#!/usr/bin/env python3
"""Staging-only immutable upload. curl receives the signing key on a private pipe."""
import base64
from datetime import datetime, timezone
import hashlib
import os
from pathlib import Path
import re
import runpy
import subprocess
import sys
import tempfile
import uuid

HERE = Path(__file__).resolve().parent
rds = runpy.run_path(str(HERE / 'staging-rds.py'))
m, require = rds['m'], rds['require']
archive = runpy.run_path(str(HERE / 'staging-archive.py'))
BUCKET = 'loomai-staging-control-123456789012-eu-north-1'


def put(service, data, probe=False):
    require(service in m['SOURCES'] and data.count(b'\n') > 0, 'Expected encrypted control archive')
    stamp = datetime.now(timezone.utc).date().isoformat()
    key = f'backups/{service}/{stamp}/{uuid.uuid4()}.gpg'
    url = f'https://{BUCKET}.s3.eu-north-1.amazonaws.com/{key}'
    auth = rds['config']('archive')
    require(re.fullmatch('AKIA[A-Z0-9]{16}', auth['id']) and
            re.fullmatch('[a-zA-Z0-9+/]{40}', auth['secret']), 'Invalid upload identity')
    config = ('user = "' + auth['id'] + ':' + auth['secret'] + '"\n').encode()
    checksum = base64.b64encode(hashlib.sha256(data).digest()).decode()
    with tempfile.TemporaryDirectory(dir='/run') as tmp:
        path = Path(tmp) / 'encrypted'
        path.write_bytes(data)
        def call(*args):
            response = subprocess.run(['curl','-qsS','--max-time','90','--proto','=https','--config','-',
                '--aws-sigv4','aws:amz:eu-north-1:s3','--http1.1','-D','-','-H','x-amz-expected-bucket-owner: 123456789012',
                '-w','\n%{http_code}',*args,url],input=config,capture_output=True,timeout=100)
            require(response.returncode == 0, 'Upload transport failed')
            body, status = response.stdout.rsplit(b'\n',1)
            return body, int(status)
        args = ['-T',str(path),'-H','Expect:', '-H','x-amz-server-side-encryption: AES256',
                '-H','x-amz-content-sha256: '+hashlib.sha256(data).hexdigest(),
                '-H','x-amz-checksum-sha256: '+checksum]
        result, status = call(*args, '-H', 'If-None-Match: *')
        if status != 200:
            code = re.search(rb'<Code>([A-Za-z0-9]+)</Code>',result)
            raise RuntimeError('Upload rejected: '+str(status)+' '+(code[1].decode() if code else ''))
        headers = {k.strip().lower():v.strip() for k,v in
                   (line.split(':',1) for line in result.decode().splitlines() if ':' in line)}
        version = headers.get('x-amz-version-id','')
        require(version and version != 'null' and headers.get('x-amz-checksum-sha256') == checksum
                and headers.get('x-amz-server-side-encryption') == 'AES256','Unverified upload')
        print('Archive receipt:',service,key,version,checksum,flush=True)
        if probe:
            require(call('-I')[1] == 403, 'Unexpected object read permission')
            require(call(*args,'-H','If-None-Match: *')[1] == 412, 'Unexpected duplicate upload')
            require(call(*args)[1] == 403, 'Unguarded replacement allowed')
            print('Read, duplicate and overwrite refused')


if __name__ == '__main__':
    os.umask(0o077)
    m['host']()
    if sys.argv[1:] == ['verify-uploader']:
        require(not rds['ACTIVE'].exists(),'Already switched')
        put('operations',archive['seal']('operations'),True)
    elif sys.argv[1:] == ['nightly']:
        require(rds['control_read']("SELECT current_database()")=='loomai_staging','Not on AWS')
        for service in m['SOURCES']:
            require(int(m['run']('awk','/MemAvailable/ {print $2}','/proc/meminfo')) > 750000,'Low memory')
            put(service,archive['seal'](service))
    else:
        raise SystemExit('Expected verify-uploader or nightly')
