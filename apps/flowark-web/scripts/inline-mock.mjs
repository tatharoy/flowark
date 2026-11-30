// Turns the mock build (dist-mock/) into one self-contained HTML file that opens from disk or as an attachment:
// the script and stylesheet are inlined (browsers refuse module scripts from file:// otherwise).
import { readFileSync, readdirSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';

const dist = new URL('../dist-mock/', import.meta.url);
const target = new URL('../../../docs/wireframes/flowark-app-mock.html', import.meta.url);
let html = readFileSync(new URL('index.html', dist), 'utf8');
const assets = readdirSync(new URL('assets/', dist));

for (const name of assets.filter((a) => a.endsWith('.css'))) {
  const css = readFileSync(join(new URL('assets/', dist).pathname.replace(/^\/([A-Za-z]:)/, '$1'), name), 'utf8');
  html = html.replace(new RegExp(`<link[^>]+href="[^"]*${name}"[^>]*>`), () => `<style>${css}</style>`);
}
for (const name of assets.filter((a) => a.endsWith('.js'))) {
  const js = readFileSync(join(new URL('assets/', dist).pathname.replace(/^\/([A-Za-z]:)/, '$1'), name), 'utf8')
    .replace(/<\/script/gi, '<\\/script');
  html = html.replace(new RegExp(`<script([^>]*)src="[^"]*${name}"[^>]*></script>`), (_, attrs) => `<script${attrs.replace(/\s*crossorigin/, '')}>${js}</script>`);
}
html = html.replace('<title>', '<title>Mock · ').replace('</head>', '<meta name="description" content="Flowark app mock: the real web app on recorded demo data, plus designed screens marked Design."></head>');
if (/src="[^"]*assets\//.test(html)) throw new Error('an asset was not inlined');
writeFileSync(target, html);
console.log(`wrote docs/wireframes/flowark-app-mock.html (${Math.round(html.length / 1024)} KB)`);
