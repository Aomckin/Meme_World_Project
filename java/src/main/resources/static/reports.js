'use strict';

const reportDialog = $('#report-dialog');
const decisionDialog = $('#decision-dialog');
const outcomes = {DISMISSED:'已驳回', SUSPENDED:'已下架', ALREADY_SUSPENDED:'核实时已下架', RESTORED:'已恢复'};
const caseDate = new Intl.DateTimeFormat('zh-CN',{dateStyle:'medium',timeStyle:'short'});
const categories = new Map([...reportDialog.querySelectorAll('option')].map(o => [o.value,o.textContent]));

for (const dialog of [reportDialog,decisionDialog]) {
  dialog.querySelector('.close').onclick = () => { if (!busy) dialog.close(); };
  dialog.oncancel = event => { if (busy) event.preventDefault(); };
  dialog.onclose = () => {
    dialog.querySelector('form').reset();
    dialog.querySelector('[role=alert]').textContent = '';
    dialog.querySelector('.subject').textContent = '';
  };
}
$('#report-inbox').onclick = e => run(e.currentTarget, () => show(user.admin ? 'review' : 'reports'));

function addReportButton(card,artifactId,title) {
  const button = document.createElement('button');
  button.className = 'text report-work';
  button.textContent = '举报';
  button.setAttribute('aria-label',`举报作品《${title}》`);
  card.querySelector('.collect').before(button);
  button.onclick = () => {
    if (busy) return;
    reportDialog.querySelector('.subject').textContent = `作品 #${artifactId} · ${title}`;
    const form = reportDialog.querySelector('form');
    form.onsubmit = event => {
      event.preventDefault();
      run(event.submitter,async () => {
        const {id} = await api('/api/reports','POST',{
          artifactId,category:form.elements.category.value,detail:form.elements.detail.value.trim()
        });
        reportDialog.close();
        message(`举报 #${id} 已提交。可在「公共馆藏 → 我的举报」查看进度。`);
        button.textContent = '查看举报';
        button.setAttribute('aria-label','查看我的举报');
        button.onclick = () => run(button,() => show('reports'));
      });
    };
    reportDialog.showModal();
  };
}

function openDecision(item,outcome) {
  if (busy) return;
  const review = room === 'review';
  const label = {DISMISSED:'驳回举报', SUSPENDED:'下架作品', ALREADY_SUSPENDED:'确认已下架并结案', RESTORED:'恢复作品'}[outcome];
  const effect = {DISMISSED:'作品状态不变。', SUSPENDED:'所有引用这件作品的展览将隐藏它，原图、预览和下载将停止提供。',
    ALREADY_SUSPENDED:'作品保持下架，仅处理本条举报。', RESTORED:'所有引用这件作品的展览将按当前权限重新展示它。'}[outcome];
  const target = `作品 #${review ? item.artifactId : item.id}` + (item.title ? ` · ${item.title}` : '');
  $('#decision-heading').textContent = label;
  decisionDialog.querySelector('.subject').textContent = review ? `举报 #${item.id} ／ ${target}` : target;
  decisionDialog.querySelector('small').textContent = effect + (review ? '理由会回复给本条举报人，请勿写入他人的个人信息。' : '理由仅记入馆员操作记录。');
  const form = decisionDialog.querySelector('form');
  form.querySelector('.primary').textContent = `确认${label}`;
  form.onsubmit = event => {
    event.preventDefault();
    run(event.submitter,async () => {
      const reason = form.elements.reason.value.trim();
      if (!reason) throw new Error('请填写处理理由。');
      if (review) await api(`/api/admin/reports/${item.id}/decision`,'POST',{outcome,reason});
      else await api(`/api/admin/holdings/${item.id}/${item.active ? 'suspend' : 'restore'}`,'POST',{reason});
      decisionDialog.close();
      await show(room);
      message(`${review ? '举报' : '作品'} #${item.id} · ${outcomes[outcome]}。`);
    });
  };
  decisionDialog.showModal();
}

async function showReports(items) {
  const review = room === 'review';
  const linked = !review && items.some(item => item.outcome) ? new Set((await api('/api/feedback')).map(letter => letter.reportId)) : new Set();
  const pending = items.filter(item => !item.outcome).length;
  $('#count').textContent = `待处理 ${pending}　／　共 ${items.length} 条`;
  if (!items.length) {
    const empty = document.createElement('p');
    empty.className = 'empty';
    empty.textContent = review ? '还没有收到举报。' : '暂无举报。发现问题时，可在公共馆藏或公开展墙点击「举报」。';
    works.append(empty);
  }
  for (const item of items) {
    const card = clone('#report-card');
    card.dataset.id = item.id;
    card.classList.toggle('pending',!item.outcome);
    card.querySelector('.number').textContent = `举报 #${item.id} · ${caseDate.format(new Date(item.createdAt))}`;
    card.querySelector('strong').textContent = item.outcome ? outcomes[item.outcome] : '待处理';
    card.querySelector('h3').textContent = `作品 #${item.artifactId} · ${item.title ?? '当前已下架'}`;
    card.querySelector('.detail').textContent = categories.get(item.category) + (item.detail ? `：${item.detail}` : '');
    if (item.outcome) {
      card.querySelector('.reply').textContent = `处理理由：${item.reason}`;
      card.querySelector('.handled').textContent = `处理于 ${caseDate.format(new Date(item.handledAt))}`;
      if (!review) {
        const button = document.createElement('button');
        button.className = 'dispute';
        button.textContent = linked.has(item.id) ? '查看异议反馈' : '对结果有异议';
        button.onclick = () => linked.has(item.id) ? run(button, () => show('feedback')) : writeLetter({report:item});
        const actions = card.querySelector('.case-actions');
        actions.replaceChildren(button);
        actions.hidden = false;
      }
    } else if (review) {
      card.querySelector('.case-actions').hidden = false;
      const link = card.querySelector('a');
      if (item.title) link.href = `/media/${item.artifactId}/original`;
      else link.hidden = true;
      card.querySelector('.dismiss').onclick = () => openDecision(item,'DISMISSED');
      const resolve = card.querySelector('.resolve');
      resolve.textContent = item.title ? '下架作品' : '按已下架结案';
      resolve.onclick = () => openDecision(item,item.title ? 'SUSPENDED' : 'ALREADY_SUSPENDED');
    }
    works.append(card);
  }
  if (!review) return;
  const actions = await api('/api/admin/actions');
  const log = document.createElement('details');
  log.id = 'moderation-log';
  const summary = document.createElement('summary');
  summary.textContent = '馆员操作记录 · 最近 100 条';
  log.append(summary);
  for (const action of actions) {
    const line = document.createElement('p');
    const source = action.reportId ? `举报 #${action.reportId}` : '直接操作';
    line.textContent = `${caseDate.format(new Date(action.handledAt))} · ${action.reviewer} · ${source} · 作品 #${action.artifactId} · ${outcomes[action.outcome]}：${action.reason}`;
    log.append(line);
  }
  if (!actions.length) log.append('暂无操作记录。');
  $('#desk-filters').append(log);
}
