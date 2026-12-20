'use strict';

const letterDialog = $('#feedback-dialog');
const feedbackKinds = new Map([...letterDialog.querySelectorAll('option')].map(o => [o.value,o.textContent]));
$('#feedback-inbox').onclick = e => run(e.currentTarget, () => show(user.admin ? 'mail' : 'feedback'));
$('#write-feedback').onclick = () => writeLetter();
letterDialog.querySelector('.close').onclick = () => { if (!busy) letterDialog.close(); };
letterDialog.oncancel = e => { if (busy) e.preventDefault(); };
letterDialog.onclose = () => {
  letterDialog.querySelector('form').reset();
  letterDialog.querySelector('form').onsubmit = null;
  letterDialog.querySelector('.subject').textContent = '';
  letterDialog.querySelector('[role=alert]').textContent = '';
};

function writeLetter({report,letter} = {}) {
  if (busy) return;
  const form = letterDialog.querySelector('form');
  $('#feedback-heading').textContent = letter ? `答复反馈 #${letter.id}` : report ? '对处理结果有异议' : '写给馆员';
  $('#feedback-kind').hidden = !!(report || letter);
  form.querySelector('.subject').textContent = report ? `举报 #${report.id} · 作品 #${report.artifactId} · ${report.reason}` : letter?.detail || '';
  $('#feedback-prompt').textContent = letter ? '答复内容（发送后不能修改）' : report ? '请说明需要重新核对的地方' : '想告诉馆员什么？';
  $('#feedback-notice').textContent = '只有提交人和馆员能查看。馆员会看到来信账号' + (report ? '及关联的举报编号' : '') + '。请勿填写密码、邀请码、个人隐私或联系方式。' +
    ($('#gallery-mode').dataset.pilot === 'true' ? '' : '演示馆员账号为多人共用。') +
    (report ? '每条举报限提交一次关联异议。' : '') + '发送或答复不会改变作品状态和原有处理记录。';
  form.onsubmit = event => {
    event.preventDefault();
    run(event.submitter,async () => {
      const detail = form.elements.detail.value.trim();
      if (!detail) throw new Error('请先填写内容。');
      const current = await api('/api/me');
      if (!current || current.username !== user.username || current.admin !== user.admin) {
        letterDialog.close();
        setUser(current);
        selectRoom('public');
        throw new Error('登录账号已改变，未发送。请刷新后重新确认。');
      }
      if (letter) {
        await api(`/api/admin/feedback/${letter.id}/reply`,'POST',{reply:detail});
      } else {
        await api('/api/feedback','POST',{category:report ? 'DISPUTE' : form.elements.category.value, detail, reportId:report?.id});
      }
      letterDialog.close();
      await show(letter ? 'mail' : 'feedback');
      message(letter ? '答复已送达提交人。' : '已交给馆员，可在「我的反馈」查看答复。');
    });
  };
  letterDialog.showModal();
  form.elements.detail.focus();
}

function showFeedback(items) {
  const staff = room === 'mail';
  const pending = items.filter(item => !item.reply).length;
  $('#count').textContent = `待答复 ${pending}　／　共 ${items.length} 条`;
  if (!items.length) {
    const empty = document.createElement('p');
    empty.className = 'empty';
    empty.textContent = staff ? '暂时没有收到反馈。' : '还没有反馈。遇到使用问题或想提建议，可以写给馆员。要举报作品，请在作品旁点「举报」。';
    works.append(empty);
  }
  for (const item of items) {
    const card = clone('#feedback-card');
    card.dataset.id = item.id;
    card.classList.toggle('pending', !item.reply);
    card.querySelector('.number').textContent = `反馈 #${item.id} · ${caseDate.format(new Date(item.createdAt))}`;
    card.querySelector('strong').textContent = item.reply ? '已答复' : '待答复';
    card.querySelector('h3').textContent = feedbackKinds.get(item.category) + (item.reportId ? ` · 举报 #${item.reportId}` : '') + (staff ? ` · ${item.author}` : '');
    card.querySelector('.detail').textContent = item.detail;
    if (item.reply) {
      card.querySelector('.reply').textContent = `馆员答复：${item.reply}`;
      card.querySelector('.handled').textContent = caseDate.format(new Date(item.repliedAt));
    } else if (staff) {
      card.querySelector('.case-actions').hidden = false;
      card.querySelector('.answer').onclick = () => writeLetter({letter:item});
    }
    works.append(card);
  }
}
