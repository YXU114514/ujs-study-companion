(function (username, password, overwrite) {
  'use strict';
  // Exact public CAS page observed on the school WebVPN, not arbitrary school pages.
  var loginPath = '/https/77726476706e69737468656265737421e0f6528f69256243300d8db9d6562d/cas/login';
  function matchesPath(path, base) {
    return path === base || (path.indexOf(base + ';jsessionid=') === 0
      && /^;jsessionid=[A-Za-z0-9._!~\-]+$/.test(path.slice(base.length)));
  }
  function allowed(value) {
    try {
      var u = new URL(value, location.href);
      return u.protocol === 'https:' && u.hostname === 'webvpn.ujs.edu.cn'
        && (u.port === '' || u.port === '443') && !u.username && !u.password
        && matchesPath(u.pathname, loginPath);
    } catch (_) { return false; }
  }
  function allowedAction(form) {
    var raw = form.getAttribute('action');
    if (!raw) return false;
    var target = new URL(form.action);
    if (allowed(target.href)) return allowed(new URL(raw, document.baseURI).href);
    // WebVPN's page scripts expose the upstream CAS action and its root-relative attribute.
    var upstream = 'https://pass.ujs.edu.cn';
    return target.origin === upstream && !target.username && !target.password
      && matchesPath(target.pathname, '/cas/login') && matchesPath(raw.split(/[?#]/, 1)[0], '/cas/login')
      && new URL(raw, upstream).href === target.href;
  }
  function editable(input, form, type) {
    if (!input || input.form !== form || input.type !== type || input.readOnly
        || input.matches(':disabled') || window.getComputedStyle(input).visibility !== 'visible') return false;
    var bounds = input.getBoundingClientRect();
    if (bounds.width <= 0 || bounds.height <= 0) return false;
    for (var item = input; item; item = item.parentElement) {
      if (window.getComputedStyle(item).opacity === '0') return false;
    }
    return true;
  }
  function passwordFields(form, accountId, passwordId) {
    var account = form.querySelector('input#' + accountId + '[name="username"]');
    var secret = form.querySelector('input#' + passwordId);
    return editable(account, form, 'text') && editable(secret, form, 'password') ? [account, secret] : null;
  }
  try {
    if (window.top !== window.self || !allowed(location.href)) return 'unavailable';
    var form = document.getElementById('casLoginForm');
    if (!form || form.tagName !== 'FORM' || String(form.method).toLowerCase() !== 'post'
        || !allowedAction(form)) return 'unavailable';
    // The mobile template uses different IDs. Both templates also have a hidden encrypted-password input.
    var fields = passwordFields(form, 'mobileUsername', 'mobilePassword')
      || passwordFields(form, 'username', 'password');
    if (!fields) return 'unavailable';
    var account = fields[0], secret = fields[1];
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
    return account.value === username && secret.value === password ? 'filled' : 'unavailable';
  } catch (_) { return 'unavailable'; }
})
