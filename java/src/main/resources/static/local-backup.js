'use strict';

// v1: 32 raw SHA-256 bytes over everything that follows, one UTF-8 JSON line, then original images in order.
// This detects damage, not authorship. Never trust a record or a filename from the package.
const albumLimit = 200;
const albumBytes = 64*1024*1024;
const albumTooBig = '备份包超过 64 MiB。请保留原件，不能分批或部分恢复。';
const albumInvalid = '备份格式或记录无效，请选择完整的 .mwalbum 文件。';

function checkAlbumCount(entries) {
  if (!Array.isArray(entries) || !entries.length) throw new Error('没有可备份或恢复的私藏。');
  if (entries.length > albumLimit) throw new Error('备份包超过 200 件，不能导出或恢复部分私藏。');
}

async function checkAlbumPictures(entries) {
  let pixels = 0;
  for (const entry of entries) {
    const checked = await readLocalPicture(entry.picture);
    pixels += checked.pixels;
    if (pixels > 240000000) throw new Error('备份包图片合计超过 2.4 亿像素，不能导出或恢复部分私藏。');
  }
}

async function exportAlbum(owner) {
  // Read a fresh snapshot, not the current page or search results. One extra key detects overflow.
  const items = await localRecords(owner, null, albumLimit+1);
  checkAlbumCount(items);
  const entries = items.map(({id,created,title,tags,description,picture}) =>
    ({id,created,title,tags,description,type:picture.type,size:picture.size}));
  const header = JSON.stringify({format:'mwalbum',version:1,owner,entries})+'\n';
  const body = new Blob([header,...items.map(item => item.picture)]);
  if (32 + body.size > albumBytes) throw new Error(albumTooBig);
  await checkAlbumPictures(items);
  const hash = await crypto.subtle.digest('SHA-256',await body.arrayBuffer());
  const link = document.createElement('a');
  link.href = URL.createObjectURL(new Blob([hash,body],{type:'application/octet-stream'}));
  link.download = `meme-world-${new Date().toISOString().slice(0,10)}.mwalbum`;
  link.click();
  setTimeout(() => URL.revokeObjectURL(link.href),60000);
  message(`已发起下载，共 ${items.length} 件。备份未加密，请确认文件已保存并妥善保管。`);
}

async function readAlbum(file,owner) {
  if (file.size > albumBytes) throw new Error(albumTooBig);
  const bytes = new Uint8Array(await file.arrayBuffer());
  const hash = new Uint8Array(await crypto.subtle.digest('SHA-256',bytes.subarray(32)));
  if (!hash.every((value,i) => value === bytes[i])) throw new Error('备份校验失败，文件可能已损坏或不完整。');
  // Even 200 fully escaped records fit in 2 MiB. Never parse an arbitrary image-sized JSON string.
  const end = bytes.indexOf(10,32);
  if (end < 0 || end > 2*1024*1024) throw new Error(albumInvalid);
  let manifest;
  try {
    manifest = JSON.parse(new TextDecoder('utf-8',{fatal:true}).decode(bytes.subarray(32,end)));
  } catch (error) {
    if (error instanceof SyntaxError || error instanceof TypeError) throw new Error(albumInvalid);
    throw error;
  }
  if (manifest?.format !== 'mwalbum' || manifest.version !== 1) throw new Error(albumInvalid);
  if (manifest.owner !== owner) throw new Error('备份账号与当前账号不同，请登录同名账号再恢复。');
  checkAlbumCount(manifest.entries);
  const records = [], ids = new Set();
  let offset = end+1;
  for (const entry of manifest.entries) {
    if (!entry) throw new Error(albumInvalid);
    const {id,created,title,tags,description,type,size} = entry;
    if (typeof id !== 'string' || !/^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/.test(id) || ids.has(id)
        || !Number.isSafeInteger(created) || created < 0 || created > 8640000000000000
        || typeof title !== 'string' || !title.trim() || title.length > 120 || /[\r\n]/.test(title)
        || typeof description !== 'string' || description.length > 1000
        || !Array.isArray(tags) || !tags.every(t => typeof t === 'string' && t.trim() && !/[,，\r\n]/.test(t))
        || tags.join(',').length > 240 || new Set(tags).size !== tags.length
        || !['image/png','image/jpeg'].includes(type) || !Number.isInteger(size) || size <= 0 || offset+size > bytes.length) {
      throw new Error(albumInvalid);
    }
    ids.add(id);
    const picture = new Blob([bytes.subarray(offset,offset+size)],{type});
    records.push({id,created,title,tags,description,picture});
    offset += size;
  }
  if (offset !== bytes.length) throw new Error(albumInvalid);
  await checkAlbumPictures(records);
  return records;
}

function bindAlbumBackup(owner) {
  const save = $('#album-export'), restore = $('#album-import'), picker = $('#album-file');
  save.onclick = () => run(save,async () => {
    message('正在检查全部私藏并生成备份…');
    await exportAlbum(owner);
  });
  restore.onclick = () => { if (!busy) picker.click(); };
  picker.onchange = () => {
    const file = picker.files[0];
    picker.value = '';
    if (!file) return;
    run(restore,async () => {
      message('正在校验备份和原图，尚未写入…');
      const records = await readAlbum(file,owner);
      if (!confirm(`将 ${records.length} 件私藏恢复到本机账号 ${owner}？只添加缺少的记录号，已有记录保留本机修改。校验不能证明来源，请只恢复可信备份。`)) {
        return message('已取消恢复，未写入私藏。');
      }
      const added = await localRecords(owner,{restore:records});
      await show('local');
      message(`恢复完成：新增 ${added} 件，跳过已有 ${records.length-added} 件。`);
    });
  };
}
