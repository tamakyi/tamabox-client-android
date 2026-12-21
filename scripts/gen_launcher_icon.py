"""从 Q 版 momoko 透明底插画生成 Android 自适应图标各密度前景图。

用法:
    python scripts/gen_launcher_icon.py <透明底 2048x2048 源图>

输出（108dp 画布，角色内容约占 55.5dp，圆形裁切留约 2.2dp 余量）:
    app/src/main/res/drawable-{m,h,xh,xxh,xxxh}dpi/ic_launcher_foreground.png
    app/src/main/res/drawable-{m,h,xh,xxh,xxxh}dpi/ic_launcher_monochrome.png
背景色由 values/colors.xml 的 ic_launcher_background 提供（#FF2E3440）。
"""

from pathlib import Path
import sys

import numpy as np
from PIL import Image

# 108dp 自适应画布内，源图（含留白）缩放后的边长（dp）。
# 源图角色占边长约 86.7%，因此角色约 55.5dp；最远像素距圆心约 33.8dp，
# 72dp 圆形裁切（半径 36dp）四周仍留约 2.2dp 余量，发梢不会切到。
IMAGE_SIZE_DP = 64.0

DENSITIES = {
    "mdpi": 1.0,
    "hdpi": 1.5,
    "xhdpi": 2.0,
    "xxhdpi": 3.0,
    "xxxhdpi": 4.0,
}

RES = Path(__file__).resolve().parent.parent / "app/src/main/res"


def resize_premultiplied(img: Image.Image, size: int) -> Image.Image:
    """预乘 alpha 后缩放，避免透明边缘在深色背景上出现浅色描边。"""
    arr = np.asarray(img.convert("RGBA"), dtype=np.float32)
    a = arr[..., 3:4] / 255.0
    pm = np.concatenate([arr[..., :3] * a, arr[..., 3:4]], axis=2)
    pm_img = Image.fromarray(np.clip(pm + 0.5, 0, 255).astype(np.uint8), "RGBA")
    resized = np.asarray(pm_img.resize((size, size), Image.LANCZOS), dtype=np.float32)
    ra = resized[..., 3:4]
    rgb = np.divide(resized[..., :3] * 255.0, ra, out=np.zeros_like(resized[..., :3]), where=ra > 0)
    out = np.concatenate([np.clip(rgb, 0, 255), ra], axis=2)
    return Image.fromarray((out + 0.5).astype(np.uint8), "RGBA")


def main() -> None:
    if len(sys.argv) != 2:
        raise SystemExit(__doc__)
    src = Image.open(sys.argv[1]).convert("RGBA")

    # 以不透明像素的包围盒居中裁成正方形，让角色在画布中视觉居中。
    bbox = src.getchannel("A").point(lambda v: 255 if v > 16 else 0).getbbox()
    if bbox is None:
        raise SystemExit("源图没有不透明内容")
    left, top, right, bottom = bbox
    side = max(right - left, bottom - top)
    cx, cy = (left + right) // 2, (top + bottom) // 2
    half = side // 2 + 1
    square = Image.new("RGBA", (half * 2, half * 2), (0, 0, 0, 0))
    square.paste(src, (half - cx, half - cy))
    print(f"source {src.size}, content bbox {bbox}, square {square.size}")

    for name, scale in DENSITIES.items():
        canvas_px = int(round(108 * scale))
        fg_px = int(round(IMAGE_SIZE_DP * scale))
        fg = resize_premultiplied(square, fg_px)

        canvas = Image.new("RGBA", (canvas_px, canvas_px), (0, 0, 0, 0))
        off = (canvas_px - fg_px) // 2
        canvas.alpha_composite(fg, (off, off))

        # 单色（Android 13+ 主题图标）只用 alpha 轮廓，系统负责着色。
        alpha = canvas.getchannel("A")
        mono = Image.new("RGBA", (canvas_px, canvas_px), (255, 255, 255, 255))
        mono.putalpha(alpha)

        out_dir = RES / f"drawable-{name}"
        out_dir.mkdir(parents=True, exist_ok=True)
        canvas.save(out_dir / "ic_launcher_foreground.png", optimize=True)
        mono.save(out_dir / "ic_launcher_monochrome.png", optimize=True)
        print(f"{name}: canvas {canvas_px}px, foreground {fg_px}px")


if __name__ == "__main__":
    main()
