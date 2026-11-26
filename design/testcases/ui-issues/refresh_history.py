"""Refresh the 77-row UI coverage map from explicitly supplied, newly frozen JUnit XML."""
import argparse
import collections
import csv
import datetime
import hashlib
import json
import re
import subprocess
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
SOURCE = ROOT / 'design/testcases/project-regression/ui-history-source.json'
RETIRED = {'ToolResultPagingTest': '工具外层分页已经删除，不能恢复旧实现来凑测试数；当前单一预览/完整来源另有回归'}


def read_suite(path):
    node = ET.parse(path).getroot()
    cases = []
    for item in node.findall('testcase'):
        failure = item.find('failure')
        if failure is None:
            failure = item.find('error')
        cases.append({
            'name': item.get('name'),
            'status': 'failed' if failure is not None else 'skipped' if item.find('skipped') is not None else 'passed',
            'message': failure.get('message', '') if failure is not None else '',
        })
    return {'name': node.get('name'), 'report': str(path),
            'sha256': hashlib.sha256(path.read_bytes()).hexdigest(), 'cases': cases}


def refresh(xml_roots, output):
    source = json.loads(SOURCE.read_text(encoding='utf-8'))
    index = {}
    for directory in xml_roots:
        if not directory.is_dir():
            raise ValueError(f'Missing current XML directory: {directory}')
        for path in sorted(directory.rglob('TEST-*.xml')):
            suite = read_suite(path)
            index[suite['name'].rsplit('.', 1)[-1]] = suite
    rows, reports = [], {}
    for original in source['items']:
        row = {key: original[key] for key in ['id', 'title', 'coverage']}
        evidence, missing, retired = [], [], []
        for name in original['tests']:
            if name in RETIRED:
                retired.append({'class': name, 'reason': RETIRED[name]})
                continue
            suite = index.get(name)
            pattern = original['selectors'].get(name)
            cases = [] if suite is None else [case for case in suite['cases'] if pattern is None or re.search(pattern, case['name'])]
            if not cases:
                missing.append({'class': name, 'selector': pattern})
                continue
            counts = collections.Counter(case['status'] for case in cases)
            reports[suite['name']] = {key: suite[key] for key in ['report', 'sha256']}
            evidence.append({'report_id': suite['name'], 'selector': pattern, 'counts': dict(counts),
                             'nonpassing_cases': [case for case in cases if case['status'] != 'passed']})
        if not original['tests']:
            status = '未覆盖：原表未定位本地专项'
        elif any(item['counts'].get('failed') for item in evidence):
            status = '失败：存在关联断言失败'
        elif missing:
            status = '未完整执行：缺少当前报告或匹配用例'
        elif any(item['counts'].get('skipped') for item in evidence):
            status = '未完整执行：存在跳过'
        elif retired:
            status = '局部通过：含已退役测试，原整项未验'
        elif row['coverage'] == '直接覆盖本地行为':
            status = '对应本地行为通过；真机未验'
        else:
            status = '局部测试通过；历史整项未验'
        row.update(current_result=status, execution_evidence=evidence, missing_reports=missing, retired_tests=retired)
        rows.append(row)
    assert len(rows) == len({row['id'] for row in rows}) == 77
    result = {
        'source': str(SOURCE.relative_to(ROOT)), 'source_sha256': hashlib.sha256(SOURCE.read_bytes()).hexdigest(),
        'head_with_worktree': subprocess.check_output(['git', 'rev-parse', 'HEAD'], cwd=ROOT).decode().strip(),
        'verified_at_utc': datetime.datetime.now(datetime.timezone.utc).isoformat(),
        'xml_roots': [str(path) for path in xml_roots], 'previous_results_used_as_current': False,
        'coverage_counts': source['coverage_counts'],
        'result_counts': dict(collections.Counter(row['current_result'] for row in rows)),
        'scope': '每行只描述其选中机器用例；不能将覆盖分级当通过数量。新发现的 Home/公式反例另见 UI问题与验证现状 U26–U28。',
        'reports': reports, 'items': rows,
    }
    output.mkdir(parents=True, exist_ok=True)
    (output / 'history77-results.json').write_text(json.dumps(result, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
    with (output / 'history77-results.csv').open('w', encoding='utf-8-sig', newline='') as stream:
        fields = ['id', 'title', 'category', 'scenario', 'expected', 'coverage', 'current_result', 'note']
        writer = csv.DictWriter(stream, fieldnames=fields, extrasaction='ignore')
        writer.writeheader()
        writer.writerows(original | {'current_result': row['current_result']}
                         for original, row in zip(source['items'], rows))
    print(json.dumps(result['result_counts'], ensure_ascii=True))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--xml-root', type=Path, action='append', required=True,
                        help='Only new frozen XML; later roots override the same suite in an earlier root.')
    parser.add_argument('--output-dir', type=Path, default=Path(__file__).resolve().parent)
    args = parser.parse_args()
    refresh(args.xml_root, args.output_dir)
