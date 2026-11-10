"""Builds docs/wireframes/flowark-linking-classes.html (class diagrams and dialect files for review).

Run from the repository root:
    python docs/wireframes/src/build-linking-classes.py [path/to/mermaid.min.js]
With a local mermaid.min.js (mermaid 10.9.1) the page works offline; without one it loads mermaid from jsDelivr.
"""
import os
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__)))))
SRC = os.path.join(ROOT, 'docs', 'wireframes', 'src')
OUT = os.path.join(ROOT, 'docs', 'wireframes', 'flowark-linking-classes.html')
CDN = 'https://cdn.jsdelivr.net/npm/mermaid@10.9.1/dist/mermaid.min.js'

styles = open(os.path.join(ROOT, 'apps', 'flowark-web', 'src', 'styles.css'), encoding='utf-8').read()
html = open(os.path.join(SRC, 'linking-classes.template.html'), encoding='utf-8').read()
html = html.replace('/*APP_STYLES*/', styles)
if len(sys.argv) > 1:
    lib = open(sys.argv[1], encoding='utf-8').read().replace('</script', '<\\/script')
    html = html.replace('/*MERMAID*/', lib)
else:
    html = html.replace('<script>\n/*MERMAID*/\n</script>', '<script src="' + CDN + '"></script>')
with open(OUT, 'w', encoding='utf-8', newline='\n') as f:
    f.write(html)
print('wrote', OUT, len(html), 'bytes')
