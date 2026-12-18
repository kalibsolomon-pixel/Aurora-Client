"""Build the mod icon and title-screen textures from the approved Aurora SVG.

Run python tools/gen_aurora_brand.py with resvg-py 0.5.0 and Pillow.
"""
from xml.etree import ElementTree

import resvg_py

import prepare_brand


def main():
    root = prepare_brand.ROOT
    mark = ElementTree.parse(root / "branding/aurora.svg").getroot()
    path = mark.find("{http://www.w3.org/2000/svg}path").attrib["d"]
    icon = f'''<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 100 100" width="1024" height="1024">
  <title>Aurora Client</title>
  <linearGradient id="tile" x2="0" y2="1">
    <stop stop-color="#272b38"/>
    <stop offset="1" stop-color="#080910"/>
  </linearGradient>
  <rect x="4" y="4" width="92" height="92" rx="22" fill="url(#tile)"/>
  <path transform="translate(12.38 13.66) scale(.76)" fill="#fff" d="{path}"/>
</svg>
'''
    (root / "branding/aurora-icon.svg").write_text(icon, encoding="utf-8", newline="\n")
    (root / "icon.png").write_bytes(resvg_py.svg_to_bytes(svg_string=icon))
    prepare_brand.main()


if __name__ == "__main__":
    main()
