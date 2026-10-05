# -*- coding: utf-8 -*-
# 把 design/SVG 下的 Material Symbols 路径（viewBox "0 -960 960 960"）精确转成 Compose path 指令。
# 转换：cx = sx / 40，cy = (sy + 960) / 40（与 Ic_Chat_New.kt 的做法一致）。
# 支持绝对/相对命令，全部归一成绝对指令输出。
# 用法：python design/svg_to_path.py "M440-280h80v-160..." 或直接读 stdin
import re
import sys

TOKEN = re.compile(r"([MmLlHhVvQqTtCcSsZzAa])|(-?\d*\.?\d+)")

def f(v: float) -> str:
    return f"{v:g}f"

def convert(path_data: str) -> str:
    tokens = [(m.group(1), m.group(2)) for m in TOKEN.finditer(path_data)]
    # 展平成流：命令或数字
    stream = []
    for cmd, num in tokens:
        if cmd:
            stream.append(cmd)
        else:
            stream.append(float(num))

    out = []
    i = 0
    cur_cmd = None  # 当前有效命令（进入新子路径后 m 隐式变 l）
    cx, cy = 0.0, 0.0  # 当前点（源坐标系）
    sx, sy = 0.0, 0.0  # 子路径起点
    n = len(stream)

    def P(x, y):
        return f"{f(x / 40)}, {f((y + 960) / 40)}"

    while i < n:
        t = stream[i]
        if isinstance(t, str):
            if t in "Zz":
                out.append("close()")
                cx, cy = sx, sy
                i += 1
                cur_cmd = None
                continue
            c = t
            # 小写 m 后续隐式参数为相对 lineto
            prev = cur_cmd
            cur_cmd = c
            i += 1
            # 命令本身不输出（参数输出时才知道名字），M 单独处理首个参数
            if c in "Mm":
                x, y = stream[i], stream[i + 1]; i += 2
                if c == "m":
                    x, y = cx + x, cy + y
                sx, sy = x, y
                cx, cy = x, y
                out.append(f"moveTo({P(x, y)})")
                cur_cmd = "l" if c == "m" else "L"
            continue
        # 数字：按 cur_cmd 的参数个数取
        c = cur_cmd
        if c is None:
            raise ValueError("数字出现在任何命令之前")
        cu = c.upper()
        rel = c.islower()
        if cu in "ML":
            x, y = stream[i], stream[i + 1]; i += 2
            if rel: x, y = cx + x, cy + y
            cx, cy = x, y
            out.append(("moveTo" if cu == "M" else "lineTo") + f"({P(x, y)})")
        elif cu == "H":
            x = stream[i]; i += 1
            x = cx + x if rel else x
            cx = x
            out.append(f"horizontalLineTo({f(x / 40)})")
        elif cu == "V":
            y = stream[i]; i += 1
            y = cy + y if rel else y
            cy = y
            out.append(f"verticalLineTo({f((y + 960) / 40)})")
        elif cu in "QT":
            cnt = 4 if cu == "Q" else 2
            vals = stream[i:i + cnt]; i += cnt
            if rel:
                vals = [v + (cx if k % 2 == 0 else cy) for k, v in enumerate(vals)]
            if cu == "Q":
                x1, y1, x2, y2 = vals
                cx, cy = x2, y2
                out.append(f"quadTo({P(x1, y1)}, {P(x2, y2)})")
            else:
                x2, y2 = vals
                cx, cy = x2, y2
                out.append(f"reflectiveQuadTo({P(x2, y2)})")
        elif cu in "CS":
            cnt = 6 if cu == "C" else 4
            vals = stream[i:i + cnt]; i += cnt
            if rel:
                vals = [v + (cx if k % 2 == 0 else cy) for k, v in enumerate(vals)]
            if cu == "C":
                x1, y1, x2, y2, x3, y3 = vals
                cx, cy = x3, y3
                out.append(f"curveTo({P(x1, y1)}, {P(x2, y2)}, {P(x3, y3)})")
            else:
                x2, y2, x3, y3 = vals
                cx, cy = x3, y3
                out.append(f"reflectiveCurveTo({P(x2, y2)}, {P(x3, y3)})")
        elif cu == "A":
            raise ValueError("圆弧命令需人工转换")
        else:
            raise ValueError(f"未知命令 {c}")
    return "\n            ".join(out)

if __name__ == "__main__":
    data = sys.argv[1] if len(sys.argv) > 1 else sys.stdin.read().strip()
    print(convert(data))
