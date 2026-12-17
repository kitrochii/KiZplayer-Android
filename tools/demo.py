"""Rebuild the bundled First Light assets from KiZplayer native/src/demo.rs."""
import struct
import wave
import zlib
from math import sin, tau, exp
from pathlib import Path

assets = Path(__file__).resolve().parents[1] / 'app/src/main/assets'
assets.mkdir(exist_ok=True)
roots = [146.83, 110, 130.81, 98]
rate = 44100
samples = bytearray()
for i in range(24 * rate):
    t = i / rate
    total = 0
    for delay in range(4):
        time = t - delay * .375
        if time < 0:
            break
        step = int(time / .25)
        u = time % .25
        phase = u * roots[step // 12 % 4] * tau * [2, 3, 4, 5, 3, 4][step % 6]
        env = min(u * 75, 1) * exp(-11 * u) * min((.25 - u) * 100, 1)
        total += env * (sin(phase) + .16 * sin(2 * phase)) * .36 ** delay
    b = t % 3
    bass = sin(roots[int(t / 3) % 4] * tau * b * .5) * min(b * 6, 1) * min((3 - b) * 3, 1)
    sample = (total * .19 + bass * .14) * min((24 - t) * .65, 1)
    samples.extend(struct.pack('<h', int(sample * 32767)))
with wave.open(str(assets / 'first-light.wav'), 'wb') as out:
    out.setparams((1, 2, rate, 0, 'NONE', 'NONE'))
    out.writeframes(samples)


def pixel(x, y):
    if y > 258:
        if abs(x - 200) < (22 + (y - 258) * .6) * (1 + sin(y * .53)) and y % 16 < 5:
            return bytes([251, 143, 153])
        return bytes([39, 32, 74])
    if y > 203 + sin(x * .036) * 20 + sin(x * .08) * 10 - abs(x - 200) * .33:
        return bytes([43, 31, 79])
    if (x - 200)**2 + (y - 157)**2 < 83**2 and (y < 160 or y % 16 < 11):
        return bytes([255, 223, 163])
    return bytes([int(36 + y * .94), int(25 + y * .36), int(96 + y * .32)])


def chunk(name, data):
    return struct.pack('>I', len(data)) + name + data + struct.pack('>I', zlib.crc32(name + data))


rows = b''.join(b'\0' + b''.join(pixel(x, y) for x in range(400)) for y in range(400))
header = struct.pack('>IIBBBBB', 400, 400, 8, 2, 0, 0, 0)
(assets / 'first-light.png').write_bytes(b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', header)
                                         + chunk(b'IDAT', zlib.compress(rows)) + chunk(b'IEND', b''))
