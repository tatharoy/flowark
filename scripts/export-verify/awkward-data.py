"""Adds awkward values to a running Flowark, so an export can be checked with them.

    python awkward-data.py http://localhost:8095

Quotes, backslashes, ampersands, blank lines, lines ending in a semicolon, SQL-looking text, accents, Japanese, an emoji
and a value of about 13,000 characters (more than Oracle allows in one literal). Each of these has broken a naive
export for one database or another.
"""
import json
import sys
import urllib.request

BASE = (sys.argv[1] if len(sys.argv) > 1 else 'http://localhost:8080').rstrip('/') + '/api/v1'


def call(method, path, body=None):
    data = json.dumps(body).encode('utf-8') if body is not None else None
    req = urllib.request.Request(BASE + path, data=data, method=method, headers={'Content-Type': 'application/json'})
    with urllib.request.urlopen(req, timeout=60) as response:
        text = response.read().decode('utf-8')
        return json.loads(text) if text else None


def main():
    if any(o['name'].startswith('Acme') for o in call('GET', '/organizations')):
        print('the awkward data is already there')
        return
    org = call('POST', '/organizations', {
        'name': 'Acme "Réseau" & Söhne \\ 日本語 😀 \'quoted\'',
        'description': "Line one;\nLine two, a blank line follows\n\nand a literal backslash-n \\n, a tab\t, %s, 100% and ${not.a.placeholder}.\n"
                       "-- not a comment\n/* nor this */\n/\nlast line;",
    })
    block = ('x' * 40 + "'; DROP TABLE systems; -- \\ \\\\ & &name \n\n" + 'é日😀;\n') * 150
    call('POST', '/products', {
        'name': 'Nästy "product" \\ & ; --',
        'description': "ends with a quote'",
        'organizationId': org['id'],
        'metadata': {'block': block, 'empty': '', 'unicode': 'ÅÄÖ ß 日本語 😀', 'sql': "O'Reilly; SELECT * FROM x WHERE a = 'b' \\"},
    })
    print(f'added an organization and a product with awkward values (the longest is {len(block)} characters)')


if __name__ == '__main__':
    main()
