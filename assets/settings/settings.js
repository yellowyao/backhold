'use strict';

const fields = [
  ['holdMs', '停顿时间', 'ms', '滑入后停多久显示目标应用。'],
  ['activateDp', '首次切换距离', 'dp', '从起手边缘向内滑多远开始判定。'],
  ['retreatDp', '反滑取消距离', 'dp', '图标出现后，向原边缘滑回多远取消。'],
  ['lowerPercent', '触发区起点', '%', '从屏幕顶部算起，起点以下允许触发。'],
  ['edgeDp', '边缘宽度', 'dp', '左右两侧的起手宽度，受系统手势区域限制。'],
  ['bottomDp', '底部避让', 'dp', '从底部留出空间给系统导航手势。'],
  ['driftDp', '纵向偏移容差', 'dp', '相对最近一次横滑判定，超过两倍时取消。'],
  ['returnSlop', '短滑回切距离', '倍', '系统触摸容差的倍数，越小越容易回切。']
];
const byId = id => document.getElementById(id);
const controls = new Map();
let state, saved;
let connected = false;

function message(text, error = false) {
  const status = byId('status');
  if (status.textContent !== text) status.textContent = text;
  status.classList.toggle('error', error);
}

function values() {
  const data = {haptic: byId('haptic').checked};
  for (const [key, control] of controls) data[key] = control.number.valueAsNumber;
  return data;
}

function sync() {
  let invalid;
  for (const control of controls.values()) {
    const {number, range} = control;
    const valid = number.validity.valid;
    number.setAttribute('aria-invalid', String(!valid));
    if (!valid && !invalid) invalid = control;
    if (valid) range.value = number.value;
    const percent = (range.valueAsNumber - Number(range.min)) / (Number(range.max) - Number(range.min)) * 100;
    range.style.setProperty('--progress', percent + '%');
    range.setAttribute('aria-valuetext', range.value + ' ' + control.unit);
  }
  const data = values();
  const dirty = Object.keys(data).some(key => data[key] !== saved[key]);
  byId('apply').disabled = !connected || Boolean(invalid) || !dirty;
  if (!connected) message('等待 LSPosed 设置服务连接…');
  else if (invalid) {
    const {title, number, unit} = invalid;
    message(`${title}请填 ${number.min}–${number.max} ${unit}，步长 ${number.step}。`, true);
  } else message(dirty ? '有未保存的更改' : '当前设置已保存');
}

function fill(data) {
  for (const [key, {number}] of controls) number.value = data[key];
  byId('haptic').checked = data.haptic;
  sync();
}

function addField(group, [key, title, unit, hint]) {
  const field = document.createElement('div');
  field.className = 'field';
  // 标签、说明和单位来自 APK 内的固定文案；数值范围由同一份原生参数定义提供。
  field.innerHTML = `<div class="row"><label for="${key}">${title}</label>
    <label class="value"><input type="number" inputmode="numeric" required aria-label="${title}数值（${unit}）"><span>${unit}</span></label></div>
    <p class="hint" id="${key}-hint">${hint}</p><input type="range" id="${key}">`;
  const number = field.querySelector('input[type=number]');
  const range = field.querySelector('input[type=range]');
  const limits = state.limits[key];
  for (const input of [number, range]) {
    Object.assign(input, limits);
    input.setAttribute('aria-describedby', key + '-hint');
  }
  controls.set(key, {number, range, unit, title});
  range.addEventListener('input', () => { number.value = range.value; sync(); });
  number.addEventListener('input', sync);
  group.appendChild(field);
}

function refreshSettings() {
  try {
    const next = JSON.parse(BackHold.load());
    connected = Boolean(next);
    if (!connected) {
      byId('apply').disabled = true;
      message('等待 LSPosed 设置服务连接…');
      return;
    }
    const draft = saved && values();
    const dirty = draft && Object.keys(draft).some(key => draft[key] !== saved[key]);
    state = next;
    saved = next.saved;
    if (!controls.size) fields.forEach((field, index) => addField(byId(index < 3 ? 'common' : 'advanced'), field));
    byId('haptic').disabled = false;
    byId('reset').disabled = false;
    if (dirty) sync(); else fill(saved);
  } catch (error) {
    connected = false;
    byId('apply').disabled = true;
    message('无法读取设置，请重新打开页面。', true);
  }
}

byId('back').addEventListener('click', () => BackHold.close());
byId('haptic').addEventListener('change', sync);
byId('reset').addEventListener('click', () => {
  fill(state.defaults);
  if (connected) message(byId('apply').disabled ? '当前已是 1.5 默认值' : '已填入默认值，请保存');
});
byId('apply').addEventListener('click', () => {
  const data = values();
  if (BackHold.save(JSON.stringify(data))) {
    saved = data;
    sync();
    message('已保存，下次起手生效');
  } else message('保存失败，请重试。', true);
});
refreshSettings();
