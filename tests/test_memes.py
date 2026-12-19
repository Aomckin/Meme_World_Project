"""Cultural membership is neither file identity nor a pairwise guess."""
import pytest
from fastapi.testclient import TestClient

from test_core_flow import clients, image_bytes, upload, legacy_entry, manage_holding
from world.app import create_app
from world.backup import main as snapshot


def create(client, name, description='表达范式'):
    response = client.post('/memes', data={'name':name, 'description':description})
    assert response.status_code == 303, response.text
    return int(response.headers['location'].split('/')[-1])


def claim(client, mid, work, reason=''):
    return client.post('/memberships', data={'meme_id':mid, 'artifact_id':work, 'reason':reason})


def link(client, source, target, kind='version_candidate'):
    return client.post(f'/artifacts/{source}/links', data={'target_id':target, 'kind':kind})


def test_concepts_survive_without_works_and_do_not_infer_identity(clients):
    a, b, data = clients
    one = create(a, '  夜行  ', '  夜深了还在营业  ')
    assert create(b, '夜行', '夜深了还在营业') == one
    other = create(b, '夜行', '夜行动物')
    assert other != one
    assert a.post('/memes', data={'name':'  ', 'description':'内容'}).status_code == 422
    assert a.post('/memes', data={'name':'空白', 'description':'   '}).status_code == 422
    assert b.get('/api/memes?q=夜深').json()['items'][0]['creator'] == '策展人'
    assert b.get('/api/memes?q=夜深').json()['items'][0]['work_count'] == 0
    assert a.get('/memes/99999').status_code == a.get('/api/memes/99999').status_code == 404
    x = upload(a, '原作')['artifact_id']
    y = upload(b, '改编', content=image_bytes('JPEG'))['artifact_id']
    assert link(a, y, x, 'same_meme').status_code == 303
    assert b.get(f'/api/artifacts/{x}').json()['memes'] == []
    assert b.get(f'/api/artifacts/{y}').json()['memes'] == []
    assert claim(a, one, x).status_code == 303
    assert claim(a, one, y, '使用了同样的句式').status_code == 303
    assert claim(b, other, y).status_code == 303
    assert link(b, y, x, 'derived_from').status_code == 303
    with TestClient(create_app(data), base_url='http://127.0.0.1', follow_redirects=False) as visitor:
        assert visitor.get('/memes').status_code == visitor.get(f'/memes/{one}').status_code == 200
        assert visitor.post('/memes', data={'name':'未登录','description':'不可创建'}).status_code == 401
        assert claim(visitor, other, x).status_code == 401
        first = visitor.get(f'/api/memes/{one}').json()
        assert [row['id'] for row in first['works']] == [x, y]
        assert first['adaptations'][0]['target_id'] == x and first['adaptations'][0]['source_id'] == y
        assert visitor.get(f'/api/memes/{other}').json()['adaptations'] == []
        assert [m['id'] for m in visitor.get(f'/api/artifacts/{y}').json()['memes']] == [one, other]
        assert '使用了同样的句式' in visitor.get(f'/memes/{one}').text
        assert first['works'][0]['other_memes'] == []
        assert first['works'][1]['other_memes'] == [{'id': other, 'name': '夜行'}]
        assert claim(a, other, y).status_code == 303
        assert len(visitor.get(f'/api/memes/{one}').json()['works'][1]['other_memes']) == 1
        manage_holding(['suspend', str(data), str(y)])
        after = visitor.get(f'/api/memes/{one}').json()
        assert after['works'] == [first['works'][0]] and after['adaptations'] == []
        assert visitor.get(f'/api/memes/{other}').json()['work_count'] == 0
        assert f'href="/memes/{other}"' not in visitor.get(f'/memes/{one}').text
        manage_holding(['restore', str(data), str(y)])
        assert visitor.get(f'/api/memes/{one}').json() == first


def test_independent_reasons_withdrawal_and_visibility(clients):
    a, b, data = clients
    mid = create(a, '留白')
    entry = upload(a, '不可泄漏的作品')
    work = entry['artifact_id']
    private = legacy_entry(data, '私人图')['artifact_id']
    old = legacy_entry(data, '仅授权图', public=True)['artifact_id']
    assert claim(a, mid, private).status_code == claim(a, mid, old).status_code == 404
    assert claim(a, mid+999, work).status_code == 404
    assert '私人图' not in a.get(f'/memes/{mid}').text and '仅授权图' not in a.get(f'/memes/{mid}').text
    assert claim(a, mid, work, '旧理由').status_code == 303
    assert claim(a, mid, work, '更正理由').status_code == 303
    path = f'/memes/{mid}/works/{work}/remove'
    assert b.post(path).status_code == 404
    assert claim(b, mid, work, '<b>另一种解读</b>').status_code == 303
    detail = a.get(f'/api/memes/{mid}').json()
    assert detail['work_count'] == 1 and len(detail['works'][0]['claims']) == 2
    assert '旧理由' not in str(detail) and '更正理由' in str(detail)
    assert '&lt;b&gt;另一种解读' in a.get(f'/memes/{mid}').text
    assert b.post(path).status_code == 303
    assert a.post(f"/collection/{entry['id']}/remove").status_code == 303
    assert b.get(f'/api/memes/{mid}').json()['work_count'] == 1
    manage_holding(['suspend', str(data), str(work)])
    for url in ('/memes', '/api/memes', f'/memes/{mid}', f'/api/memes/{mid}'):
        result = a.get(url)
        assert result.status_code == 200
        assert '不可泄漏的作品' not in result.text and '更正理由' not in result.text
    assert b.get('/api/memes').json()['items'][0]['work_count'] == 0
    assert claim(a, mid, work).status_code == 404
    manage_holding(['restore', str(data), str(work)])
    assert '更正理由' in b.get(f'/memes/{mid}').text
    assert a.post(path).status_code == 303
    assert b.get(f'/api/memes/{mid}').json()['works'] == []
    assert b.get(f'/media/{work}/original').status_code == 200


def test_server_confirmed_versions_reuse_media_and_keep_both_identities(clients):
    a, b, data = clients
    original = upload(a, '星环原画·紫色第七号')['artifact_id']
    jpeg = image_bytes('JPEG', size=(162, 92))
    variant = upload(b, '另一文件', content=jpeg)['artifact_id']
    third = upload(a, '其他版本', content=image_bytes('PNG', size=(162, 92)))['artifact_id']
    private = legacy_entry(data, '非馆藏')['artifact_id']
    url = f'/media/{original}/versions/{variant}'
    args = [str(data), str(original), str(variant)]
    with pytest.raises(SystemExit):
        manage_holding(['attach-version', *args])
    assert link(b, variant, original).status_code == 303
    assert a.get(url+'/download').status_code == 404
    assert a.get(f'/api/artifacts/{original}').json()['versions'] == []
    files = set((data / 'media').iterdir())
    manage_holding(['attach-version', *args])
    assert link(a, third, original).status_code == 303
    manage_holding(['attach-version', str(data), str(original), str(third)])
    versions = a.get(f'/api/artifacts/{original}').json()['versions']
    assert [v['source_id'] for v in versions] == [variant, third]
    assert versions[0]['contributor'] == '访客' and versions[0]['width'] == 162
    assert not any(key in str(versions) for key in ('storage_key', 'sha256', 'asset_id'))
    assert set((data / 'media').iterdir()) == files
    assert a.get(url+'/original').content == jpeg and a.get(url+'/download').content == jpeg
    assert a.get(url+'/thumbnail').content == a.get(f'/media/{variant}/thumbnail').content
    assert b.get(f'/media/{original}/original').content == image_bytes('PNG')
    assert b.get(f'/media/{third}/versions/{variant}/original').status_code == 404
    assert a.get(f'/media/{original}/versions/{private}/original').status_code == 404
    assert upload(a, '重复版本', content=jpeg)['artifact_id'] == variant
    assert len(a.get('/api/holdings').json()['items']) == 3
    assert link(a, original, variant).status_code == 303
    for root, source in [(variant, original), (original, private), (original, original)]:
        with pytest.raises(SystemExit):
            manage_holding(['attach-version', str(data), str(root), str(source)])
    assert b.post(f'/artifacts/{variant}/links/{original}/remove').status_code == 303
    assert b.get(url+'/download').content == jpeg
    for disabled in (original, variant):
        manage_holding(['suspend', str(data), str(disabled)])
        for kind in ('original', 'thumbnail', 'download'):
            assert a.get(url+'/'+kind).status_code == 404
        remaining, hidden = (variant, '星环原画·紫色第七号') if disabled == original else (original, '另一文件')
        page = b.get(f'/artifacts/{remaining}')
        assert page.status_code == 200 and hidden not in page.text
        assert f'href="/artifacts/{disabled}"' not in page.text and url not in page.text
        metadata = b.get(f'/api/artifacts/{remaining}').json()
        assert hidden not in str(metadata)
        assert all(disabled not in (row['primary_id'], row['source_id']) for row in metadata['versions'])
        manage_holding(['restore', str(data), str(disabled)])
        assert b.get(url+'/original').status_code == 200
    manage_holding(['detach-version', *args])
    assert b.get(url+'/original').status_code == 404
    assert b.get(f'/media/{variant}/original').content == jpeg


def test_concepts_and_file_versions_survive_backup(clients):
    a, b, data = clients
    mid = create(a, '恢复词条')
    x = upload(a, '第一份')['artifact_id']
    y = upload(b, '第二份', content=image_bytes('JPEG'))['artifact_id']
    assert claim(b, mid, x, '保留署名').status_code == 303
    assert link(a, y, x).status_code == 303
    manage_holding(['attach-version', str(data), str(x), str(y)])
    backup, restored = data.parent / (data.name+'-snapshot'), data.parent / (data.name+'-restored')
    snapshot(['create', str(data), str(backup)])
    snapshot(['restore', str(backup), str(restored)])
    with TestClient(create_app(restored), base_url='http://127.0.0.1') as visitor:
        assert '保留署名' in visitor.get(f'/api/memes/{mid}').text
        assert visitor.get(f'/media/{x}/versions/{y}/download').content == image_bytes('JPEG')
        assert visitor.get(f'/api/artifacts/{x}').json()['versions'][0]['source_id'] == y
