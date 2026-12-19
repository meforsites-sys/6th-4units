# -*- coding: utf-8 -*-
"""Validate the current offline release without building an APK."""
import hashlib, json
from pathlib import Path
ROOT = Path(__file__).resolve().parents[2]
APP = ROOT / 'app'
V = json.loads((APP / 'VERSION.json').read_text(encoding='utf-8'))
source = APP / 'english2027' / 'index.html'
distribution = ROOT / 'index.html'
manifest = (APP / 'android_english2027' / 'AndroidManifest.xml').read_text(encoding='utf-8')
errors = []
if not source.exists(): errors.append(f'missing {source}')
if not distribution.exists(): errors.append(f'missing {distribution}')
if source.exists() and distribution.exists() and source.read_bytes() != distribution.read_bytes(): errors.append('root index.html differs from app/english2027/index.html')
if f'android:versionCode="{V["version_code"]}"' not in manifest: errors.append('Manifest versionCode mismatch')
if f'android:versionName="{V["version_name"]}"' not in manifest: errors.append('Manifest versionName mismatch')
if V['package'] not in manifest: errors.append('Manifest package mismatch')
if errors:
    for e in errors: print('ERROR:', e)
    raise SystemExit(1)
print(f'OK: v{V["version_name"]} / versionCode {V["version_code"]} / {V["package"]}')
print(f'HTML SHA256: {hashlib.sha256(source.read_bytes()).hexdigest()}')