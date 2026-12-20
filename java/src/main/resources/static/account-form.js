'use strict';

// Shared by the main gallery and the walk closeup. Never put invitation data in an address or browser storage.
function accountForm(form, collecting) {
  const submit = form.querySelector('[type=submit]');
  const toggle = form.querySelector('[data-join]');
  const fields = form.querySelector('[data-registration]');
  const demos = form.querySelector('[data-demos]');
  const title = form.querySelector('h2');
  const error = form.querySelector('[role=alert]');
  const {username,password,invitation,confirmation} = form.elements;
  function mode(join) {
    const save = collecting();
    fields.hidden = invitation.disabled = confirmation.disabled = !join;
    if (demos) { demos.hidden = join || !demos.querySelector('small').textContent; demos.open = false; }
    title.textContent = join ? '接受邀请' : save ? '登录并收藏' : '登录本馆';
    toggle.textContent = join ? '已有账号，返回登录' : '我有邀请码';
    submit.textContent = (join ? '注册' : '登录') + (save ? '并收藏' : join ? '并进入我的展馆' : '');
    password.autocomplete = join ? 'new-password' : 'current-password';
    password.value = invitation.value = confirmation.value = error.textContent = '';
  }
  toggle.onclick = () => {
    if (submit.disabled) return;
    mode(fields.hidden);
    username.focus();
  };
  form.closest('dialog').addEventListener('close',() => mode(false));
  return () => {
    const body = {username:username.value.trim(),password:password.value};
    if (fields.hidden) return {path:'/api/login', body};
    if (password.value !== confirmation.value) throw new Error('两次输入的密码不一致。');
    body.invitation = invitation.value.trim();
    return {path:'/api/register', body};
  };
}
