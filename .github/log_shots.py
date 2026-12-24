#!/usr/bin/env python3
"""Turns the screenshots in a UI check job log back into files: log_shots.py <job log> <directory>."""
import base64, os, re, sys

log, out = sys.argv[1], sys.argv[2]
os.makedirs(out, exist_ok=True)
name, data = None, []
for line in open(log, encoding='utf-8', errors='replace'):
    line = line.rstrip('\n').lstrip('\ufeff')
    # GitHub puts a timestamp in front of every line.
    text = line[29:] if len(line) > 29 and line[4:5] == '-' and line[27:29] == 'Z ' else line
    if text.startswith('=== IMG '):
        name, data = text[8:].strip(), []
    elif text.startswith('=== END') and name:
        path = os.path.join(out, name.split('+')[0] + '.jpg')
        with open(path, 'wb') as f:
            f.write(base64.b64decode(re.sub(r'[^A-Za-z0-9+/=]', '', ''.join(data))))
        print(path, name)
        name = None
    elif name:
        data.append(text.strip())
