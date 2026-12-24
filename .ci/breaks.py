#!/usr/bin/env python3
"""Temporary: take each fix out, run its test, and check that the test fails."""
import re, subprocess, sys

C = 'composeApp/src/commonMain/kotlin/com/nuvio/app/features/livetv/'
D = 'composeApp/src/desktopMain/kotlin/com/nuvio/app/'
F = 'composeApp/src/fullCommonMain/kotlin/com/nuvio/app/features/trailer/'
P = C + 'parental/ParentalControls.kt'
R = C + 'record/LiveTvRecorder.kt'
S = C + 'record/LiveTvRecordingScheduler.kt'
UI = C + 'ui/'

def b(round, tests, path, old, new):
    return (round, tests.split(), path, old, new)

BREAKS = [
    b(1, 'theGroupMenuAndThePinPrompt', UI + 'WindowsGuideNavigation.kt', 'menuFor?.let { section -> AbovePreview({ menuFor = null }) {', 'menuFor?.let { section -> run {'),
    b(1, 'theGroupMenusLastRowCanBeReachedInAShortWindow', UI + 'GroupActionsSheet.kt', '.verticalScroll(rememberScrollState())', ''),
    b(2, 'theGroupMenuAndThePinPrompt', UI + 'LiveTvGuideScreen.kt', 'AbovePreview({ unlockGroup = null }) {', 'run {'),
    b(3, 'theGroupMenuAndThePinPrompt', UI + 'WindowsGuideNavigation.kt', '        .onMenuKey(onActions)\n', ''),
]

CLASSES = ['*GuideScreenDesktopTest', '*AuditScreensDesktopTest']

def apply(path, old, new):
    text = open(path, encoding='utf-8', newline='').read()
    crlf = '\r\n' in text
    text = text.replace('\r\n', '\n')
    assert text.count(old) == 1, (path, text.count(old), old)
    text = text.replace(old, new)
    open(path, 'w', encoding='utf-8', newline='').write(text.replace('\n', '\r\n') if crlf else text)

def restore():
    subprocess.run(['git', 'checkout', '-q', '--', 'composeApp/src/commonMain', 'composeApp/src/desktopMain', 'composeApp/src/fullCommonMain'], check=True)

sys.stdout.reconfigure(encoding='utf-8')
bad = 0
for number in (1, 2, 3):
    chosen = [x for x in BREAKS if x[0] == number]
    for _, _, path, old, new in chosen:
        apply(path, old, new)
    if '--check' in sys.argv:
        restore()
        print(f'round {number}: {len(chosen)} reversals apply')
        continue
    filters = []
    for name in CLASSES:
        filters += ['--tests', name]
    run = subprocess.run(sys.argv[1:] + filters, capture_output=True, text=True, encoding='utf-8', errors='replace')
    restore()
    lines = (run.stdout + run.stderr).splitlines()
    if not any(l.startswith('TOTAL ') for l in lines):
        print('\n'.join(lines[-80:]))
        sys.exit(f'round {number}: the tests did not run (exit {run.returncode})')
    if any(l.startswith('e: ') for l in lines):
        print('\n'.join(l for l in lines if l.startswith('e: ')))
        sys.exit(f'round {number} did not compile')
    failed = [i for i, l in enumerate(lines) if l.rstrip().endswith('FAILED') and ' > ' in l]
    for _, tests, path, old, _ in chosen:
        for test in tests:
            hit = next((i for i in failed if test.lower() in lines[i].lower()), None)
            why = lines[hit + 1].strip()[:220] if hit is not None else ''
            bad += hit is None
            print(f'round {number} {"FAILED-AS-EXPECTED" if hit is not None else "DID-NOT-FAIL"} {test} :: {why}', flush=True)
    for i in failed:
        print(f'round {number} failed line: {lines[i]}')
if bad:
    sys.exit(f'{bad} tests did not fail without their fix')
