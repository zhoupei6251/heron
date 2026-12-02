"""Load a UTF-8 JSONL manifest or carry the shipped Markdown shelf over to Heron MySQL.

Each manifest line: source_repo, source_path, title, body, optional source_revision/source_url.
--legacy-root opts in the old shelf only; arbitrary manifest records cannot assign legacy card IDs.
Credentials come from HERON_DB_USER/HERON_DB_PASSWORD. The default target is the local dev DB.
"""

import argparse
from collections import Counter
from getpass import getpass
from hashlib import sha256
import json
import os
from pathlib import Path
import re
from urllib.parse import quote


INSERT = """
    INSERT INTO heron_reference_card
        (id, card_key, source_repo, source_path, source_revision, source_url, title, status, raw_body, adapted_body)
    VALUES
        (%(id)s, %(card_key)s, %(source_repo)s, %(source_path)s, %(source_revision)s, %(source_url)s,
         %(title)s, %(status)s, %(body)s, %(adapted_body)s)
    ON DUPLICATE KEY UPDATE id = heron_reference_card.id
"""


def card_record(row, key):
    return dict(row, id=(int.from_bytes(sha256(key.encode()).digest()[:8]) & ((1 << 63) - 1)) or 1,
                card_key=key, status='adapted' if row['source_repo'] == 'heron' else 'raw',
                adapted_body=row['body'] if row['source_repo'] == 'heron' else None)


def load_manifest(path):
    cards = {}
    with path.open(encoding='utf-8-sig') as stream:
        for line_no, line in enumerate(stream, 1):
            if not line.strip():
                continue
            try:
                row = json.loads(line)
                if not isinstance(row, dict):
                    raise ValueError('expected a JSON object')
                for field, limit in {'source_repo': 160, 'source_path': 512, 'title': 255,
                                     'body': None, 'source_revision': 64, 'source_url': 2048}.items():
                    value = row.get(field)
                    if value is None and field in ('source_revision', 'source_url'):
                        row[field] = None
                        continue
                    if not isinstance(value, str) or not value.strip() or (limit and len(value) > limit):
                        raise ValueError(f'invalid {field}')
                repo, source_path = row['source_repo'], row['source_path']
                if repo != 'heron' and not re.fullmatch(r'[\w.-]+/[\w.-]+', repo, flags=re.ASCII):
                    raise ValueError('source_repo must be owner/repo or heron')
                key = f'{repo}/{source_path}'
                if key in cards:
                    raise ValueError(f'duplicate card: {key}')
                if not row['source_url'] and repo != 'heron':
                    revision = quote(row['source_revision'] or 'HEAD', safe='')
                    row['source_url'] = f'https://github.com/{repo}/blob/{revision}/{quote(source_path)}'
                if len((row['source_url'] or '')) > 2048 or len(row['body'].encode('utf-8')) > 0xFFFFFF:
                    raise ValueError(f'body or source_url exceeds column capacity: {key}')
                cards[key] = card_record(row, key)
            except ValueError as exc:
                raise ValueError(f'{path}:{line_no}: {exc}') from exc
    if not cards:
        raise ValueError(f'{path}: no cards')
    return cards


def load_legacy_shelf(root):
    cards = {}
    for path in sorted(root.rglob('*.md')):
        relative = path.relative_to(root)
        if len(relative.parts) not in (2, 3) or path.name in ('ATTRIBUTION.md', 'aesthetic-rules.md'):
            continue
        library, *parts = relative.parts
        if library == 'video-shotcraft' and len(parts) == 2:
            repo, source_path = 'Vincentwei1021/video-shotcraft', 'references/shots/' + '/'.join(parts)
        elif library == 'huashu-art-motion' and len(parts) == 2 and parts[0] in ('style-recipes', 'animation-grammar'):
            group = '风格配方' if parts[0] == 'style-recipes' else '动画语法'
            repo, source_path = 'alchaincyf/huashu-art-motion', f'references/{group}/{parts[1]}'
        elif library in ('heron-kit', 'heron-recipes') and len(parts) == 1:
            repo, source_path = 'heron', relative.as_posix()
        else:
            continue
        body = path.read_bytes().decode('utf-8')
        sections = body.split('---', 2)
        if len(sections) == 3 and not sections[0].strip():
            title = re.search(r'(?m)^一句话:[ \t]*(\S[^\r\n]*)', sections[1])
        else:
            title = re.match(r'# (\S[^\r\n]+)', body)
        if not title:
            continue
        alias = relative.with_suffix('').as_posix()
        if not re.fullmatch(r'[A-Za-z0-9_一-龥-]{1,80}(/[A-Za-z0-9_一-龥-]{1,80}){1,2}', alias):
            raise ValueError(f'invalid legacy card id: {alias}')
        key = f'{repo}/{source_path}'
        cards[key] = card_record(dict(source_repo=repo, source_path=source_path, source_revision=None,
                                      source_url=None if repo == 'heron' else f'https://github.com/{repo}/blob/HEAD/{quote(source_path)}',
                                      title=title[1].strip()[:255], body=body, legacy_card_id=alias), key)
    if not cards:
        raise ValueError(f'{root}: no legacy cards')
    return cards


def import_cards(cards, database):
    import pymysql

    with pymysql.connect(host='127.0.0.1', port=3307, database=database,
                         user=os.environ.get('HERON_DB_USER', 'root'),
                         password=os.environ.get('HERON_DB_PASSWORD') or getpass(f'{database} password: '),
                         connect_timeout=8, charset='utf8mb4') as conn:
        with conn.cursor() as cur:
            inserted = cur.executemany(INSERT, list(cards.values()))
            aliases = [(r['legacy_card_id'], r['card_key']) for r in cards.values() if 'legacy_card_id' in r]
            linked = 0
            if aliases:
                linked = cur.executemany('UPDATE heron_reference_card SET legacy_card_id = %s '
                                         'WHERE card_key = %s AND legacy_card_id IS NULL', aliases)
            # Verify keys and aliases before committing, including collisions on the numeric id.
            keys = list(cards)
            for start in range(0, len(keys), 250):
                batch = keys[start:start + 250]
                placeholders = ','.join(['%s'] * len(batch))
                cur.execute(f'SELECT card_key, legacy_card_id FROM heron_reference_card WHERE card_key IN ({placeholders})', batch)
                found = dict(cur.fetchall())
                mismatches = [k for k in batch if k not in found or (
                    'legacy_card_id' in cards[k] and found[k] != cards[k]['legacy_card_id'])]
                if mismatches:
                    raise RuntimeError(f'card keys or aliases not written; import not committed: {mismatches[:5]}')
        conn.commit()
    return inserted, linked


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('manifest', type=Path, nargs='?')
    parser.add_argument('--legacy-root', type=Path, help='path to the shipped reference-cards directory')
    parser.add_argument('--database', choices=('heron_dev', 'heron_prod'), default='heron_dev')
    parser.add_argument('--dry-run', action='store_true', help='validate/count rows without connecting')
    args = parser.parse_args()
    if (args.manifest is None) == (args.legacy_root is None):
        parser.error('provide exactly one of manifest or --legacy-root')
    try:
        cards = load_legacy_shelf(args.legacy_root) if args.legacy_root else load_manifest(args.manifest)
        result = {'cards': len(cards), 'sources': dict(sorted(Counter(c['source_repo'] for c in cards.values()).items()))}
        if not args.dry_run:
            result['inserted'], linked = import_cards(cards, args.database)
            result['existing'] = len(cards) - result['inserted']
            if args.legacy_root:
                result['aliases_added'] = linked
    except (OSError, ValueError) as exc:
        parser.exit(1, f'{exc}\n')
    print(json.dumps(result, ensure_ascii=True))


if __name__ == '__main__':
    main()
