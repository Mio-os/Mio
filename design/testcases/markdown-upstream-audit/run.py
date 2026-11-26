"""Compare parser artifacts in separate JVMs; output is evidence, not a UI acceptance gate."""
from pathlib import Path
import argparse
import base64
import hashlib
import json
import os
import subprocess


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--local-jar', type=Path, required=True)
    parser.add_argument('--upstream-jar', type=Path, required=True)
    parser.add_argument('--stdlib-jar', type=Path, required=True)
    parser.add_argument('--output-dir', type=Path, default=Path('.dsh-tmp/markdown-upstream-audit'))
    args = parser.parse_args()
    for artifact in [args.local_jar, args.upstream_jar, args.stdlib_jar]:
        if not artifact.is_file():
            parser.error(f'Artifact does not exist: {artifact}')
    here = Path(__file__).resolve().parent
    cases = json.loads((here / 'cases.json').read_text(encoding='utf-8'))
    if not cases:
        parser.error('Empty case set')
    output = args.output_dir.resolve()
    output.mkdir(parents=True, exist_ok=True)
    data = output / 'cases.tsv'
    data.write_text('\n'.join(name + '\t' + base64.b64encode(text.encode()).decode()
                              for name, text in cases.items()) + '\n', encoding='utf-8')
    classes = output / 'classes'
    subprocess.run(['javac', '-d', str(classes), str(here / 'MarkdownAudit.java')], check=True)
    results = {}
    hooks = {}
    for label, artifact in [('local', args.local_jar), ('upstream-0.7.18', args.upstream_jar)]:
        classpath = os.pathsep.join(str(path.resolve()) for path in [classes, artifact, args.stdlib_jar])
        process = subprocess.run(['java', '-cp', classpath, 'MarkdownAudit', str(data)],
                                 capture_output=True, check=True)
        (output / (label + '.tsv')).write_bytes(process.stdout)
        (output / (label + '-stderr.txt')).write_bytes(process.stderr)
        rows = {}
        for line in process.stdout.decode('utf-8').splitlines():
            fields = line.split('\t')
            if fields[0] == 'META':
                hooks[label] = int(fields[2])
                continue
            rows[fields[0]] = {
                'status': fields[1],
                'tree': base64.b64decode(fields[2]).decode(),
                'html': base64.b64decode(fields[3]).decode() if len(fields) > 3 else None,
            }
        if set(rows) != set(cases) or label not in hooks:
            raise ValueError(f'Incomplete observations: {label}')
        results[label] = rows
    report = {
        'scope': 'Parser/HTML artifact comparison only; parse success is not semantic or UI acceptance.',
        'case_count': len(cases),
        'artifacts': {name: hashlib.sha256(path.read_bytes()).hexdigest()
                      for name, path in [('local', args.local_jar), ('upstream-0.7.18', args.upstream_jar)]},
        'source_hook_overloads': hooks,
        'parse_counts': {label: {status: sum(row['status'] == status for row in rows.values())
                                 for status in ['OK', 'ERROR']} for label, rows in results.items()},
        'results': results,
    }
    destination = output / 'observations.json'
    destination.write_text(json.dumps(report, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
    print(json.dumps({'case_count': len(cases), 'parse_counts': report['parse_counts'],
                      'report': str(destination)}, ensure_ascii=False))


if __name__ == '__main__':
    main()
