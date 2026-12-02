'use strict';

const form = document.getElementById('login');
const error = document.getElementById('error');
const button = form.querySelector('button');
document.getElementById('user').focus();

form.addEventListener('submit', async event => {
  event.preventDefault();
  error.hidden = true;
  button.disabled = true;
  button.textContent = 'Đang kiểm';
  try {
    const response = await fetch('api/login', {
      method: 'POST',
      headers: { 'X-Requested-With': 'learninge-admin', 'Content-Type': 'application/json' },
      body: JSON.stringify({ user: form.user.value, password: form.password.value }),
    });
    if (response.ok) {
      location.replace('/');
      return;
    }
    const body = await response.json().catch(() => null);
    error.textContent = body && body.errors ? body.errors[0] : 'Không đăng nhập được (lỗi ' + response.status + ')';
  } catch (e) {
    error.textContent = 'Không kết nối được server';
  }
  error.hidden = false;
  form.password.value = '';
  form.password.focus();
  button.disabled = false;
  button.textContent = 'Đăng nhập';
});
