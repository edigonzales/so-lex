"""Run the unmodified search SQL against the pilot database via psql."""
import json
from pathlib import Path
import re
import subprocess
import sys

SQL = Path(__file__).resolve().parents[2] / 'search/src/main/resources/sql'
PARAM = re.compile(r'(?<![:\[]):([a-z_]+)')
command = sys.argv[1:] or ['psql']
checks = 0


def query(name, **expressions):
    # Only fixed test SQL expressions are substituted, never user input.
    sql = (SQL / (name + '.sql')).read_text().strip().removesuffix(';')
    if set(PARAM.findall(sql)) != set(expressions):
        raise ValueError(f'Parameter mismatch in {name}')
    return PARAM.sub(lambda m: expressions[m[1]], sql)


def rows(sql):
    script = """\\set ON_ERROR_STOP on
BEGIN READ ONLY;
SET LOCAL search_path = :"schema", pg_catalog;
SET LOCAL jit = off;
SELECT row_to_json(r) FROM (
%s
) r;
ROLLBACK;
""" % sql
    result = subprocess.run([*command, '-XqAt', '-f', '-'], input=script,
                            text=True, stdout=subprocess.PIPE, check=True)
    return [json.loads(line) for line in result.stdout.splitlines()]


def check(condition, label):
    global checks
    if not condition:
        raise AssertionError(label)
    checks += 1
    print('OK', label, flush=True)


def run(name, **values):
    def literal(value):
        return 'NULL' if value is None else "'" + str(value).replace("'", "''") + "'"
    return rows(query(name, **{k: literal(v) for k, v in values.items()}))


def version(bgs, day=None, key=None):
    row, = run('get_version', bgs=bgs, as_of=day, version=key)
    return row


def read(edition, number, paragraph=None, letter=None, item=None, full=False, kind='Paragraph'):
    return run('read_provision', element_id=None, version_id=edition, kind=kind, number=number,
               paragraph=paragraph, letter=letter, item=item, full_context=full)


def outline(edition, root=None):
    return run('get_outline', version_id=edition, root_id=root)


def inventory():
    cases = [
        ('find_law', 'erlass x', dict(query='x.nummer'), 'r.bgs=x.nummer', 1491),
        ('list_versions', 'erlass x', dict(bgs='x.nummer'), 'r.source_url IS NOT NULL', 3335),
        ('get_version', 'fassung x JOIN erlass e ON e.stamm=x.objekt',
         dict(bgs='e.nummer', version='x.versionskennung', as_of='NULL'),
         "r.status='ok' AND r.version_id=x.t_ili_tid", 3335),
        ('get_outline', 'fassung x', dict(version_id='x.t_ili_tid', root_id='NULL'),
         'r.element_id IS NOT NULL', 187016),
    ]
    for name, source, params, valid, expected in cases:
        sql = query(name, **params)
        result, = rows(f"""SELECT count(*) AS total, count(*) FILTER (WHERE {valid}) AS valid
                            FROM {source} CROSS JOIN LATERAL ({sql}) r""")
        check(result['valid'] == result['total'] == expected, f'{name} {result}')


def provisions():
    # Probe a real address in each edition. Never pick a random duplicate.
    sql = query('read_provision', element_id='NULL', version_id='x.edition', kind='x.kind', number='x.num',
                paragraph='NULL', letter='NULL', item='NULL', full_context='false')
    counts = rows(f"""WITH samples AS MATERIALIZED (
        SELECT f.t_ili_tid AS edition,coalesce(n.art,'Paragraph') AS kind,coalesce(n.nummer,'1') AS num
        FROM fassung f JOIN erlass e ON e.stamm=f.objekt
        JOIN quelldokument q ON q.dokumentfassung=f.t_id AND q.rolle='Haupttext'
        LEFT JOIN LATERAL (
            SELECT art,nummer FROM gliederungselement
            WHERE quelle=q.t_id AND art IN ('Paragraph','Artikel') AND nummer IS NOT NULL
            ORDER BY string_to_array(pfad,'/')::integer[] LIMIT 1
        ) n ON true
    )
    SELECT r.status,count(DISTINCT x.edition) AS editions,
           count(*) FILTER (WHERE r.version_id IS DISTINCT FROM x.edition OR r.source_url IS NULL
                            OR (r.status<>'ok' AND r.original IS NOT NULL)) AS errors
    FROM samples x CROSS JOIN LATERAL ({sql}) r GROUP BY r.status ORDER BY r.status""")
    check(sum(c['editions'] for c in counts) == 3335 and all(c['errors'] == 0 for c in counts)
          and all(c['status'] in ('ok','no_structure','no_text','ambiguous_element','repealed')
                  for c in counts), f'read_provision {counts}')


def historical_pdfs():
    for bgs, key, kind, number, title in [
        ('126.3', '5232', 'Paragraph', '402bis', 'Sekundarschule P'),
        ('711.41', '5096', 'Paragraph', '2', '2. Reglemente der Gemeinden'),
        ('111.51', '15', 'Artikel', '1', 'Zweck'),
    ]:
        uid = version(bgs, key='LexWork:' + key)['version_id']
        result = read(uid, number, kind=kind)
        check(result[0]['status'] == 'ok' and result[0]['heading'] == title,
              f'Historical PDF {bgs} {kind} {number}')
    uid = version('122.218', key='LexWork:1034')['version_id']
    check(read(uid, '36')[0]['status'] == 'no_structure', 'External VRG reference excluded')
    uid = version('331.17', key='LexWork:1171')['version_id']
    tree = outline(uid)
    check(len(tree) == 25 and all(r['kind'] == 'Abschnitt' for r in tree), 'Decimal sections')


def examples():
    for term in ('PBG', '711.1', 'BGS 711.1', 'planungs- und baugesetz',
                 'Gesetz über öffentliche Beschaffungen', 'SubG', 'IVöB', 'Baugesetz', 'KDV', 'PAG', 'Planungsausgleichsgesetz', 'VWW'):
        expected = {
            'Gesetz über öffentliche Beschaffungen': ['721.54'], 'SubG': ['721.54'],
            'IVöB': ['721.521', '721.532'], 'Baugesetz': [], 'KDV': ['436.11'],
            'PAG': ['711.18'], 'Planungsausgleichsgesetz': ['711.18'], 'VWW': ['931.72'],
        }.get(term, ['711.1'])
        found = [r['bgs'] for r in run('find_law', query=term)]
        check(found == expected, f'{term} -> {found}')

    history = run('list_versions', bgs='736.12')
    check(len(history) == 7 and history[0]['version'] == 'LexWork:5693'
          and history[-1]['version'] == 'LexWork:1098', 'History 736.12')
    for day, expected in [('2026-12-31', 'LexWork:4712'), ('2027-01-01', 'LexWork:5693')]:
        check(version('736.12', day)['version'] == expected, f'736.12 on {day}')
    check(version('736.12', '1900-01-01')['status'] == 'no_version', 'Before first version')
    check(version('100.1', '2021-06-26')['status'] == 'no_version', 'Repeal date')
    check(version('711.1', '2024-10-01', 'LexWork:5470')['status'] == 'invalid_request',
          'Mutually exclusive parameters')
    check(version('711.1', key='LexWork:132')['status'] == 'no_version', 'Wrong law')
    today, = rows('SELECT current_date AS day')
    check(version('711.1') == version('711.1', today['day']), 'Current date')
    before = version('711.1', '2024-09-30')
    after = version('711.1', '2024-10-01')
    check(before['version'] == 'LexWork:5436' and after['version'] == 'LexWork:5470',
          'PBG version boundary')
    uid = after['version_id']
    exact, = read(uid, '18', '2')
    previous, = read(before['version_id'], '18', '2')
    check(exact['original'] == previous['original'] and 'offensichtlich unzweckmässig' in exact['original']
          and exact['print_url'].endswith('/5470/pdf_file') and exact['structure_origin'] == 'Amtlich'
          and exact['heading'] == 'd) Genehmigung', 'PBG exact wording, heading and source')
    context = read(uid, '18', '2', full=True)
    check([r['element_number'] for r in context] == ['18','1','2','3']
          and [r for r in context if r['in_selection']] == [exact], 'Full context and selection')
    check(len(read(uid, '18')) == 4, 'Whole provision')
    missing, = read(uid, '18', '99', full=True)
    check(missing['status'] == 'no_element' and missing['original'] is None, 'Missing subsection')
    check(read(uid, '9bis')[0]['status'] == 'no_text', 'Placeholder')
    check(read(uid, '5bis')[0]['status'] == 'ok', 'Inserted provision')
    article = version('111.1', key='LexWork:5327')
    check(read(article['version_id'], '18', '2', kind='Artikel')[0]['status'] == 'ok', 'KV article')
    covid = version('100.1', key='LexWork:5005')
    check(read(covid['version_id'], '2bis','1','bbis','1')[0]['element_number'] == '1.', 'Nested item')
    pdf = version('131.1', key='LexWork:132')
    part = read(pdf['version_id'], '164','2')[0]
    check(part['structure_origin'] == 'Rekonstruiert' and part['page_from'] == 35
          and part['source_url'].endswith('/132/pdf_file'), 'GG PDF page 35')
    unstructured = version('111.21', key='LexWork:839')
    result, = read(unstructured['version_id'], '1')
    check(result['status'] == 'no_structure' and result['source_url'].endswith('/839/pdf_file'),
          'Unstructured PDF retains source')
    duplicate = version('126.2', key='LexWork:1323')
    result, = read(duplicate['version_id'], '1')
    check(result['status'] == 'ambiguous_element' and result['original'] is None, 'Duplicate paragraph')
    tree = outline(uid)
    check(len(tree) == 206 and sum(r['kind'] == 'Abschnitt' for r in tree) == 20, 'PBG outline')
    root, = [r for r in tree if r['title'] == 'Ortsplanung']
    branch = outline(uid, root['element_id'])
    check(len(branch) == 51 and branch[0] == root and
          [r['number'] for r in branch[1:4]] == ['9','9bis','10'], 'Subtree and numeric ordering')
    check(not outline(before['version_id'],root['element_id']), 'Foreign subtree excluded')


if __name__ == '__main__':
    examples()
    historical_pdfs()
    inventory()
    provisions()
    print(checks, 'checks passed')
