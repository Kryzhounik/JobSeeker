"""Compare the independent production filters with dataset expectations."""

import json
from pathlib import Path

from analyzer.candidate_fit.filter import (
    evaluate_core_programming_languages, evaluate_relocation, evaluate_remote,
    evaluate_required_languages, load_filter_config, load_resume_config,
)


def evaluate_filters(record: dict, resume_path: Path, config_path: Path) -> dict:
    config = load_filter_config(config_path)
    resume = load_resume_config(resume_path)
    results = {
        'languages': evaluate_required_languages(record.get('languages', []), resume_path=resume_path),
        'technologies': evaluate_core_programming_languages(record.get('technologies', []), resume_path=resume_path),
        'remote': evaluate_remote(record.get('remote_type', ''), record.get('remote_scope', ''), config, resume, 'location'),
        'relocation': evaluate_relocation(record.get('relocation', ''), config, resume, 'location'),
    }
    return {name: {'passed': value.passed, 'reason_code': value.reason_code, 'reason': value.reason}
            for name, value in results.items()}


def compare_filters(workspace: Path, source: str, job_ids: list[str], expectations: Path) -> dict:
    expected = json.loads(expectations.read_text(encoding='utf-8')) if expectations.is_file() else {}
    profile = workspace / 'Data' / 'Profile'
    rows = []
    for job_id in job_ids:
        record = json.loads((workspace / 'Data' / 'analyzed' / source / f'{job_id}.json').read_text(encoding='utf-8'))
        actual = evaluate_filters(record, profile / 'resume.ini', profile / 'Driver/analyzer/filter.ini')
        for name, outcome in actual.items():
            reference = expected.get(source, {}).get(job_id, {}).get(name)
            match = None if reference is None else (outcome['passed'] == reference['passed'] and
                (outcome['passed'] or outcome['reason_code'] == reference.get('reason_code')))
            rows.append({'source': source, 'job_id': job_id, 'filter': name,
                         'expected': reference, 'actual': outcome, 'match': match})
    return {'complete': all(row['expected'] is not None for row in rows), 'results': rows}
