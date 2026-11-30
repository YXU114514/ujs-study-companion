// Synthetic DOM and credentials only. No browser, school request or real account.
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const assert = require('node:assert/strict');
const source = fs.readFileSync(path.join(__dirname, '../app/src/main/assets/fill-login.js'), 'utf8').trim();
const page = 'https://webvpn.ujs.edu.cn/https/77726476706e69737468656265737421e0f6528f69256243300d8db9d6562d/cas/login';
let checks = 0;

function fixture(options = {}) {
  const events = [], actions = [];
  class Input {
    constructor(type, value = '') { this.type = type; this._value = value; this.disabled = false; this.readOnly = false; }
    get value() { return this._value; }
    set value(value) { this._value = value; }
    dispatchEvent(event) { events.push([this, event.type]); }
  }
  const account = new Input('text', options.account || '');
  const secret = new Input('password', options.password || '');
  const captcha = new Input('text', 'captcha-is-untouched');
  const encrypted = new Input('text', 'school-owned-encrypted-field');
  const smsAccount = new Input('text', 'sms-is-untouched');
  const form = {
    tagName:'FORM', method:'post', action:options.action || page,
    getAttribute(name) { return name === 'action' ? this.action : null; },
    querySelector(selector) {
      if (selector === 'input#username[name="username"]') return account;
      if (selector === 'input#password') return secret;
      throw new Error('Unexpected selector');
    },
    submit() { actions.push('submit'); },
    requestSubmit() { actions.push('requestSubmit'); }
  };
  account.form = secret.form = form;
  const sandbox = { URL, HTMLInputElement:Input,
    location:{href:options.url || page},
    document:{getElementById(id) { return id === 'casLoginForm' ? form : null; }},
    Event:class { constructor(type, init) { this.type = type; this.bubbles = init.bubbles; } }
  };
  sandbox.window = sandbox;
  sandbox.self = sandbox;
  sandbox.top = options.iframe ? {} : sandbox;
  vm.createContext(sandbox);
  return {
    account, secret, captcha, encrypted, smsAccount, form, sandbox, events, actions,
    fill(username = 'synthetic-student', password = 'synthetic-password', overwrite = false) {
      const result = vm.runInContext(source + '(' + JSON.stringify(username) + ','
        + JSON.stringify(password) + ',' + JSON.stringify(overwrite) + ');', sandbox);
      assert.equal(captcha.value, 'captcha-is-untouched');
      assert.equal(encrypted.value, 'school-owned-encrypted-field');
      assert.equal(smsAccount.value, 'sms-is-untouched');
      assert.deepEqual(actions, []);
      assert.equal(sandbox.username, undefined);
      assert.equal(sandbox.password, undefined);
      checks++;
      return result;
    }
  };
}

const normal = fixture();
const weirdSecret = ' synthetic-密碼"\\n\u2028\u2029</script>\' '; // Preserve every character, including spaces.
assert.equal(normal.fill('synthetic-账号"', weirdSecret), 'filled');
assert.equal(normal.account.value, 'synthetic-账号"');
assert.equal(normal.secret.value, weirdSecret);
assert.deepEqual(normal.events.map(e => e[1]), ['input', 'change', 'input', 'change']);
assert.equal(normal.fill('different', 'different'), 'occupied');
assert.equal(normal.secret.value, weirdSecret);
assert.equal(normal.fill('replacement', 'replacement-password', true), 'filled');
assert.equal(normal.account.value, 'replacement');
assert.equal(normal.secret.value, 'replacement-password');

for (const values of [{account:'existing-account'}, {password:'existing-password'}]) {
  const current = fixture(values);
  assert.equal(current.fill(), 'occupied');
  assert.equal(current.account.value, values.account || '');
  assert.equal(current.secret.value, values.password || '');
  assert.equal(current.events.length, 0);
}

const sameAccount = fixture({account:'synthetic-student'});
assert.equal(sameAccount.fill(), 'filled');
assert.equal(sameAccount.account.value, 'synthetic-student');
assert.equal(sameAccount.secret.value, 'synthetic-password');
const sameAccountWithPassword = fixture({account:'synthetic-student', password:'already-typed'});
assert.equal(sameAccountWithPassword.fill(), 'occupied');
assert.equal(sameAccountWithPassword.secret.value, 'already-typed');

for (const suffix of ['', '?service=synthetic', ';jsessionid=synthetic-Abc_123!4?service=synthetic']) {
  const current = fixture({url:page + suffix, action:page + suffix});
  assert.equal(current.fill(), 'filled');
}
assert.equal(fixture({url:page.replace('ujs.edu.cn/', 'ujs.edu.cn:443/')}).fill(), 'filled');

const badAddresses = [
  page.replace('https:', 'http:'),
  page.replace('webvpn.ujs.edu.cn', 'webvpn.ujs.edu.cn.example.com'),
  page.replace('webvpn.ujs.edu.cn', 'sso.ujs.edu.cn'),
  page.replace('https://', 'https://user@'),
  page.replace('ujs.edu.cn/', 'ujs.edu.cn:8443/'),
  'https://webvpn.ujs.edu.cn/login?cas_login=true',
  'https://webvpn.ujs.edu.cn/cas/login',
  page + '/', page + '.html', page + ';jsessionid=', page + ';jsessionid=abc/other',
  page + ';other=abc', page + '%3Bjsessionid=abc'
];
for (const bad of badAddresses) {
  for (const options of [{url:bad}, {action:bad}]) {
    const current = fixture(options);
    assert.equal(current.fill(), 'unavailable', JSON.stringify(options));
    assert.equal(current.account.value, '');
    assert.equal(current.secret.value, '');
    assert.equal(current.events.length, 0);
  }
}
assert.equal(fixture({iframe:true}).fill(), 'unavailable');

const mutations = [
  f => { f.form.method = 'get'; },
  f => { f.form.tagName = 'DIV'; },
  f => { f.form.action = ''; },
  f => { f.account.form = {}; },
  f => { f.secret.form = {}; },
  f => { f.account.type = 'hidden'; },
  f => { f.secret.type = 'text'; },
  f => { f.account.disabled = true; },
  f => { f.secret.readOnly = true; },
  f => { f.form.querySelector = () => null; },
  f => { f.sandbox.document.getElementById = () => null; }
];
for (const mutate of mutations) {
  const current = fixture();
  mutate(current);
  assert.equal(current.fill(), 'unavailable');
  assert.equal(current.account.value, '');
  assert.equal(current.secret.value, '');
  assert.equal(current.events.length, 0);
}
assert.equal(fixture().fill('', 'secret'), 'unavailable');
assert.equal(fixture().fill('user', ''), 'unavailable');
for (const [username, password] of [['user\nname', 'secret'], ['user', 'secret\r'], ['   ', 'secret'],
    ['u'.repeat(257), 'secret'], ['user', 'p'.repeat(1025)]]) {
  assert.equal(fixture().fill(username, password), 'unavailable');
}
console.log('PASS: ' + checks + ' synthetic login-fill checks (exact CAS page/form, password preservation, no overwrites, no submit/CAPTCHA access).');
