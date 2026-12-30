"""contrast.py calm.png busy.png x y w h: how well a fret number stands out, with and without effects."""
import subprocess, sys
def lum(f, x, y, w, h):
    r = subprocess.run(['ffmpeg', '-v', 'error', '-i', f, '-vf', f'crop={w}:{h}:{x}:{y},format=rgb24', '-f', 'rawvideo', '-'], capture_output=True).stdout
    v = lambda c: (c / 255) ** 2.2
    return sorted(.2126 * v(r[i]) + .7152 * v(r[i + 1]) + .0722 * v(r[i + 2]) for i in range(0, len(r), 3))
x, y, w, h = map(int, sys.argv[3:7])
for f in sys.argv[1:3]:
    n = lum(f, x, y, w, h); world = lum(f, 0, 100, 1600, 780)
    hi, lo = n[int(len(n) * .93)], n[int(len(n) * .07)]
    print(f"{f.split('/')[-1]}: number {hi:.2f}, darkest around it {lo:.3f}, contrast {(hi + .05) / (lo + .05):.1f}:1; whole picture on average {sum(world) / len(world):.3f}")
