(function (username, password, overwrite) {
  'use strict';
  // Exact public CAS page observed on the school WebVPN, not arbitrary school pages.
  var loginPath = '/https/77726476706e69737468656265737421e0f6528f69256243300d8db9d6562d/cas/login';
  function allowed(value) {
    try {
      var u = new URL(value, location.href);
      return u.protocol === 'https:' && u.hostname === 'webvpn.ujs.edu.cn'
        && (u.port === '' || u.port === '443') && !u.username && !u.password
        && (u.pathname === loginPath
          || (u.pathname.indexOf(loginPath + ';jsessionid=') === 0
            && /^;jsessionid=[A-Za-z0-9._!~\-]+$/.test(u.pathname.slice(loginPath.length))));
    } catch (_) { return false; }
  }
  try {
    if (window.top !== window.self || !allowed(location.href)) return 'unavailable';
    var form = document.getElementById('casLoginForm');
    if (!form || form.tagName !== 'FORM' || String(form.method).toLowerCase() !== 'post'
        || !form.getAttribute('action') || !allowed(form.action)) return 'unavailable';
    // Scope selectors to the password form: the SMS form repeats the username ID.
    var account = form.querySelector('input#username[name="username"]');
    var secret = form.querySelector('input#password');
    if (!account || !secret || account.form !== form || secret.form !== form
        || account.type !== 'text' || secret.type !== 'password'
        || account.disabled || secret.disabled || account.readOnly || secret.readOnly) return 'unavailable';
    if (typeof username !== 'string' || !username.trim() || username.length > 256
        || typeof password !== 'string' || !password || password.length > 1024
        || /[\r\n]/.test(username) || /[\r\n]/.test(password)) return 'unavailable';
    if (!overwrite && (secret.value !== '' || (account.value !== '' && account.value !== username))) return 'occupied';
    var setter = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set;
    setter.call(account, username);
    setter.call(secret, password);
    account.dispatchEvent(new Event('input', {bubbles:true}));
    account.dispatchEvent(new Event('change', {bubbles:true}));
    secret.dispatchEvent(new Event('input', {bubbles:true}));
    secret.dispatchEvent(new Event('change', {bubbles:true}));
    // The school handles password encryption, CAPTCHA and the user's submit action.
    return 'filled';
  } catch (_) { return 'unavailable'; }
})
