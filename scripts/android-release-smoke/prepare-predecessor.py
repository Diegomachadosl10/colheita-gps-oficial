#!/usr/bin/env python3
"""Make an unsigned version-code-0 fixture, solely to test upgrade to the first release.

Only AndroidManifest.xml's versionCode is changed. No key is accepted here.
Never publish this fixture as a user release.
"""
from pathlib import Path
import struct
import sys
import zipfile


def predecessor(manifest):
    data = bytearray(manifest)
    strings = []
    changed = False
    offset = struct.unpack_from('<H', data, 2)[0]
    while offset < len(data):
        kind, header, size = struct.unpack_from('<HHI', data, offset)
        if size < header or size == 0:
            raise ValueError('Invalid binary XML chunk')
        if kind == 1:
            count, _, flags, start = struct.unpack_from('<IIII', data, offset + 8)
            if flags & 0x100:
                raise ValueError('Expected UTF-16 Android manifest string pool')
            for index in range(count):
                position = offset + start + struct.unpack_from('<I', data, offset + header + 4 * index)[0]
                length = struct.unpack_from('<H', data, position)[0]
                if length & 0x8000:
                    raise ValueError('Unexpected long manifest string')
                strings.append(data[position + 2:position + 2 + 2 * length].decode('utf-16le'))
        elif kind == 0x102:
            name = struct.unpack_from('<I', data, offset + 20)[0]
            attr_start, attr_size, count = struct.unpack_from('<HHH', data, offset + 24)
            if strings[name] == 'manifest':
                for index in range(count):
                    position = offset + 16 + attr_start + attr_size * index
                    attr_name = struct.unpack_from('<I', data, position + 4)[0]
                    if strings[attr_name] == 'versionCode':
                        if changed or data[position + 15] != 0x10 or struct.unpack_from('<I', data, position + 16)[0] != 1:
                            raise ValueError('Expected exactly one versionCode=1 integer')
                        struct.pack_into('<I', data, position + 8, 0xffffffff)
                        struct.pack_into('<I', data, position + 16, 0)
                        changed = True
        offset += size
    if not changed:
        raise ValueError('No first-release version code found')
    return bytes(data)


if __name__ == '__main__':
    source, destination = map(Path, sys.argv[1:])
    with zipfile.ZipFile(source) as before, zipfile.ZipFile(destination, 'w') as after:
        for entry in before.infolist():
            payload = before.read(entry.filename)
            after.writestr(entry, predecessor(payload) if entry.filename == 'AndroidManifest.xml' else payload)
    with zipfile.ZipFile(source) as before, zipfile.ZipFile(destination) as after:
        assert before.namelist() == after.namelist()
        assert [name for name in before.namelist() if before.read(name) != after.read(name)] == ['AndroidManifest.xml']
    print('Unsigned internal predecessor prepared: version code 0; all other ZIP payloads unchanged.')
