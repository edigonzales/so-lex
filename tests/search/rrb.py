"""Read-only checks on the complete pilot. Same psql arguments as check.py."""
import check as suite
from check import check, query, rows, run

DECISIONS = "(SELECT * FROM entscheid WHERE art='RRB') pilot"


def batch(name, source, fields, **args):
    sql = query(name, **args)
    return rows(f"SELECT {fields} FROM {source} CROSS JOIN LATERAL ({sql}) r")


def verify(name, source, expected, key, predicate, **args):
    stats, = batch(name, source, f"""count(*) AS n, count(DISTINCT {key}) AS unique_rows,
        count(*) FILTER (WHERE ({predicate}) IS NOT TRUE) AS errors""", **args)
    check(stats == dict(n=expected, unique_rows=expected, errors=0), f'{name} {stats}')


DECISION_DEFAULTS = dict.fromkeys(("court", "decision_number", "collection", "volume", "division",
                                   "page_number", "year", "number", "consideration"))


def inventory():
    verify('rrb_metadata', DECISIONS, 150, 'r.rrb',
           'r.rrb=pilot.geschaeftsnummer AND r.decision_date=pilot.entscheiddatum AND r.total=1',
           rrb='pilot.geschaeftsnummer', title='NULL', department='NULL',
           from_date='NULL', to_date='NULL', allowed='NULL', page='NULL')
    verify('get_rrb_documents', DECISIONS, 309, 'r.document_id',
           'r.rrb=pilot.geschaeftsnummer AND length(r.source_sha256)=64 AND r.source_url IS NOT NULL',
           rrb='pilot.geschaeftsnummer')
    verify('get_rrb_outline', DECISIONS, 5922, 'r.element_id',
           "r.path IS NOT NULL AND (r.kind='Dokument' OR r.parent_id IS NOT NULL)",
           rrb='pilot.geschaeftsnummer', number='NULL', element_id='NULL')
    passages = batch('read_rrb', DECISIONS + """ JOIN fassung src ON src.objekt=pilot.entscheidstamm
        JOIN quelldokument pdf ON pdf.dokumentfassung=src.t_id AND pdf.rolle='Haupttext'
        JOIN gliederungselement root ON root.quelle=pdf.t_id AND root.art='Dokument'""",
           "r.text_id,r.original,r.source_sha256=pdf.sha256 AND r.status='ok' AS ok",
           rrb='pilot.geschaeftsnummer', number='NULL', element_id='root.t_ili_tid', full_context='true')
    originals = rows('''SELECT t.t_ili_tid AS text_id,t.inhalt AS original FROM textabschnitt t
                       JOIN gliederungselement g ON g.t_id=t.aelement JOIN quelldokument q ON q.t_id=g.quelle
                       JOIN fassung f ON f.t_id=q.dokumentfassung JOIN entscheid d ON d.entscheidstamm=f.objekt
                       WHERE d.art='RRB' AND q.rolle='Haupttext' ''')
    check(len(passages) == len(originals) == 5772 and all(r['ok'] for r in passages)
          and {r['text_id']: r['original'] for r in passages} == {r['text_id']: r['original'] for r in originals},
          'read_rrb all 5772 original texts and source hashes')
    # The previous 12,982 citations plus 26 explicit GER citations.
    check(rows("SELECT count(*) AS n FROM verweis WHERE entscheidsammlung='GER'") == [{"n": 26}],
          '26 GER citations in the original RRB pilot')
    verify('get_rrb_references', DECISIONS, 13008, 'r.reference_id',
           """r.rrb=pilot.geschaeftsnummer AND r.status IS NOT NULL
           AND (r.target_count>0)=(r.status IN ('Aufgeloest','TeilweiseAufgeloest'))""",
           rrb='pilot.geschaeftsnummer', element_id='NULL', full_context='false')
    stats, = batch('get_reference', 'verweis src', """
        count(DISTINCT r.reference_id) AS refs, count(DISTINCT r.target_id) AS targets,
        sum(cardinality(r.supporting_evidence)) AS evidence,
        sum(cardinality(r.supporting_versions)) AS versions,
        count(*) FILTER (WHERE r.status='Mehrdeutig' AND r.target_id IS NULL) AS ambiguous""",
                   reference_id='src.t_ili_tid')
    check(stats == dict(refs=13008, targets=4670, evidence=4054, versions=434, ambiguous=5),
          f'get_reference {stats}')
    verify('get_evidence', 'fundstelle src', 29894, 'r.evidence_id',
           """r.verified AND r.literal=src.wortlaut AND r.source_url IS NOT NULL
           AND (r.rrb IS NULL OR r.page_from<=r.page_to)""",
           evidence_id='src.t_ili_tid', context='0')
    pages, = rows("""SELECT count(*) AS total, count(*) FILTER (WHERE
        (CASE WHEN t.seitevon=t.seitebis THEN c.seitevon=t.seitevon AND c.seitebis=t.seitebis
         ELSE EXISTS (SELECT FROM seitenbereich s WHERE s.abschnitt=t.t_id AND s.seite=c.seitevon
                      AND c.beginn>=s.beginn AND c.beginn<s.endeexklusiv)
          AND EXISTS (SELECT FROM seitenbereich s WHERE s.abschnitt=t.t_id AND s.seite=c.seitebis
                      AND c.endeexklusiv>s.beginn AND c.endeexklusiv<=s.endeexklusiv) END)
        IS TRUE) AS valid
        FROM fundstelle c JOIN textabschnitt t ON t.t_id=c.textquelle
        JOIN gliederungselement g ON g.t_id=t.aelement JOIN quelldokument q ON q.t_id=g.quelle
        JOIN fassung f ON f.t_id=q.dokumentfassung JOIN entscheid d ON d.entscheidstamm=f.objekt
        WHERE d.art='RRB'""")
    check(pages['total'] == pages['valid'] == 13339, f"RRB evidence pages {pages}")
    verify('find_rrb_by_decision', DECISIONS, 48, 'r.target_id',
           'r.rrb<>pilot.geschaeftsnummer', rrb='pilot.geschaeftsnummer',
           **dict.fromkeys(DECISION_DEFAULTS, 'NULL'))
    verify('find_rrb_by_provision', 'erlass law', 4432, 'r.target_id',
           'r.rrb IS NOT NULL AND r.evidence_id IS NOT NULL', bgs='law.nummer', version_id='NULL', element_id='NULL',
           version='NULL', kind='NULL', number='NULL', paragraph='NULL')


def graph():
    result = batch('related_rrb', DECISIONS, 'pilot.geschaeftsnummer AS origin,r.*',
                   allowed='NULL', rrb='pilot.geschaeftsnummer')
    pairs = set()
    for r in result:
        pair = (r['origin'], r['rrb'])
        if (pair in pairs or pair[0] == pair[1] or
                abs(sum(k['idf'] for k in r['shared']) - r['idf_score']) > 1e-10 or
                len({k['target'] for k in r['shared']}) != r['shared_count'] or
                any(not k['source_evidence'] or not k['related_evidence'] for k in r['shared'])):
            raise AssertionError(pair)
        pairs.add(pair)
    check(bool(pairs) and all(sum(a == src for a, _ in pairs) <= 10 for src, _ in pairs),
          f'related_rrb {len(pairs)} pairs for {len({a for a, _ in pairs})} RRB')


def sections():
    origin = '2024/460'
    outline = run('get_rrb_outline', rrb=origin, number=None, element_id=None)
    source, = [r for r in outline if r['number'] == '3.2.2.3']
    hits = run('related_sections', allowed=None, rrb=origin, element_id=source['element_id'])
    check([r['rrb'] for r in hits] == [
        '2024/221', '2023/1123', '2023/848', '2026/1476', '2025/2198',
        '2022/1920', '2022/1663', '2022/1039', '2023/219', '2018/1117'],
        'Balsthal hearing: ten distinct decisions in weighted cosine order')
    first, second = hits[:2]
    check(first['section'] == '2.2.3' and first['letter'] == 'b'
          and second['section'] == '3.3.2' and second['letter'] is None
          and round(first['similarity'], 4) == 0.8366
          and first['similarity'] == second['similarity'], 'Equal scores ordered by date')
    check(all(0 < r['similarity'] <= 1 and r['norm_count'] >= r['shared_count'] == len(r['shared'])
              and abs(sum(k['idf'] for k in r['shared']) - r['idf_score']) < 1e-10 for r in hits),
          'Section weights and distinct evidence')
    letter = hits[3]
    check(letter['letter'] == 'b' and letter['section'] == '2.3.2.2'
          and letter['shared_count'] == letter['norm_count'] == 2,
          'Langendorf letter excludes sibling citations')
    branch = run('read_rrb', rrb=letter['rrb'], element_id=letter['section_id'],
                 number=None, full_context=True)
    check(any(x['number'] == 'c' and x['heading'] == 'Begründungspflicht' for x in branch),
          'Parent context includes application in adjacent letter')
    for side, rrb in [('source_evidence', origin), ('related_evidence', first['rrb'])]:
        item, = run('get_evidence', evidence_id=first['shared'][0][side], context=0)
        check(item['verified'] and item['rrb'] == rrb, f'Verified {side}')
    reverse = run('related_sections', allowed=None, rrb=first['rrb'], element_id=first['element_id'])
    check(any(r['element_id'] == source['element_id'] and r['similarity'] == first['similarity']
              for r in reverse), 'Letter as input and symmetric similarity')
    check(not run('related_sections', allowed=None, rrb=origin, element_id=first['element_id'])
          and not run('related_sections', allowed=None, rrb=origin, element_id=outline[0]['element_id']),
          'Foreign element and non-section rejected')


def examples():
    def metadata(**filters):
        return run('rrb_metadata', **(dict(rrb=None, title=None, from_date=None, to_date=None,
                                          department=None, allowed=None, page=None) | filters))

    pages = [r for page in range(1, 16) for r in metadata(page=page)]
    check(len(pages) == len({r['rrb'] for r in pages}) == 150 and
          all(r['total'] == 150 and r['has_text'] for r in pages) and metadata(page=16)[0]['total'] == 150
          and metadata(page=16)[0]['rrb'] is None,
          'All 15 pages without duplicates')
    for code, total in [('BJD',93), ('VWD',26), ('DDI',16), ('DBK',4), ('FD',1), ('STK',10)]:
        hits = metadata(department=code.lower())
        check(hits[0]['total'] == total and hits == metadata(department=hits[0]['department']),
              f'{code} {total}')
    hits = metadata(title='PLANUNG balsth', department='BJD', from_date='2024-03-26', to_date='2024-03-26')
    check([r['rrb'] for r in hits] == ['2024/460'] and metadata(title='Balsth %')[0]['total'] == 0
          and metadata(title='Balsth Nirgendwo')[0]['total'] == 0, 'Literal fragments, AND, date boundaries')

    def read(rrb='2024/460', number=None, element=None, full=False):
        return run('read_rrb', rrb=rrb, number=number, element_id=element, full_context=full)

    entry, = read(number='3.2')
    check(entry['original'].strip() == '3.2 Behandlung der Beschwerden' and entry['page_from'] == 6,
          '2024/460 heading on page 6')
    branch = read(element=entry['element_id'], full=True)
    check(len(branch) == 38 and branch[0] == entry and branch[-1]['page_to'] == 52,
          '2024/460 subtree')
    check(read('2010/1071', 'a')[0]['status'] == 'ambiguous_element'
          and read('2010/1071', element=entry['element_id'])[0]['status'] == 'not_found'
          and read(number='3.2', element=entry['element_id'])[0]['status'] == 'invalid_input',
          'Ambiguous number, foreign UUID, conflicting parameters')
    refs = run('get_rrb_references', rrb='2024/460', element_id=entry['element_id'], full_context=True)
    check(bool(refs) and {r['element_id'] for r in refs} <= {r['element_id'] for r in branch},
          'References stay within subtree')
    hit, = run('find_rrb_by_decision', rrb='2024/460', **DECISION_DEFAULTS)
    check(hit['rrb']=='2025/1213' and hit['page_from']==9 and '2024/460' in hit['literal'],
          'Incoming decision on page 9')
    evidence, = run('get_evidence', evidence_id=hit['evidence_id'], context=12)
    check(evidence['literal']==hit['literal'] and evidence['rrb']==hit['rrb'] and
          len(evidence['before_text'])==12 and len(evidence['after_text'])==12, 'Evidence context')
    params = dict(version_id=None, element_id=None, bgs='721.521', kind='Artikel', number='1', version='LexWork:5292')
    both = run('find_rrb_by_provision', **params, paragraph=None)
    check(len(both)==2 and {r['rrb'] for r in both}=={'2015/1969'} and
          not run('find_rrb_by_provision', **params, paragraph='3') and
          not run('find_rrb_by_provision', **(params | dict(version='LexWork:0')), paragraph=None),
          'IVöB article, absent paragraph, foreign version')
    for paragraph in ('1','2'):
        target, = run('find_rrb_by_provision', **params, paragraph=paragraph)
        detail, = run('get_reference', reference_id=target['reference_id'])
        check(target in both and detail['element_number']==paragraph and detail['status']=='Aufgeloest'
              and detail['target_id']==target['target_id'] and target['page_from']==2,
              f'IVöB paragraph {paragraph} and reverse lookup')
    check(not run('related_rrb', allowed=None, rrb='1900/0'), 'Unknown decision has no related decisions')
    ranked = run('related_rrb', allowed=None, rrb='2024/460')
    check([r['rrb'] for r in ranked] == [
        '2023/1123', '2022/1663', '2026/1476', '2024/221', '2022/282',
        '2025/2198', '2023/848', '2024/541', '2024/260', '2022/1039'],
        'Document IDF promotes Gunzgen above Härkingen')
    tied = run('related_rrb', allowed=None, rrb='2023/848')[-2:]
    check([r['rrb'] for r in tied] == ['2026/1247', '2021/358']
          and tied[0]['idf_score'] == tied[1]['idf_score'], 'Document IDF tie resolved by date')
    top = ranked[0]
    check(round(top['idf_score'], 4) == 63.1004, 'Schönenwerd document IDF')
    check(top['rrb']=='2023/1123' and top['shared_count']==25, '25 common targets, Balsthal and Schönenwerd')


if __name__ == '__main__':
    examples()
    sections()
    inventory()
    graph()
    print(suite.checks, 'checks passed')
