"""Compares two running Flowark APIs: the source and a database made from an export of it.

    python compare.py http://localhost:8095 http://localhost:8100

Checks, through the API of each: the rows of every table, the full definition of every product (environments, tools,
platforms, systems, workflows, attributes), the organizations with their ids and timestamps, and that a new record on
the target gets an id past the loaded ones (the id counters were moved). Lists are compared in any order, because the
app does not sort them and a database may return rows in the order of its own index.

Exit code 0 when the target holds the same data as the source.
"""
import json
import sys
import urllib.request


def norm(value):
    """Sorts every list, so a database that returns the same rows in another order still compares equal."""
    if isinstance(value, dict):
        return {k: norm(v) for k, v in value.items()}
    if isinstance(value, list):
        return sorted((norm(v) for v in value), key=lambda v: json.dumps(v, sort_keys=True))
    return value


def same(a, b):
    return json.dumps(norm(a), sort_keys=True) == json.dumps(norm(b), sort_keys=True)


def call(base, path, method='GET', body=None):
    data = json.dumps(body).encode('utf-8') if body is not None else None
    req = urllib.request.Request(base + path, data=data, method=method, headers={'Content-Type': 'application/json'})
    with urllib.request.urlopen(req, timeout=60) as response:
        text = response.read().decode('utf-8')
        return json.loads(text) if text else None


def main():
    source, target = sys.argv[1], sys.argv[2]
    a, b = call(source, '/api/v1/export/status'), call(target, '/api/v1/export/status')
    print(f'source : {a["databaseProduct"]} ({a["persistence"]}), schema {a["schemaVersion"]}, {a["totalRows"]} rows in {a["totalTables"]} tables')
    print(f'target : {b["databaseProduct"]} ({b["persistence"]}), schema {b["schemaVersion"]}, {b["totalRows"]} rows in {b["totalTables"]} tables')
    problems = []

    rows_a = {t['name']: t['rows'] for t in a['tables']}
    rows_b = {t['name']: t['rows'] for t in b['tables']}
    for name in sorted(set(rows_a) | set(rows_b)):
        if rows_a.get(name) != rows_b.get(name):
            problems.append(f'rows of {name}: source {rows_a.get(name)}, target {rows_b.get(name)}')
    print('rows per table        :', 'identical' if not problems else 'DIFFER')

    for product in call(source, '/api/v1/products'):
        pid = product['id']
        ok = same(call(source, f'/api/v1/products/{pid}/configuration'), call(target, f'/api/v1/products/{pid}/configuration'))
        print(f'definition of product {pid:<3}:', 'identical' if ok else 'DIFFERENT')
        if not ok:
            problems.append(f'the definition of product {pid} differs')

    ok = same(call(source, '/api/v1/organizations'), call(target, '/api/v1/organizations'))
    print('organizations + times :', 'identical' if ok else 'DIFFERENT')
    if not ok:
        problems.append('organizations differ (names, ids or timestamps)')

    highest = max(o['id'] for o in call(source, '/api/v1/organizations'))
    created = call(target, '/api/v1/organizations', 'POST', {'name': 'Created after the move'})
    call(target, f'/api/v1/organizations/{created["id"]}', 'DELETE')
    print(f'new id on the target  : {created["id"]} (highest loaded id {highest})')
    if created['id'] <= highest:
        problems.append('the id counters were not moved past the loaded ids')

    if problems:
        print('\nPROBLEMS')
        for problem in problems:
            print('  -', problem)
        sys.exit(1)
    print('\nOK: the target holds the same data as the source')


if __name__ == '__main__':
    main()
