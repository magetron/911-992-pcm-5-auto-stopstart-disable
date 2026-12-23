#!/usr/bin/env python3
"""Make the recipes in card/Mods from a PCM's lsd.jar.

  build.py lsd.jar MH2p_ER_POG35_P2656
  build.py --zip <ModKit folder>    pack out/StartStop992-card.zip

It prints every byte the recipes insert into the stock classes.
"""
import argparse
import os
import struct
import sys
import zipfile
import zlib

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ECO = 'de/audi/app/car/ui/adi/eco/'
COMPONENT = ECO + 'EfficiencyAssistComponentADI'
LISTENER = COMPONENT + '$1'
JOKER = 'de/audi/app/car/ui/adi/joker/actions/StartStopOffJokerKeyAction'
SERVICE = 'Lde/audi/app/car/api/services/ICarEcoService;'
HOOK = ECO + 'StartStopHook'
MANIFEST = {'META-INF/MANIFEST.MF': b'Manifest-Version: 1.0\r\n\r\n'}

# firmware: crc32 of the three stock classes
TESTED = {
    'MH2p_ER_POG35_P2656': {COMPONENT: 0x1f39da78, LISTENER: 0x9acd1832, JOKER: 0x1d687392},
}


def u2(b, p):
    return struct.unpack_from('>H', b, p)[0]


def u4(b, p):
    return struct.unpack_from('>I', b, p)[0]


def opcodes(code):
    """(offset, opcode) of each instruction."""
    size = {0xc5: 4, 0xb9: 5, 0xc8: 5, 0xc9: 5}
    size.update(dict.fromkeys([0x10, 0x12, 0xa9, 0xbc, *range(0x15, 0x1a), *range(0x36, 0x3b)], 2))
    size.update(dict.fromkeys([0x11, 0x13, 0x14, 0x84, 0xbb, 0xbd, 0xc0, 0xc1, 0xc6, 0xc7, *range(0x99, 0xa9), *range(0xb2, 0xb9)], 3))
    i = 0
    while i < len(code):
        op = code[i]
        if op in (0xaa, 0xab, 0xc4):
            sys.exit('error: switch or wide instruction, not handled')
        yield i, op
        i += size.get(op, 1)


class ClassFile:
    """Just enough of the class file format to add a call to the end of a method."""

    def __init__(self, data):
        self.data = data
        self.count = u2(data, 8)
        self.pool = {}
        self.added = b''
        p, i = 10, 1
        while i < self.count:
            tag = data[p]
            size = 3 + u2(data, p + 1) if tag == 1 else {3: 5, 4: 5, 5: 9, 6: 9, 7: 3, 8: 3}.get(tag, 5)
            self.pool[data[p:p + size]] = i
            p += size
            i += 2 if tag in (5, 6) else 1
        self.names = {i: b[3:] for b, i in self.pool.items() if b[0] == 1}
        self.pool_end = p
        self.body = bytearray(data[p:])

    def constant(self, raw):
        if raw not in self.pool:
            self.pool[raw] = self.count
            self.added += raw
            self.count += 1
        return self.pool[raw]

    def utf8(self, s):
        return self.constant(struct.pack('>BH', 1, len(s)) + s.encode())

    def member(self, tag, owner, name, desc):
        name_type = self.constant(struct.pack('>BHH', 12, self.utf8(name), self.utf8(desc)))
        return self.constant(struct.pack('>BHH', tag, self.constant(struct.pack('>BH', 7, self.utf8(owner))), name_type))

    def find_code(self, name, desc):
        """Offset in body of the method's Code attribute content."""
        b = self.body
        p = 8 + 2 * u2(b, 6)
        for kind in 'field', 'method':
            members = u2(b, p)
            p += 2
            for _ in range(members):
                match = kind == 'method' and self.names[u2(b, p + 2)] == name.encode() and self.names[u2(b, p + 4)] == desc.encode()
                attributes = u2(b, p + 6)
                p += 8
                for _ in range(attributes):
                    if match and self.names[u2(b, p)] == b'Code':
                        return p + 6
                    p += 6 + u4(b, p + 2)
        sys.exit('error: %s%s not found' % (name, desc))

    def add_call(self, name, desc, call, stack):
        """Replace the final return with: try { call } catch (Throwable t) {} return."""
        b = self.body
        at = self.find_code(name, desc)
        old_len = u4(b, at - 4)
        n = u4(b, at + 4)
        code = bytes(b[at + 8:at + 8 + n])
        ops = list(opcodes(code))
        # one return, at the end, and "this" and the argument never reassigned
        if [i for i, op in ops if 0xac <= op <= 0xb1] != [n - 1] or any(op in (0x3a, 0x4b, 0x4c) for _, op in ops):
            sys.exit('error: %s is not built as expected' % name)
        end = n - 1 + len(call)
        code = code[:-1] + call + b'\xb1\x57\xb1'
        table = at + 8 + n
        handlers = u2(b, table)
        rest = table + 2 + 8 * handlers
        new = struct.pack('>HHI', max(u2(b, at), stack), u2(b, at + 2), len(code)) + code
        new += struct.pack('>H', handlers + 1) + b[table + 2:rest] + struct.pack('>HHHH', n - 1, end, end + 1, 0) + b[rest:at + old_len]
        b[at - 4:at + old_len] = struct.pack('>I', len(new)) + new

    def bytes(self):
        return self.data[:8] + struct.pack('>H', self.count) + self.data[10:self.pool_end] + self.added + bytes(self.body)


def patch_listener(data):
    c = ClassFile(data)
    field = c.member(9, LISTENER, 'this$0', 'L%s;' % COMPONENT)
    hook = c.member(10, HOOK, 'attach', '(L%s;%s)V' % (COMPONENT, SERVICE))
    # StartStopHook.attach(this$0, service)
    c.add_call('serviceStarted', '(%s)V' % SERVICE, struct.pack('>BBHBBH', 0x2a, 0xb4, field, 0x2b, 0xb8, hook), 2)
    return c.bytes()


def patch_component(data):
    c = ClassFile(data)
    c.add_call('tearDownCarEco', '()V', struct.pack('>BH', 0xb8, c.member(10, HOOK, 'detach', '()V')), 1)
    return c.bytes()


def patch_joker(data):
    """isAvailableOnSteeringWheel: if (isVariant992()) return false  ->  return true"""
    c = ClassFile(data)
    at = c.find_code('isAvailableOnSteeringWheel', '()Z') + 8
    code = c.body[at:at + 11]
    if code[:2] != b'\x2a\xb6' or code[4:] != b'\x99\x00\x05\x03\xac\x04\xac':
        sys.exit('error: isAvailableOnSteeringWheel is not built as expected')
    c.body[at + 7] = 0x04
    return c.bytes()


def diff(stock, new):
    """Steps that turn stock into new: (offset, length) to copy, or bytes to insert."""
    steps, insert, i = [], b'', 0
    while i < len(new):
        at, n = -1, 9
        while i + n < len(new) and stock.find(new[i:i + n + 1]) >= 0:
            n += 1
            at = stock.find(new[i:i + n])
        if at < 0:
            insert += new[i:i + 1]
            i += 1
            continue
        if insert:
            steps.append(insert)
            insert = b''
        steps.append((at, n))
        i += n
    return steps + [insert] if insert else steps


def utf(s):
    return struct.pack('>H', len(s)) + s.encode()


def write_recipe(mod, firmware, stock, patched, own):
    out = struct.pack('>H', len(patched))
    for name, new in patched.items():
        steps = diff(stock[name], new)
        out += utf(name + '.class') + struct.pack('>IH', zlib.crc32(stock[name]), len(steps))
        print('\n%s, inserted:' % name)
        for s in steps:
            if isinstance(s, bytes):
                print('  %r' % s)
                out += struct.pack('>iI', -1, len(s)) + s
            else:
                out += struct.pack('>iI', *s)
    out += struct.pack('>H', len(own))
    for name, data in own.items():
        out += utf(name) + struct.pack('>I', len(data)) + data
    post = os.path.join(ROOT, 'card', 'Mods', mod, 'Post')
    with open(os.path.join(post, firmware + '.bin'), 'wb') as f:
        f.write(out + struct.pack('>I', zlib.crc32(out)))
    write_zip(os.path.join(post, 'patcher.jar'), {**MANIFEST, **classes('startstop992/')})


def classes(package):
    folder = os.path.join(ROOT, 'classes', package)
    return {package + n: open(os.path.join(folder, n), 'rb').read() for n in sorted(os.listdir(folder))}


def write_zip(path, files):
    with zipfile.ZipFile(path, 'w') as z:
        for name in sorted(files):
            info = zipfile.ZipInfo(name, (2026, 1, 1, 0, 0, 0))
            z.writestr(info, files[name], zipfile.ZIP_DEFLATED)


def pack(modkit):
    files = {}
    for source, folders in (modkit, ('Data', 'Meta', 'Logs')), (os.path.join(ROOT, 'card'), ('Mods/StartStopDefaultOff992', 'Mods/StartStopJoker992')):
        for folder in folders:
            for d, _, names in os.walk(os.path.join(source, folder)):
                for n in names:
                    path = os.path.join(d, n)
                    files[os.path.relpath(path, source).replace(os.sep, '/')] = open(path, 'rb').read()
    files['ModKit_LICENSE.md'] = open(os.path.join(modkit, 'LICENSE.md'), 'rb').read()
    os.makedirs(os.path.join(ROOT, 'out'), exist_ok=True)
    write_zip(os.path.join(ROOT, 'out', 'StartStop992-card.zip'), files)
    print('wrote out/StartStop992-card.zip')


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument('lsd_jar', nargs='?')
    ap.add_argument('firmware', nargs='?')
    ap.add_argument('--force', action='store_true', help='build for a firmware nobody has tried')
    ap.add_argument('--zip', metavar='MODKIT')
    a = ap.parse_args()
    if a.zip:
        return pack(a.zip)
    if not a.firmware:
        ap.error('need lsd.jar and the firmware name')

    with zipfile.ZipFile(a.lsd_jar) as z:
        stock = {n: z.read(n + '.class') for n in (COMPONENT, LISTENER, JOKER)}
    if TESTED.get(a.firmware) != {n: zlib.crc32(b) for n, b in stock.items()} and not a.force:
        sys.exit('error: not a tested firmware, use --force if you want to try it')
    write_recipe('StartStopDefaultOff992', a.firmware, stock,
                 {COMPONENT: patch_component(stock[COMPONENT]), LISTENER: patch_listener(stock[LISTENER])}, {**MANIFEST, **classes(ECO)})
    write_recipe('StartStopJoker992', a.firmware, stock, {JOKER: patch_joker(stock[JOKER])}, MANIFEST)


if __name__ == '__main__':
    main()
