#!/usr/bin/env python3
"""Generate lossless PNG launcher resources from the finalized Splix master artwork."""
from pathlib import Path
import subprocess
import sys
import tempfile
from PIL import Image

source = Path(sys.argv[1])
output = Path(sys.argv[2])
if not source.is_file():
    raise SystemExit(f"Splix master artwork not found: {source}")

with tempfile.TemporaryDirectory(prefix="splix-logo-") as temp_dir:
    decoded = Path(temp_dir) / "splix_master.png"
    subprocess.run(["dwebp", str(source), "-o", str(decoded)], check=True)
    master = Image.open(decoded).convert("RGB")
if master.width != master.height or master.width < 256:
    raise SystemExit(f"Unexpected Splix master dimensions: {master.size}")
if master.size != (512, 512):
    master = master.resize((512, 512), Image.Resampling.LANCZOS)

def save_png(image: Image.Image, path: Path) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    image.save(path, format="PNG", optimize=True)

for folder, size in (
    ("mipmap-nodpi", 512),
    ("mipmap-mdpi", 48),
    ("mipmap-hdpi", 72),
    ("mipmap-xhdpi", 96),
    ("mipmap-xxhdpi", 144),
    ("mipmap-xxxhdpi", 192),
):
    icon = master if size == 512 else master.resize((size, size), Image.Resampling.LANCZOS)
    save_png(icon, output / folder / "ic_launcher.png")
    save_png(icon, output / folder / "ic_launcher_round.png")

# Remove the pure-black matte from the adaptive foreground. Recover the
# unassociated RGB before writing alpha so antialiased edges stay bright.
foreground = master.resize((432, 432), Image.Resampling.LANCZOS).convert("RGBA")
pixels = foreground.load()
for y in range(foreground.height):
    for x in range(foreground.width):
        red, green, blue, _ = pixels[x, y]
        alpha = max(red, green, blue)
        if alpha <= 8:
            alpha = 0
        if alpha:
            red = min(255, round(red * 255 / alpha))
            green = min(255, round(green * 255 / alpha))
            blue = min(255, round(blue * 255 / alpha))
        else:
            red = green = blue = 0
        pixels[x, y] = (red, green, blue, alpha)
save_png(foreground, output / "drawable-nodpi" / "ic_launcher_foreground.png")
print("SPLIX_PNG_ASSETS_GENERATED")
