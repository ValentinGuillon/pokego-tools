#!/usr/bin/env python3
"""Read/write only status.json in an independent Git branch; never checkout it."""
from __future__ import annotations
import argparse
import json
import os
from pathlib import Path
import subprocess
import sys
from sync_database import validate_state

REF = 'refs/heads/database-state'


def git(*args, input=None, check=True, env=None):
    return subprocess.run(['git', *args], input=input, text=True, capture_output=True,
                          check=check, env=env)


def read_state(directory):
    directory.mkdir(parents=True, exist_ok=True)
    if any(directory.iterdir()):
        raise ValueError('State input directory must be empty')
    result = git('ls-remote', '--exit-code', 'origin', REF, check=False)
    if result.returncode == 2:
        (directory / 'parent.txt').write_text('', encoding='ascii')
        return
    result.check_returncode()
    git('fetch', '--no-tags', 'origin', REF)
    parent = git('rev-parse', 'FETCH_HEAD').stdout.strip()
    status = git('show', f'{parent}:status.json').stdout
    previous = json.loads(status)
    validate_state(previous)
    if previous['sourceMode'] != 'github':
        raise ValueError('Remote state must originate from GitHub sources')
    (directory / 'parent.txt').write_text(parent, encoding='ascii')
    (directory / 'status.json').write_text(status, encoding='utf-8')


def write_state(directory, status_file):
    state = json.loads(status_file.read_text(encoding='utf-8'))
    validate_state(state)
    if state['sourceMode'] != 'github' or state.get('publicationEnabled') is not False:
        raise ValueError('Only remote review status may be pushed')
    parent = (directory / 'parent.txt').read_text(encoding='ascii').strip()
    # Create a tree from exactly one file, independent of the working tree.
    blob = git('hash-object', '-w', str(status_file)).stdout.strip()
    tree = git('mktree', input=f'100644 blob {blob}\tstatus.json\n').stdout.strip()
    if parent and git('rev-parse', f'{parent}^{{tree}}').stdout.strip() == tree:
        return
    args = ['commit-tree', tree]
    if parent:
        args += ['-p', parent]
    env = {**os.environ, 'GIT_AUTHOR_NAME': 'github-actions[bot]',
           'GIT_AUTHOR_EMAIL': '41898282+github-actions[bot]@users.noreply.github.com',
           'GIT_COMMITTER_NAME': 'github-actions[bot]',
           'GIT_COMMITTER_EMAIL': '41898282+github-actions[bot]@users.noreply.github.com'}
    commit = git(*args, '-m', f"Database check: {state['lastCheckResult']}", env=env).stdout.strip()
    # No force push: a concurrent or unrelated state-branch change is a failure.
    git('push', 'origin', f'{commit}:{REF}')
    print('Database check status saved to database-state.')


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('action', choices=['read', 'write'])
    p.add_argument('--state-dir', type=Path, required=True)
    p.add_argument('--status', type=Path)
    a = p.parse_args()
    try:
        if a.action == 'read':
            read_state(a.state_dir)
        else:
            if a.status is None:
                raise ValueError('--status required for write')
            write_state(a.state_dir, a.status)
    except (ValueError, KeyError, TypeError, OSError, subprocess.CalledProcessError) as exc:
        print(f'State operation failed: {exc}', file=sys.stderr)
        if isinstance(exc, subprocess.CalledProcessError):
            print(exc.stderr, file=sys.stderr)
        return 1
    return 0


if __name__ == '__main__':
    sys.exit(main())
