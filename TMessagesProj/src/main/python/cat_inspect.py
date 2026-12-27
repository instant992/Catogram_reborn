"""Validate installation files without importing the Android plugin runtime."""
import json
import os
import re
import zipfile
import cat_archive
from extera_utils.metadata_parser import get_metadata

def inspect_file(path):
    archive = zipfile.is_zipfile(path)
    if not archive and os.path.getsize(path) > 2097152:
        raise ValueError("2 MiB")
    meta = cat_archive.unpack(path)[0] if archive else get_metadata(path)
    if not re.fullmatch(r'[a-zA-Z0-9_][a-zA-Z0-9_.-]{0,63}', meta.get('id', '')):
        raise ValueError('id')
    if not isinstance(meta.get('name'), str) or not 1 <= len(meta['name'].strip()) <= 96:
        raise ValueError('name')
    if not archive:
        with open(path, encoding='utf-8-sig') as f:
            compile(f.read(), path, 'exec')
    meta["_archive"] = archive
    return json.dumps(meta, ensure_ascii=False)
