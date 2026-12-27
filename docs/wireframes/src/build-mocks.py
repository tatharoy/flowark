"""Builds the static mocks from the web app's current stylesheet and icon set, so the mocks look like the app.

Run from the repository root:  python docs/wireframes/src/build-mocks.py
Needs apps/flowark-web/node_modules (for the simple-icons brand marks) and Node on PATH.
"""
import json
import os
import subprocess

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__)))))
WEB = os.path.join(ROOT, 'apps', 'flowark-web')
SRC = os.path.join(ROOT, 'docs', 'wireframes', 'src')
OUT = os.path.join(ROOT, 'docs', 'wireframes')

ICON_KEYS = {
    'spring': 'siSpringboot', 'k8s': 'siKubernetes', 'python': 'siPython', 'pg': 'siPostgresql', 'kafka': 'siApachekafka',
    'node': 'siNodedotjs', 'lambda': 'siAwslambda', 'splunk': 'siSplunk', 'datadog': 'siDatadog', 'kibana': 'siKibana',
    'cloudwatch': 'siAmazoncloudwatch', 'grafana': 'siGrafana', 'dynatrace': 'siDynatrace',
}


def brand_icons():
    script = (
        "const s=require('simple-icons');const m=" + json.dumps(ICON_KEYS) + ";const o={};"
        "for(const[k,v]of Object.entries(m))o[k]={h:s[v].hex,p:s[v].path};process.stdout.write(JSON.stringify(o));"
    )
    return subprocess.run(['node', '-e', script], cwd=WEB, capture_output=True, text=True, check=True, shell=os.name == 'nt').stdout


def build(template, target):
    styles = open(os.path.join(WEB, 'src', 'styles.css'), encoding='utf-8').read()
    html = open(os.path.join(SRC, template), encoding='utf-8').read()
    html = html.replace('/*APP_STYLES*/', styles)
    if '/*ASK_STYLES*/' in html:  # pages that show AI Assist use its stylesheet too
        html = html.replace('/*ASK_STYLES*/', open(os.path.join(WEB, 'src', 'components', 'ask', 'ask.css'), encoding='utf-8').read())
    if '/*ICONS*/' in html:  # only pages that draw brand marks need node_modules
        html = html.replace('/*ICONS*/', brand_icons())
    if '/*POST_STYLES*/' in html:  # post-MVP design pages share one stylesheet and one script
        html = html.replace('/*POST_STYLES*/', open(os.path.join(SRC, 'post-mvp.css'), encoding='utf-8').read())
        html = html.replace('/*POST_SCRIPT*/', open(os.path.join(SRC, 'post-mvp.js'), encoding='utf-8').read())
        # topology, icons and links captured from the app mock, so the page shows the real Investigate results
        html = html.replace('/*APP_CAPTURE*/', open(os.path.join(SRC, 'post-investigate.data.js'), encoding='utf-8').read())
    with open(os.path.join(OUT, target), 'w', encoding='utf-8', newline='\n') as f:
        f.write(html)
    print('wrote', target, len(html), 'bytes')


if __name__ == '__main__':
    build('attributes-ui.template.html', 'flowark-attributes-v4.html')
    if os.path.exists(os.path.join(SRC, 'attributes-api.template.html')):
        build('attributes-api.template.html', 'flowark-attributes-api.html')
    build('investigate-results.template.html', 'flowark-investigate-results.html')
    build('organization-setup.template.html', 'flowark-organization-setup.html')
    build('organization-platforms.template.html', 'flowark-organization-platforms.html')
    for name in ('investigate', 'pulse', 'enterprise', 'settings', 'index'):  # post-MVP design pages
        if os.path.exists(os.path.join(SRC, 'post-%s.template.html' % name)):
            build('post-%s.template.html' % name, 'flowark-post-%s.html' % name)
    build('export-database.template.html', 'flowark-export-database.html')
    build('saved-prompts.template.html', 'flowark-saved-prompts.html')
