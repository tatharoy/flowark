"""Builds the Flowark documentation site (docs/site/) from the chapter fragments in docs/site-src/.

    python docs/site-src/build.py                         # build docs/site/
    python docs/site-src/build.py --check                 # build, then fail on stale facts and broken links
    python docs/site-src/build.py --refresh-facts http://localhost:8080   # save the API's OpenAPI spec first

Standard library only. The site needs no server: open docs/site/index.html, or host the folder anywhere static
(GitHub Pages included).

Chapter fragments (docs/site-src/chapters/<slug>.html) are plain HTML with a few conventions:

  <figure data-shot="name">Caption</figure>      a screenshot: images/name.light.png (+ name.dark.png), numbered
  <figure data-diagram="name">Caption</figure>   an inline SVG from diagrams/name.svg (theme-aware), numbered
  <pre data-lang="bash" data-verify="run">...    a code block; the text is raw (the build escapes it). data-verify
                                                 says how verify.py checks it: run, serve, docker, manual, skip
  {{enum:PlatformType}}                          the wire values of a model enum, read from the Java source
  {{dialects}}                                   the table of shipped vendor dialects, read from flowark-dialects
  {{prompts}}                                    the onboarding prompts, read from onboarding/dist/index.json
  {{version}}                                    the API version from apps/flowark-api-service/build.gradle
"""
import argparse
import datetime
import html
import json
import os
import re
import shutil
import subprocess
import sys
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
OUT = os.path.join(ROOT, 'docs', 'site')
FACTS = os.path.join(HERE, 'facts')
ENUMS = os.path.join(ROOT, 'apps', 'flowark-model', 'src', 'main', 'java', 'com', 'flowark', 'model', 'enums')
DIALECTS = os.path.join(ROOT, 'apps', 'flowark-dialects', 'src', 'main', 'resources', 'flowark', 'dialects')

problems = []


def problem(page, message):
    problems.append(f'{page}: {message}')


def read(path):
    with open(path, encoding='utf-8') as f:
        return f.read()


def write(path, text):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, 'w', encoding='utf-8', newline='\n') as f:
        f.write(text)


def slugify(text):
    text = re.sub(r'<[^>]+>', '', text)
    text = html.unescape(text).lower()
    text = re.sub(r'[^a-z0-9]+', '-', text).strip('-')
    return text or 'section'


def strip_tags(text):
    text = re.sub(r'<(script|style|svg)[\s\S]*?</\1>', ' ', text)
    return re.sub(r'\s+', ' ', html.unescape(re.sub(r'<[^>]+>', ' ', text))).strip()


# ----------------------------------------------------------------------------------------------------------------------
# facts read from the code, so generated parts of the docs never go stale


def version():
    m = re.search(r"^version\s*=\s*'([^']+)'", read(os.path.join(ROOT, 'apps', 'flowark-api-service', 'build.gradle')), re.M)
    return m.group(1) if m else 'dev'


def commit():
    try:
        out = subprocess.run(['git', 'rev-parse', '--short', 'HEAD'], cwd=ROOT, capture_output=True, text=True, check=True)
        dirty = subprocess.run(['git', 'status', '--porcelain'], cwd=ROOT, capture_output=True, text=True).stdout.strip()
        return out.stdout.strip() + ('+changes' if dirty else '')
    except (OSError, subprocess.CalledProcessError):
        return 'unknown'


def enum_values(name):
    path = os.path.join(ENUMS, name + '.java')
    if not os.path.exists(path):
        raise SystemExit(f'Unknown enum {name} ({path})')
    src = read(path)
    body = src[src.index('{') + 1:]
    body = body[:body.index(';')] if ';' in body else body
    body = re.sub(r'/\*[\s\S]*?\*/|//[^\n]*', '', body)
    return [m.group(1).lower() for m in re.finditer(r'\b([A-Z][A-Z0-9_]*)\s*(?:\([^)]*\))?\s*(?:,|$)', body)]


def dialects():
    rows = []
    index = read(os.path.join(DIALECTS, 'index.yaml'))
    for rel in re.findall(r'^\s*-\s*(\S+\.yaml)\s*$', index, re.M):
        text = read(os.path.join(DIALECTS, *rel.split('/')))
        get = lambda key: (re.search(rf'^{key}:\s*(.+)$', text, re.M) or [None, ''])[1].strip()
        links_block = text.split('\nlinks:', 1)[1] if '\nlinks:' in text else ''
        kinds = re.findall(r'^  ([a-z_]+):', links_block, re.M)
        aliases = get('aliases').strip('[]')
        examples = os.path.exists(os.path.join(DIALECTS, *rel.replace('.yaml', '.examples.yaml').split('/')))
        rows.append((get('vendor'), get('label'), aliases, kinds, rel, examples))
    return rows


def prompts():
    path = os.path.join(ROOT, 'onboarding', 'dist', 'index.json')
    data = json.loads(read(path)) if os.path.exists(path) else []
    return data['prompts'] if isinstance(data, dict) else data


def expand_tokens(page, body):
    def enum(m):
        return '<ul class="chips">' + ''.join(f'<li><code>{v}</code></li>' for v in enum_values(m.group(1))) + '</ul>'

    def dialect_table(_):
        rows = ''.join(
            f'<tr><td><code>{v}</code></td><td>{html.escape(label)}</td><td>{html.escape(aliases) or "—"}</td>'
            f'<td>{" ".join(f"<code>{k}</code>" for k in kinds)}</td><td><code>{rel}</code>'
            f'{"" if ex else " <span class=badge>no examples</span>"}</td></tr>'
            for v, label, aliases, kinds, rel, ex in dialects())
        return ('<div class="table-wrap"><table><thead><tr><th>Vendor key</th><th>Label</th><th>Aliases</th>'
                '<th>Link kinds</th><th>File</th></tr></thead><tbody>' + rows + '</tbody></table></div>')

    def prompt_table(_):
        rows = ''.join(
            f'<tr><td><code>{p["name"]}</code></td><td>{html.escape(p["title"])}</td><td>{html.escape(p["description"])}</td>'
            f'<td>{html.escape(p.get("runAfter") or "first")}</td></tr>' for p in prompts())
        if not rows:
            problem(page, 'onboarding/dist/index.json is missing: run python onboarding/build.py')
        return ('<div class="table-wrap"><table><thead><tr><th>Name</th><th>Title</th><th>What it does</th>'
                '<th>Run after</th></tr></thead><tbody>' + rows + '</tbody></table></div>')

    body = re.sub(r'\{\{enum:(\w+)\}\}', enum, body)
    body = re.sub(r'\{\{dialects\}\}', dialect_table, body)
    body = re.sub(r'\{\{prompts\}\}', prompt_table, body)
    return body.replace('{{version}}', VERSION)


# ----------------------------------------------------------------------------------------------------------------------
# page processing

SUB = ' class="sub"'
VERIFY_LABELS = {'run': 'verified', 'serve': 'verified', 'docker': 'verified with Docker', 'manual': 'checked by hand'}


def code_blocks(page, body, blocks, results):
    count = [0]

    def repl(m):
        attrs, text = m.group(1), m.group(2)
        lang = (re.search(r'data-lang="([^"]*)"', attrs) or [None, ''])[1]
        verify = (re.search(r'data-verify="([^"]*)"', attrs) or [None, ''])[1]
        title = (re.search(r'data-title="([^"]*)"', attrs) or [None, ''])[1]
        text = html.unescape(text).strip('\n')
        count[0] += 1
        block_id = f'{page}-{count[0]}'
        badge = ''
        if verify:
            meta = {k: v for k, v in re.findall(r'data-([a-z-]+)="([^"]*)"', attrs)}
            blocks.append({'id': block_id, 'page': page, 'mode': verify, 'cwd': meta.get('cwd', '.'),
                           'ready': meta.get('ready'), 'timeout': int(meta.get('timeout', '600')),
                           'env': meta.get('env'), 'reason': meta.get('reason'), 'text': text})
            r = results.get(block_id)
            if r and r.get('text') == text and r.get('status') == 'passed':
                badge = f'<span class="verified" title="verify.py ran this block">✓ {VERIFY_LABELS.get(verify, "verified")} {r["date"]}</span>'
            elif r and r.get('text') == text and r.get('status') == 'skipped':
                badge = f'<span class="verified skip" title="{html.escape(r.get("reason") or "")}">not run here: {html.escape(r.get("reason") or "")}</span>'
        escaped = html.escape(text)
        if lang in ('bash', 'sh', 'shell', 'powershell', 'yaml', 'dockerfile', 'properties'):
            escaped = re.sub(r'(?m)^(\s*#.*)$', r'<span class="c">\1</span>', escaped)
        label = title or lang
        head = f'<div class="label">{html.escape(label)}{badge}</div>' if (label or badge) else ''
        return f'<div class="codeblock" id="{block_id}">{head}<pre><code>{escaped}</code></pre></div>'

    return re.sub(r'<pre((?:\s+[a-z-]+="[^"]*")*)>([\s\S]*?)</pre>', repl, body)


def png_size(path):
    """Width and height from a PNG header, so the page reserves the space before a lazy image loads."""
    try:
        with open(path, 'rb') as f:
            head = f.read(24)
        return (int.from_bytes(head[16:20], 'big'), int.from_bytes(head[20:24], 'big')) if head[:8] == b'\x89PNG\r\n\x1a\n' else None
    except OSError:
        return None


def figures(page, body, images, chapter_no):
    count = [0]

    def repl(m):
        attrs, caption = m.group(1), m.group(2).strip()
        count[0] += 1
        number = f'{chapter_no}.{count[0]}' if chapter_no else str(count[0])
        cls = (re.search(r'class="([^"]*)"', attrs) or [None, ''])[1]
        shot = re.search(r'data-shot="([^"]+)"', attrs)
        diagram = re.search(r'data-diagram="([^"]+)"', attrs)
        alt = html.escape(strip_tags(caption), quote=True)
        if shot:
            name = shot.group(1)
            light, dark = f'images/{name}.light.png', f'images/{name}.dark.png'
            if not os.path.exists(os.path.join(HERE, light)):
                problem(page, f'missing screenshot {light} (run npm run docs:capture)')
            images.add(light)
            has_dark = os.path.exists(os.path.join(HERE, dark))
            if has_dark:
                images.add(dark)
            dark_attr = f' data-dark="{dark}"' if has_dark else ''
            size = png_size(os.path.join(HERE, light))
            size_attr = f' width="{size[0]}" height="{size[1]}"' if size else ''
            inner = (f'<div class="frame"><img src="{light}" data-light="{light}"{dark_attr} alt="{alt}"{size_attr} '
                     f'loading="lazy" decoding="async"></div>')
        elif diagram:
            path = os.path.join(HERE, 'diagrams', diagram.group(1) + '.svg')
            if not os.path.exists(path):
                problem(page, f'missing diagram diagrams/{diagram.group(1)}.svg')
                inner = '<div class="frame"></div>'
            else:
                svg = read(path).strip()
                svg = svg.replace('<svg ', f'<svg role="img" aria-label="{alt}" ', 1)
                inner = f'<div class="frame">{svg}</div>'
            cls = (cls + ' diagram').strip()
        else:
            return m.group(0)
        cls_attr = f' class="{cls}"' if cls else ''
        fig_id = 'fig-' + number.replace('.', '-')
        return (f'<figure id="{fig_id}"{cls_attr}>{inner}'
                f'<figcaption><b>Figure {number}.</b> {caption}</figcaption></figure>')

    return re.sub(r'<figure((?:\s+[a-z-]+="[^"]*")*)>([\s\S]*?)</figure>', repl, body)


def headings(body):
    toc, seen = [], set()

    def repl(m):
        level, attrs, text = m.group(1), m.group(2), m.group(3)
        found = re.search(r'id="([^"]+)"', attrs)
        hid = found.group(1) if found else slugify(text)
        base, n = hid, 2
        while hid in seen:
            hid, n = f'{base}-{n}', n + 1
        seen.add(hid)
        attrs = re.sub(r'\s*id="[^"]*"', '', attrs)
        toc.append((level, hid, strip_tags(text)))
        return f'<h{level} id="{hid}"{attrs}>{text}<a class="anchor" href="#{hid}" aria-label="Link to this section">#</a></h{level}>'

    body = re.sub(r'<h([23])((?:\s+[a-z-]+="[^"]*")*)>([\s\S]*?)</h\1>', repl, body)
    return body, toc


def wrap_tables(body):
    return re.sub(r'(?<!<div class="table-wrap">)<table>([\s\S]*?)</table>', r'<div class="table-wrap"><table>\1</table></div>', body)


def ids_of(body):
    return set(re.findall(r'\sid="([^"]+)"', body))


# ----------------------------------------------------------------------------------------------------------------------
# fact checks (--check): names in the docs that must exist in the code


def load_openapi():
    path = os.path.join(FACTS, 'openapi.json')
    if not os.path.exists(path):
        return None
    spec = json.loads(read(path))
    return {re.sub(r'\{[^}]+\}', '{}', p) for p in spec.get('paths', {})}


def config_keys():
    keys = set()
    res = os.path.join(ROOT, 'apps', 'flowark-api-service', 'src', 'main', 'resources')
    for name in os.listdir(res):
        if not re.match(r'application.*\.ya?ml$', name):
            continue
        stack = []
        for line in read(os.path.join(res, name)).splitlines():
            if not line.strip() or line.strip().startswith('#') or line.strip().startswith('-'):
                continue
            m = re.match(r'^(\s*)([A-Za-z0-9_.\-]+):', line)
            if not m:
                continue
            depth = len(m.group(1)) // 2
            stack = stack[:depth] + [m.group(2)]
            keys.add('.'.join(stack))
    for dirpath, _, files in os.walk(os.path.join(ROOT, 'apps')):
        if 'node_modules' in dirpath or os.sep + 'build' in dirpath:
            continue
        for f in files:
            if f.endswith('.java'):
                for k in re.findall(r'\$\{([a-z0-9.\-]+)', read(os.path.join(dirpath, f))):
                    keys.add(k)
    return keys


def env_names():
    names, sources = set(), []
    for dirpath, dirs, files in os.walk(ROOT):
        # flowcli is skipped: its catalog names the variables it sets and must not vouch for itself
        dirs[:] = [d for d in dirs if d not in ('node_modules', 'build', '.git', '.gradle', 'site', 'site-src', 'dist-mock', '.claude', 'test-results', 'flowcli')]
        for f in files:
            if f.endswith(('.java', '.yml', '.yaml', '.ts', '.mjs', '.template', '.json', '.py', '.sh', '.tpl', '.example', '.gradle')) or f in ('Dockerfile', 'docker-compose.yml'):
                sources.append(os.path.join(dirpath, f))
    for path in sources:
        try:
            names.update(re.findall(r'\b([A-Z][A-Z0-9]*_[A-Z0-9_]+)\b', read(path)))
        except UnicodeDecodeError:
            pass
    return names


def agent_fields():
    """Field names of the agent service's settings models (apps/flowark-agent/src/flowark_agent/config.py)."""
    path = os.path.join(ROOT, 'apps', 'flowark-agent', 'src', 'flowark_agent', 'config.py')
    if not os.path.exists(path):
        return set()
    return set(re.findall(r'^\s+([a-z_]+): ', read(path), re.M))


def agent_env_known(env, fields):
    """FLOWARK_AGENT__CLARIFY__MAX is agent.clarify.max: every part after AGENT must be a settings field."""
    parts = env.split('__')
    return parts[0] == 'FLOWARK_AGENT' and len(parts) > 1 and all(p.lower() in fields for p in parts[1:])


def relaxed(prop):
    return re.sub(r'[-.]', '', prop.lower())


NOT_PROPERTY_ENDINGS = {'db', 'example', 'com', 'json', 'yml', 'yaml', 'md', 'html', 'jar', 'zip'}


def api_path_known(path, paths):
    """A path in the docs matches a spec path when every segment is equal or the spec has a parameter there."""
    segs = path.split('/')
    for spec in paths:
        parts = spec.split('/')
        if len(parts) >= len(segs) and all(a == b or b == '{}' or a.startswith('{') for a, b in zip(segs, parts)):
            return True
    return False


CATALOG = os.path.join(ROOT, 'apps', 'flowcli', 'internal', 'catalog', 'catalog.json')


def check_catalog(envs, relaxed_keys, fields):
    """Every setting flowcli sets or asks for must exist in Flowark, and its credential guides must match the web app's."""
    if not os.path.exists(CATALOG):
        return
    cat = json.loads(read(CATALOG))
    names = []  # (where, env name, is a name flowcli chooses itself)

    def add(where, item):
        env = item.get('env') or item.get('key')
        if env:
            names.append((where, env, bool(item.get('free'))))

    for d in cat.get('databases', []):
        for f in d.get('fields', []) + d.get('sets', []):
            add('database ' + d['id'], f)
    for key, s in cat.get('common', {}).items():
        add('common ' + key, s)
    for g in cat.get('mirrors', {}).get('groups', []):
        for f in g.get('fields', []):
            add('mirror ' + g['id'], f)
    for t in cat.get('tools', []):
        for s in t.get('settings', []):
            add('tool ' + t['id'], s)
    for l in cat.get('llm', []):
        for s in l.get('fields', []) + l.get('sets', []):
            add('AI service ' + l['id'], s)
    for where, env, free in names:
        if free:
            continue
        if '__' in env:
            if not agent_env_known(env, fields):
                problem('flowcli', f'{where}: {env} does not match a field in the agent service config.py')
        elif env not in envs and relaxed(env.replace('_', '.')) not in relaxed_keys:
            problem('flowcli', f'{where}: {env} is not used anywhere in the code or config')

    guides_path = os.path.join(ROOT, 'apps', 'flowark-web', 'src', 'components', 'settings', 'connectorGuides.ts')
    if os.path.exists(guides_path):
        guides = read(guides_path).replace('\\', '')
        for t in cat.get('tools', []):
            for scope in t.get('guide', {}).get('scopes', []):
                if scope not in guides:
                    problem('flowcli', f'{t["id"]}: scope "{scope}" is not in the web app connectorGuides.ts')
            for s in t.get('settings', []):
                if s.get('env') and s['env'] not in guides:
                    problem('flowcli', f'{t["id"]}: {s["env"]} is not in the web app connectorGuides.ts')


def check_facts(pages):
    paths = load_openapi()
    if paths is None:
        problem('facts', 'docs/site-src/facts/openapi.json is missing: run build.py --refresh-facts http://localhost:8080')
    keys = config_keys()
    relaxed_keys = {relaxed(k) for k in keys}
    envs = env_names()
    fields = agent_fields()
    check_catalog(envs, relaxed_keys, fields)
    scripts = json.loads(read(os.path.join(ROOT, 'apps', 'flowark-web', 'package.json')))['scripts']
    for slug, body in pages.items():
        codes = [html.unescape(c) for c in re.findall(r'<code>([\s\S]*?)</code>', body)]
        text = '\n'.join(codes)
        for path in set(re.findall(r'(/api/v1/[A-Za-z0-9_{}/\-.]+)', text)):
            if paths is not None and not api_path_known(path.rstrip('/.'), paths):
                problem(slug, f'API path {path} is not in the OpenAPI spec')
        for prop in set(re.findall(r'(?<![\w./\-])(flowark\.[a-z][a-z\-]*(?:\.[a-z][a-z\-]*)+)', text)):
            if prop.rsplit('.', 1)[1] in NOT_PROPERTY_ENDINGS:
                continue  # a file or host name, such as flowark.db or flowark.acme.example
            if prop not in keys and not any(k.startswith(prop + '.') for k in keys):
                problem(slug, f'property {prop} is not in application*.yml or any @Value')
        for env in set(re.findall(r'\b(FLOWARK_[A-Z0-9_]+)\b', text)):
            if '__' in env:
                if not agent_env_known(env, fields):
                    problem(slug, f'agent setting {env} does not match a field in apps/flowark-agent/src/flowark_agent/config.py')
                continue
            if env not in envs and relaxed(env.replace('_', '.')) not in relaxed_keys:
                problem(slug, f'environment variable {env} is not used anywhere in the code or config')
        for script in set(re.findall(r'npm run ([a-z][\w:-]*)', text)):
            if script not in scripts:
                problem(slug, f'npm script "{script}" is not in apps/flowark-web/package.json')
        for module in set(re.findall(r':apps:([a-z\-]+):', text)):
            if not os.path.isdir(os.path.join(ROOT, 'apps', module)):
                problem(slug, f'Gradle module :apps:{module} does not exist')
        for code in codes:
            c = code.strip()
            if re.fullmatch(r'(?:apps|docs|onboarding|config|gradle|dialects|\.run|\.vscode|\.claude)/[\w./\-*{}<>]+', c) and not re.search(r'[<{*]', c):
                if c.startswith('docs/site/'):
                    continue
                if not os.path.exists(os.path.join(ROOT, *c.rstrip('/').split('/'))):
                    problem(slug, f'file {c} does not exist')


# ----------------------------------------------------------------------------------------------------------------------


def nav_html(nav, current):
    out, n = [], 0
    for part in nav['parts']:
        out.append(f'    <div class="part">{html.escape(part["title"])}</div>')
        for p in part['pages']:
            n += 1
            num = '' if p['slug'] == 'index' else f'{n - 1:02d}'
            cls = ' class="current" aria-current="page"' if p['slug'] == current else ''
            out.append(f'    <a href="{p["slug"]}.html"{cls}><span class="n">{num}</span><span>{html.escape(p["title"])}</span></a>')
    return '\n'.join(out)


def main():
    global VERSION
    parser = argparse.ArgumentParser()
    parser.add_argument('--check', action='store_true', help='fail on stale facts and broken links')
    parser.add_argument('--refresh-facts', metavar='API_URL', help='save API_URL/v3/api-docs as facts/openapi.json first')
    args = parser.parse_args()

    if args.refresh_facts:
        with urllib.request.urlopen(args.refresh_facts.rstrip('/') + '/v3/api-docs', timeout=30) as r:
            spec = json.loads(r.read().decode('utf-8'))
        write(os.path.join(FACTS, 'openapi.json'), json.dumps(spec, indent=1, sort_keys=True) + '\n')
        print('saved facts/openapi.json:', len(spec.get('paths', {})), 'paths')

    VERSION = version()
    nav = json.loads(read(os.path.join(HERE, 'nav.json')))
    flat = [p for part in nav['parts'] for p in part['pages']]
    results_path = os.path.join(FACTS, 'verify-results.json')
    results = json.loads(read(results_path)) if os.path.exists(results_path) else {}
    layout = read(os.path.join(HERE, 'layout.html'))
    build_id = datetime.datetime.now().strftime('%Y%m%d%H%M%S')
    today = datetime.date.today().isoformat()
    sha = commit()

    blocks, images, processed, tocs, search = [], set(), {}, {}, []
    chapter_no = 0
    for p in flat:
        slug = p['slug']
        src = os.path.join(HERE, 'chapters', slug + '.html')
        if not os.path.exists(src):
            problem(slug, 'chapter file is missing')
            continue
        number = '' if slug == 'index' else str(chapter_no)
        body = read(src)
        body = expand_tokens(slug, body)
        body = code_blocks(slug, body, blocks, results)
        body = figures(slug, body, images, number)
        body, toc = headings(body)
        body = wrap_tables(body)
        processed[slug], tocs[slug] = body, toc
        chapter_no += 1

    # links between pages: every page and anchor must exist
    anchors = {slug: ids_of(body) for slug, body in processed.items()}
    for slug, body in processed.items():
        for href in re.findall(r'href="([^"#:]+\.html)?(#[^"]*)?"', body):
            target, anchor = href[0] or (slug + '.html'), href[1][1:] if href[1] else ''
            tslug = target[:-5]
            if tslug not in anchors:
                problem(slug, f'link to missing page {target}')
            elif anchor and anchor not in anchors[tslug]:
                problem(slug, f'link to missing anchor {target}#{anchor}')
        for src in re.findall(r'<img[^>]+src="([^"]+)"', body):
            if not src.startswith(('http', 'data:')) and not os.path.exists(os.path.join(HERE, src)):
                problem(slug, f'image {src} is missing')

    # write pages
    # empty the folder rather than delete it, so a web server serving it keeps working
    os.makedirs(OUT, exist_ok=True)
    for entry in os.listdir(OUT):
        target = os.path.join(OUT, entry)
        shutil.rmtree(target) if os.path.isdir(target) else os.remove(target)
    for i, p in enumerate(flat):
        slug = p['slug']
        if slug not in processed:
            continue
        body, toc = processed[slug], tocs[slug]
        prev_p = flat[i - 1] if i > 0 else None
        next_p = flat[i + 1] if i + 1 < len(flat) else None
        pager = '<nav class="pager" aria-label="Previous and next">'
        if prev_p:
            pager += f'<a class="prev" href="{prev_p["slug"]}.html"><span>← Previous</span><b>{html.escape(prev_p["title"])}</b></a>'
        if next_p:
            pager += f'<a class="next" href="{next_p["slug"]}.html"><span>Next →</span><b>{html.escape(next_p["title"])}</b></a>'
        pager += '</nav>'
        toc_html = ''
        if len(toc) > 1:
            toc_html = '    <b>On this page</b>\n' + '\n'.join(
                f'    <a href="#{hid}"{SUB if level == "3" else ""}>{html.escape(text)}</a>' for level, hid, text in toc)
        part = next(pt['title'] for pt in nav['parts'] if p in pt['pages'])
        eyebrow = '' if slug == 'index' else f'      <div class="eyebrow">{html.escape(part)}</div>'
        lede = f'      <p class="lede">{p["lede"]}</p>' if p.get('lede') else ''
        page_html = (layout.replace('{{nav}}', nav_html(nav, slug)).replace('{{toc}}', toc_html)
                     .replace('{{eyebrow}}', eyebrow).replace('{{lede}}', lede).replace('{{pager}}', pager)
                     .replace('{{title}}', html.escape(p['title'])).replace('{{summary}}', html.escape(p.get('summary', ''), quote=True))
                     .replace('{{version}}', VERSION).replace('{{commit}}', sha).replace('{{date}}', today)
                     .replace('{{build}}', build_id).replace('{{body}}', body))
        write(os.path.join(OUT, slug + '.html'), page_html)
        # search: one entry per section
        parts = re.split(r'(<h2 id="[^"]+"[^>]*>[\s\S]*?</h2>)', body)
        search.append({'p': p['title'], 'h': '', 'u': f'{slug}.html', 't': strip_tags((p.get('lede') or '') + ' ' + parts[0])[:1500]})
        for j in range(1, len(parts), 2):
            hid = re.search(r'id="([^"]+)"', parts[j]).group(1)
            search.append({'p': p['title'], 'h': strip_tags(parts[j]).rstrip('#').strip(), 'u': f'{slug}.html#{hid}',
                           't': strip_tags(parts[j + 1] if j + 1 < len(parts) else '')[:1500]})

    write(os.path.join(OUT, 'search-index.js'), 'window.FLOWARK_SEARCH=' + json.dumps(search, ensure_ascii=False, separators=(',', ':')) + ';\n')
    shutil.copytree(os.path.join(HERE, 'assets'), os.path.join(OUT, 'assets'))
    for img in sorted(images):
        dst = os.path.join(OUT, img)
        os.makedirs(os.path.dirname(dst), exist_ok=True)
        if os.path.exists(os.path.join(HERE, img)):
            shutil.copy2(os.path.join(HERE, img), dst)
    if os.path.isdir(os.path.join(HERE, 'downloads')):
        shutil.copytree(os.path.join(HERE, 'downloads'), os.path.join(OUT, 'downloads'))
    write(os.path.join(OUT, '.nojekyll'), '')
    write(os.path.join(FACTS, 'blocks.json'), json.dumps(blocks, indent=1) + '\n')

    if args.check:
        check_facts(processed)
    size = sum(os.path.getsize(os.path.join(d, f)) for d, _, fs in os.walk(OUT) for f in fs)
    verified = sum(1 for b in blocks if results.get(b['id'], {}).get('text') == b['text'] and results[b['id']].get('status') == 'passed')
    print(f'built {len(processed)} pages, {len(images)} images, {len(blocks)} checked code blocks '
          f'({verified} verified), {size // 1024} KB into docs/site/')
    if problems:
        print(f'\n{len(problems)} problem(s):')
        for p in problems:
            print('  -', p)
        if args.check:
            sys.exit(1)


if __name__ == '__main__':
    main()
