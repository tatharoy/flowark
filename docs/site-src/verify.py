"""Runs the commands the documentation shows, on a clean copy of the repository, and records which ones work.

    python docs/site-src/build.py          # first: writes facts/blocks.json (the checked code blocks)
    python docs/site-src/verify.py         # runs them; writes facts/verify-results.json
    python docs/site-src/build.py --check  # the pages now show "verified <date>" on blocks that passed

Each code block in a chapter can carry data-verify:
  run     run with bash from the copy's root (or data-cwd); must exit 0
  serve   start in the background and wait for data-ready (a URL); stays up while the run blocks run
  docker  like run (or serve when data-ready is set), only when Docker is installed; run after the serve blocks stop
  manual  not run; listed in the report

The clean copy is what a fresh clone would contain (tracked files plus new files that Git does not ignore), so a
command that depends on an ignored or local-only file fails here first. Ports 8080 and 5173 must be free.
Standard library only; needs bash, curl, git, Java 21 and Node on PATH.
"""
import argparse
import datetime
import json
import os
import re
import shutil
import signal
import socket
import subprocess
import sys
import tempfile
import time
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
FACTS = os.path.join(HERE, 'facts')
PORTS = (8080, 5173)


def port_busy(port):
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
        s.settimeout(0.5)
        return s.connect_ex(('127.0.0.1', port)) == 0


def clean_copy(target):
    files = subprocess.run(['git', 'ls-files', '-co', '--exclude-standard', '-z'], cwd=ROOT, capture_output=True,
                           check=True).stdout.decode('utf-8').split('\0')
    for rel in filter(None, files):
        src = os.path.join(ROOT, rel)
        if not os.path.isfile(src):
            continue
        dst = os.path.join(target, rel)
        os.makedirs(os.path.dirname(dst), exist_ok=True)
        shutil.copy2(src, dst)
    return len([f for f in files if f])


def wait_for(url, timeout):
    # "localhost" may be served on IPv4 or IPv6 only (Vite binds [::1] on some machines): try both
    candidates = [url]
    if '://localhost' in url:
        candidates += [url.replace('://localhost', '://127.0.0.1'), url.replace('://localhost', '://[::1]')]
    end = time.time() + timeout
    while time.time() < end:
        for candidate in candidates:
            try:
                with urllib.request.urlopen(candidate, timeout=5) as r:
                    if r.status < 500:
                        return True
            except Exception:  # noqa: BLE001 - not up yet
                pass
        time.sleep(3)
    return False


def start(cmd, cwd, log):
    kwargs = {'cwd': cwd, 'stdout': log, 'stderr': subprocess.STDOUT}
    if os.name == 'nt':
        kwargs['creationflags'] = subprocess.CREATE_NEW_PROCESS_GROUP
    else:
        kwargs['start_new_session'] = True
    return subprocess.Popen(['bash', '-c', cmd], **kwargs)


def stop(proc):
    if proc.poll() is not None:
        return
    if os.name == 'nt':
        subprocess.run(['taskkill', '/F', '/T', '/PID', str(proc.pid)], capture_output=True)
    else:
        os.killpg(os.getpgid(proc.pid), signal.SIGTERM)
    try:
        proc.wait(timeout=30)
    except subprocess.TimeoutExpired:
        proc.kill()


def free_ports():
    """Stops whatever listens on PORTS. Only called after they were checked free at the start, so it is ours."""
    if os.name == 'nt':
        out = subprocess.run(['netstat', '-ano', '-p', 'TCP'], capture_output=True, text=True).stdout
        out += subprocess.run(['netstat', '-ano', '-p', 'TCPv6'], capture_output=True, text=True).stdout
        pids = {line.split()[-1] for line in out.splitlines()
                if 'LISTENING' in line and any(line.split()[1].endswith(f':{p}') for p in PORTS)}
        for pid in pids:
            subprocess.run(['taskkill', '/F', '/T', '/PID', pid], capture_output=True)
    else:
        for p in PORTS:
            subprocess.run(['bash', '-c', f'fuser -k {p}/tcp || true'], capture_output=True)


def run(cmd, cwd, timeout):
    try:
        # curl exits 0 on an HTTP error unless told otherwise: a 404 or 500 must fail the block
        prelude = 'set -e\ncurl() { command curl --fail-with-body "$@"; }\n'
        r = subprocess.run(['bash', '-c', prelude + cmd], cwd=cwd, capture_output=True, text=True, timeout=timeout,
                           encoding='utf-8', errors='replace')
        return r.returncode == 0, (r.stdout + r.stderr)[-1500:]
    except subprocess.TimeoutExpired:
        return False, f'timed out after {timeout}s'


def ide_configs(copy):
    """The shared IDE configurations must point at things that exist: main class, profiles, Gradle tasks, npm scripts."""
    problems = []
    launch = json.loads(open(os.path.join(copy, '.vscode', 'launch.json'), encoding='utf-8').read())
    resources = os.path.join(copy, 'apps', 'flowark-api-service', 'src', 'main', 'resources')
    scripts = json.loads(open(os.path.join(copy, 'apps', 'flowark-web', 'package.json'), encoding='utf-8').read())['scripts']
    for c in launch['configurations']:
        main = c.get('mainClass', '')
        if main.startswith('com.flowark'):
            path = os.path.join(copy, 'apps', 'flowark-api-service', 'src', 'main', 'java', *main.split('.')) + '.java'
            if not os.path.exists(path):
                problems.append(f'launch.json "{c["name"]}": no class {main}')
        for profile in re.findall(r'spring\.profiles\.active=([\w-]+)', c.get('args', '')):
            if not os.path.exists(os.path.join(resources, f'application-{profile}.yml')):
                problems.append(f'launch.json "{c["name"]}": no profile {profile}')
        if c.get('runtimeExecutable') == 'npm':
            args = c.get('runtimeArgs', [])
            script = args[1] if args[:1] == ['run'] else args[0]
            if script not in scripts:
                problems.append(f'launch.json "{c["name"]}": no npm script {script}')
    tasks_path = os.path.join(copy, '.vscode', 'tasks.json')
    task_labels = set()
    if os.path.exists(tasks_path):
        text = re.sub(r'^\s*//.*$', '', open(tasks_path, encoding='utf-8').read(), flags=re.M)  # tasks.json allows comments
        task_labels = {t['label'] for t in json.loads(text).get('tasks', [])}
    for c in launch['configurations']:
        if c.get('preLaunchTask') and c['preLaunchTask'] not in task_labels:
            problems.append(f'launch.json "{c["name"]}": no task "{c["preLaunchTask"]}" in tasks.json')
    names = {c['name'] for c in launch['configurations']}
    for comp in launch.get('compounds', []):
        problems += [f'compound "{comp["name"]}": no configuration "{n}"' for n in comp['configurations'] if n not in names]
    run_dir = os.path.join(copy, '.run')
    run_names = set()
    for f in os.listdir(run_dir):
        xml = open(os.path.join(run_dir, f), encoding='utf-8').read()
        run_names.add(re.search(r'name="([^"]+)" type=', xml).group(1))
        for task in re.findall(r'<option value="(:[^"]+)"', xml):
            module = task.split(':')[2] if task.startswith(':apps:') else None
            if module and not os.path.isdir(os.path.join(copy, 'apps', module)):
                problems.append(f'{f}: no module for {task}')
        for profile in re.findall(r'spring\.profiles\.active=([\w-]+)', xml):
            if not os.path.exists(os.path.join(resources, f'application-{profile}.yml')):
                problems.append(f'{f}: no profile {profile}')
        for script in re.findall(r'<script value="([^"]+)"', xml):
            if script not in scripts:
                problems.append(f'{f}: no npm script {script}')
    for f in os.listdir(run_dir):
        xml = open(os.path.join(run_dir, f), encoding='utf-8').read()
        problems += [f'{f}: no configuration "{n}"' for n in re.findall(r'<toRun name="([^"]+)"', xml) if n not in run_names]
    return problems


def main():
    if hasattr(sys.stdout, 'reconfigure'):
        sys.stdout.reconfigure(encoding='utf-8', errors='replace')  # tool output has non-ASCII (Vite prints arrows)
    parser = argparse.ArgumentParser()
    parser.add_argument('--only', help='verify the blocks of one page (slug)')
    parser.add_argument('--keep', action='store_true', help='keep the clean copy (its path is printed)')
    args = parser.parse_args()

    blocks = json.loads(open(os.path.join(FACTS, 'blocks.json'), encoding='utf-8').read())
    if args.only:
        blocks = [b for b in blocks if b['page'] == args.only]
    busy = [p for p in PORTS if port_busy(p)]
    if busy:
        sys.exit(f'Ports {busy} are in use. Stop the servers on them first: the documented commands use them.')
    docker = shutil.which('docker') is not None and subprocess.run(['docker', 'info'], capture_output=True).returncode == 0

    copy = tempfile.mkdtemp(prefix='flowark-docs-verify-')
    print(f'clean copy: {clean_copy(copy)} files in {copy}')
    results_path = os.path.join(FACTS, 'verify-results.json')
    results = json.loads(open(results_path, encoding='utf-8').read()) if os.path.exists(results_path) else {}
    today = datetime.date.today().isoformat()
    failed = []

    def record(block, status, output='', reason=None):
        results[block['id']] = {'status': status, 'date': today, 'text': block['text'], 'reason': reason, 'output': output[-600:]}
        mark = {'passed': 'ok  ', 'failed': 'FAIL', 'skipped': 'skip', 'manual': 'hand'}[status]
        print(f'  {mark} {block["id"]}: {block["text"].splitlines()[0][:90]}' + (f'  ({reason})' if reason else ''))
        if status == 'failed':
            failed.append(block['id'])
            print('       ' + output.strip().replace('\n', '\n       ')[-800:])

    servers = []
    logs = []
    try:
        print('serve blocks')
        for b in [b for b in blocks if b['mode'] == 'serve']:
            log = open(os.path.join(copy, f'{b["id"]}.log'), 'w', encoding='utf-8')
            logs.append(log)
            servers.append(start(b['text'], os.path.join(copy, b['cwd']), log))
            ok = wait_for(b['ready'], b['timeout'])
            record(b, 'passed' if ok else 'failed', '' if ok else open(log.name, encoding='utf-8', errors='replace').read(),
                   None if ok else f'{b["ready"]} did not answer')
        print('run blocks')
        for b in [b for b in blocks if b['mode'] == 'run']:
            ok, out = run(b['text'], os.path.join(copy, b['cwd']), b['timeout'])
            record(b, 'passed' if ok else 'failed', out)
    finally:
        for p in servers:
            stop(p)
        free_ports()
        for log in logs:
            log.close()

    print('docker blocks')
    docker_blocks = [b for b in blocks if b['mode'] == 'docker']
    for b in docker_blocks:
        if not docker:
            record(b, 'skipped', reason='Docker is not installed where the docs were built')
            continue
        ok, out = run(b['text'], os.path.join(copy, b['cwd']), b['timeout'])
        if ok and b.get('ready'):
            ok = wait_for(b['ready'], b['timeout'])
            out = out if ok else f'{b["ready"]} did not answer'
        record(b, 'passed' if ok else 'failed', out)
    if docker and docker_blocks:
        # Every service in docker-compose.yml sits in a profile, and `down` only touches the profiles it is given.
        run('docker compose --profile "*" down -v', copy, 300)

    for b in [b for b in blocks if b['mode'] == 'manual']:
        record(b, 'manual', reason=b.get('reason') or 'checked by hand')

    print('IDE configurations')
    problems = ide_configs(copy)
    print('  ok   every launch.json and .run configuration points at an existing class, profile, task and script'
          if not problems else '\n'.join('  FAIL ' + p for p in problems))
    results['ide-configs'] = {'status': 'failed' if problems else 'passed', 'date': today, 'problems': problems}

    with open(results_path, 'w', encoding='utf-8', newline='\n') as f:
        json.dump(results, f, indent=1, sort_keys=True)
        f.write('\n')
    if args.keep:
        print('kept', copy)
    else:
        shutil.rmtree(copy, ignore_errors=True)
    passed = sum(1 for b in blocks if results.get(b['id'], {}).get('status') == 'passed')
    print(f'\n{passed} of {len(blocks)} blocks passed, {len(failed)} failed'
          + ('' if not problems else f', {len(problems)} IDE configuration problem(s)'))
    print('Rebuild the site to show the results: python docs/site-src/build.py --check')
    sys.exit(1 if failed or problems else 0)


if __name__ == '__main__':
    main()
