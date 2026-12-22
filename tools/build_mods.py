#!/usr/bin/env python3
"""Build the two start/stop mods from YOUR head unit's own lsd.jar.

Usage: python build_mods.py <lsd.jar> --firmware MH2p_ER_POG35_P2656 [--out out]

Reads three stock classes from lsd.jar, adds a small hook to two of them and
changes one constant in the third, then writes ready-to-copy ModKit folders to
<out>/Mods. The stock classes never leave your computer and are not part of
this repository. Python 3.8+, standard library only.
"""
import argparse
import hashlib
import os
import re
import struct
import sys
import zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ECO = 'de/audi/app/car/ui/adi/eco/'
COMPONENT = ECO + 'EfficiencyAssistComponentADI'
LISTENER = COMPONENT + '$1'
JOKER = 'de/audi/app/car/ui/adi/joker/actions/StartStopOffJokerKeyAction'
SERVICE = 'Lde/audi/app/car/api/services/ICarEcoService;'
HOOK = ECO + 'StartStopHook'

# sha256 of the stock classes in each firmware this has been built for
TESTED = {
    'MH2p_ER_POG35_P2656': {
        COMPONENT: '6fa97ea03cd7a695cea84efd154f1d45e62b78624ee75b23e471fb3d02c7fec3',
        LISTENER: '88d00a257a036ce0eb92e128266d1fd35d96a8879bcbae2b54d3bab166af7851',
        JOKER: 'e99584e1d4d4a703aa7a6bac62f51fc0f10888c26c727f9c65ef1e264a9e7bb8',
    },
}


class PatchError(Exception):
    pass


def u2(d, p):
    return struct.unpack('>H', d[p:p + 2])[0]


def u4(d, p):
    return struct.unpack('>I', d[p:p + 4])[0]


def instruction_offsets(code):
    """Yield (offset, opcode) for each instruction of a method body."""
    one = {0x10, 0x12, 0xa9, 0xbc} | set(range(0x15, 0x1a)) | set(range(0x36, 0x3b))
    two = {0x11, 0x13, 0x14, 0x84, 0xbb, 0xbd, 0xc0, 0xc1, 0xc6, 0xc7} | set(range(0x99, 0xa9)) | set(range(0xb2, 0xb9))
    i = 0
    while i < len(code):
        op = code[i]
        yield i, op
        if op in one:
            i += 2
        elif op in two:
            i += 3
        elif op == 0xc5:
            i += 4
        elif op in (0xb9, 0xc8, 0xc9):
            i += 5
        elif op == 0xc4:
            i += 6 if code[i + 1] == 0x84 else 4
        elif op in (0xaa, 0xab):
            j = i + 4 - i % 4
            if op == 0xaa:
                lo, hi = struct.unpack('>ii', code[j + 4:j + 12])
                i = j + 12 + 4 * (hi - lo + 1)
            else:
                i = j + 8 + 8 * u4(code, j + 4)
        else:
            i += 1


class ClassPatch:
    """Just enough of the class file format to append to a method body."""

    def __init__(self, data):
        if data[:4] != b'\xca\xfe\xba\xbe':
            raise PatchError('not a class file')
        if u2(data, 6) >= 50:
            raise PatchError('class version %d needs stack maps, not supported' % u2(data, 6))
        self.data = data
        self.count = u2(data, 8)
        self.cp = {}
        self.extra = b''
        p, i = 10, 1
        while i < self.count:
            tag = data[p]
            if tag == 1:
                n = u2(data, p + 1)
                self.cp[i] = (1, data[p + 3:p + 3 + n])
                p += 3 + n
            elif tag in (3, 4):
                p += 5
            elif tag in (5, 6):
                p += 9
                i += 1
            elif tag in (7, 8):
                self.cp[i] = (tag, u2(data, p + 1))
                p += 3
            elif tag in (9, 10, 11, 12):
                self.cp[i] = (tag, u2(data, p + 1), u2(data, p + 3))
                p += 5
            else:
                raise PatchError('constant pool tag %d' % tag)
            i += 1
        self.cp_end = p
        self.body = bytearray(data[p:])

    def text(self, i):
        return self.cp[i][1].decode('utf-8', 'replace')

    def add(self, entry, raw):
        for k, v in self.cp.items():
            if v == entry:
                return k
        k = self.count
        self.cp[k] = entry
        self.extra += raw
        self.count += 1
        return k

    def utf8(self, s):
        b = s.encode('ascii')
        return self.add((1, b), b'\x01' + struct.pack('>H', len(b)) + b)

    def ref(self, tag, owner, name, desc):
        n, d = self.utf8(name), self.utf8(desc)
        nat = self.add((12, n, d), struct.pack('>BHH', 12, n, d))
        o = self.utf8(owner)
        c = self.add((7, o), struct.pack('>BH', 7, o))
        return self.add((tag, c, nat), struct.pack('>BHH', tag, c, nat))

    def find_code(self, name, desc):
        """Offsets in self.body: (attribute length field, attribute content)."""
        b = self.body
        p = 6
        p += 2 + 2 * u2(b, p)
        for kind in ('field', 'method'):
            n = u2(b, p)
            p += 2
            for _ in range(n):
                match = kind == 'method' and self.text(u2(b, p + 2)) == name and self.text(u2(b, p + 4)) == desc
                attrs = u2(b, p + 6)
                p += 8
                for _ in range(attrs):
                    if match and self.text(u2(b, p)) == 'Code':
                        return p + 2, p + 6
                    p += 6 + u4(b, p + 2)
        raise PatchError('method %s%s not found' % (name, desc))

    def append_guarded(self, name, desc, call, stack):
        """Turn the method's final return into: try { call } catch (anything) {} return."""
        len_at, at = self.find_code(name, desc)
        b = self.body
        n = u4(b, at + 4)
        code = bytes(b[at + 8:at + 8 + n])
        ins = list(instruction_offsets(code))
        if [o for o, op in ins if 0xac <= op <= 0xb1] != [n - 1] or code[-1] != 0xb1:
            raise PatchError('%s does not have the expected single return' % name)
        if any(op in (0x3a, 0x4b, 0x4c) for _, op in ins):
            raise PatchError('%s reassigns its variables' % name)
        start = n - 1
        end = start + len(call)
        new = code[:-1] + call + b'\xb1' + b'\x57\xb1'  # return; handler: pop, return
        ex_at = at + 8 + n
        ex = u2(b, ex_at)
        rest = bytes(b[ex_at + 2 + 8 * ex:at + u4(b, len_at)])
        content = struct.pack('>HHI', max(u2(b, at), stack), u2(b, at + 2), len(new)) + new
        content += struct.pack('>H', ex + 1) + bytes(b[ex_at + 2:ex_at + 2 + 8 * ex])
        content += struct.pack('>HHHH', start, end, end + 1, 0) + rest
        old_len = u4(b, len_at)
        b[at:at + old_len] = content
        b[len_at:len_at + 4] = struct.pack('>I', len(content))

    def bytes(self):
        return self.data[:8] + struct.pack('>H', self.count) + self.data[10:self.cp_end] + self.extra + bytes(self.body)


def patch_listener(data):
    c = ClassPatch(data)
    field = c.ref(9, LISTENER, 'this$0', 'L%s;' % COMPONENT)
    hook = c.ref(10, HOOK, 'attach', '(L%s;%s)V' % (COMPONENT, SERVICE))
    # aload_0, getfield this$0, aload_1, invokestatic StartStopHook.attach
    call = b'\x2a\xb4' + struct.pack('>H', field) + b'\x2b\xb8' + struct.pack('>H', hook)
    c.append_guarded('serviceStarted', '(%s)V' % SERVICE, call, 2)
    return c.bytes()


def patch_component(data):
    c = ClassPatch(data)
    hook = c.ref(10, HOOK, 'detach', '()V')
    c.append_guarded('tearDownCarEco', '()V', b'\xb8' + struct.pack('>H', hook), 1)
    return c.bytes()


def patch_joker(data):
    """isAvailableOnSteeringWheel(): return true on the 992 as on other models."""
    c = ClassPatch(data)
    _, at = c.find_code('isAvailableOnSteeringWheel', '()Z')
    code = bytes(c.body[at + 8:at + 8 + u4(c.body, at + 4)])
    if len(code) != 11 or code[:2] != b'\x2a\xb6' or code[4:] != b'\x99\x00\x05\x03\xac\x04\xac':
        raise PatchError('isAvailableOnSteeringWheel is not the expected code')
    c.body[at + 8 + 7] = 0x04
    return c.bytes()


def write_jar(path, files):
    with zipfile.ZipFile(path, 'w', zipfile.ZIP_DEFLATED) as z:
        for name in sorted(files):
            info = zipfile.ZipInfo(name, (2026, 1, 1, 0, 0, 0))
            info.compress_type = zipfile.ZIP_DEFLATED
            z.writestr(info, files[name])


def write_mod(out, mod, jar_files, firmware, about):
    upd = os.path.join(out, 'Mods', mod, 'Update')
    os.makedirs(upd, exist_ok=True)
    write_jar(os.path.join(upd, mod + '.jar'), jar_files)
    for script in ('install.sh', 'uninstall.sh'):
        with open(os.path.join(ROOT, 'templates', script), encoding='ascii') as f:
            s = f.read()
        for k, v in (('@MOD@', mod), ('@FIRMWARE@', firmware), ('@ABOUT@', about)):
            s = s.replace(k, v)
        with open(os.path.join(upd, script), 'w', encoding='ascii', newline='\n') as f:
            f.write(s)
    print('wrote', upd)


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument('lsd_jar')
    ap.add_argument('--firmware', required=True, help='exact release name from firmware.txt, e.g. MH2p_ER_POG35_P2656')
    ap.add_argument('--out', default='out')
    ap.add_argument('--allow-untested', action='store_true', help='build for a firmware nobody has tried yet')
    a = ap.parse_args()
    if not re.fullmatch(r'MH2p_[A-Z]+_PO[A-Z0-9]+_[A-Z][0-9]+', a.firmware):
        sys.exit('error: %r does not look like a Porsche MH2p release name' % a.firmware)

    stock = {}
    with zipfile.ZipFile(a.lsd_jar) as z:
        for n in (COMPONENT, LISTENER, JOKER):
            try:
                stock[n] = z.read(n + '.class')
            except KeyError:
                sys.exit('error: %s.class is not in this jar. Nothing written.' % n)
    known = TESTED.get(a.firmware)
    same = known is not None and all(hashlib.sha256(stock[n]).hexdigest() == h for n, h in known.items())
    if not same:
        why = 'its classes differ from the tested ones' if known else 'nobody has tested this firmware'
        if not a.allow_untested:
            sys.exit('error: %s: %s. Nothing written. Read "Other firmware" in README.md first.' % (a.firmware, why))
        print('WARNING: %s: %s. You are the first to try this.' % (a.firmware, why))
    try:
        listener, component, joker = patch_listener(stock[LISTENER]), patch_component(stock[COMPONENT]), patch_joker(stock[JOKER])
    except PatchError as e:
        sys.exit('error: this firmware is built differently (%s). Nothing written.' % e)

    own = {}
    base = os.path.join(ROOT, 'classes')
    for f in sorted(os.listdir(os.path.join(base, ECO))):
        with open(os.path.join(base, ECO, f), 'rb') as fh:
            own[ECO + f] = fh.read()
    if HOOK + '.class' not in own:
        sys.exit('error: classes/ is incomplete')
    files = dict(own)
    files[LISTENER + '.class'] = listener
    files[COMPONENT + '.class'] = component
    write_mod(a.out, 'StartStopDefaultOff992', files, a.firmware, 'asks for auto start/stop off once after each engine start')
    write_mod(a.out, 'StartStopJoker992', {JOKER + '.class': joker}, a.firmware, 'offers auto start/stop for the steering-wheel key')


if __name__ == '__main__':
    main()
