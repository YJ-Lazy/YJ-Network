// SPDX-License-Identifier: GPL-3.0
'use strict';
const el = id => document.getElementById(id);
const ctl = '/data/adb/modules/zygisk-next-yj-network-enhance/yjctl';
const start = '/system/bin/am start-foreground-service --user 0 -n com.yjlazy.singbox/io.nekohasekai.sfa.bg.RootDaemonService';
const settings = '/system/bin/am start --user 0 -n com.yjlazy.singbox/io.nekohasekai.sfa.compose.MainActivity -a com.yjlazy.singbox.action.SERVICE_SETTINGS';
const guard = '/system/bin/sh /data/adb/modules/zygisk-next-yj-network-enhance/yj-route-guard.sh ';
let receipt = '', repairing = false, report = '';
const phases = {validating:'检查配置', acquiring:'准备中', starting:'启动中', 'applying-rules':'应用规则中',
  running:'运行中', paused:'已暂停', stopped:'定时待机', stopping:'关闭中', failed:'后端异常'};
const modes = {tproxy:'TPROXY', tun:'TUN', tun2socks:'TUN2SOCKS', bpf2socks:'BPF2SOCKS', ebpf:'eBPF'};
const active = /^active (tun|tproxy|tun2socks|bpf2socks|ebpf) (validating|acquiring|starting|applying-rules|running|stopping|stopped|failed|paused) ([1-9][0-9]{0,9}\.[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12})$/;
let sequence = 0, busy = false, session = null;
const wait = ms => new Promise(resolve => setTimeout(resolve, ms));

function run(command, timeout = 12000) {
  return new Promise((resolve, reject) => {
    const key = 'yjRun' + (++sequence);
    const clear = () => { clearTimeout(timer); delete window[key]; };
    const timer = setTimeout(() => { clear(); reject(new Error('timeout')); }, timeout);
    window[key] = (code, stdout) => {
      clear();
      resolve({ok:Number(code) === 0, text:String(stdout || '').trim()});
    };
    try { window.ksu.exec(command, '{}', key); }
    catch (e) { clear(); reject(e); }
  });
}
function show(state, title, mode, hint) {
  el('panel').dataset.state = state;
  el('phase').textContent = title;
  el('mode').textContent = mode;
  el('hint').textContent = hint;
  el('time').textContent = new Date().toTimeString().slice(0,8);
  el('toggle').setAttribute('aria-checked', String(!!session && !!session.token));
}
function lock(value) {
  busy = value;
  el('toggle').disabled = value || !session || session.phase === 'stopping';
  el('refresh').disabled = el('settings').disabled = el('check').disabled = value;
  el('repair').disabled = value || !receipt || !session || !!session.token;
  el('copy').disabled = value || !report;
}
async function inspect(message = '') {
  session = null;
  receipt = report = '';
  el('summary').textContent = '点击检查以读取最新规则。';
  el('notice').textContent = '';
  const result = await run(ctl + ' status');
  const match = result.ok && active.exec(result.text);
  if (match) {
    session = {mode:match[1], phase:match[2], token:match[3]};
    show('active', phases[session.phase], modes[session.mode], message || '已核实为 YJ-Network 会话，关闭时会一并退出定时待机。');
  } else if (result.ok && result.text === 'idle') {
    session = {token:null};
    show('idle','未检测到会话','未运行',message || '开启时使用 APP 中已保存的 Root 模式和所选配置。');
  } else if (result.text === 'unverified') {
    show('error','无法确认归属','—','可能由其他应用管理。为避免误停，开关已锁定。');
  } else throw new Error('unknown');
}
async function perform(action) {
  if (busy) return;
  el('confirm').hidden = true;
  lock(true);
  try { await action(); }
  catch (_) {
    session = null;
    show('error','状态未确认','—', window.ksu && window.ksu.exec ?
      '请刷新后再检查。如果后端无响应且网络仍异常，请重启设备。' :
      '当前管理器不支持此控制面板。请在 APP 的服务设置中检查 Root 会话。');
  } finally { lock(false); }
}
el('toggle').onclick = () => {
  if (!session || busy) return;
  repairing = false;
  const closing = !!session.token;
  el('question').textContent = closing ? '关闭 ' + modes[session.mode] + ' 会话？' : '开启 Root 服务？';
  el('detail').textContent = closing ? '连接将中断。本次会话将退出，保留配置和开机设置。' :
    '使用主用户的 YJ-Network 启动。请先在 APP 中选择 Root 模式并授权。';
  el('accept').textContent = closing ? '关闭服务' : '开启服务';
  el('confirm').hidden = false;
  el('toggle').disabled = true;
};
el('cancel').onclick = () => { el('confirm').hidden = true; lock(false); };
el('accept').onclick = () => {
  if (el('confirm').hidden || !session) return;
  if (repairing) {
    repairing = false;
    const saved = receipt;
    if (!/^[a-f0-9]{64}$/.test(saved) || session.token) return;
    perform(async () => {
      const result = await run(guard + 'clean ' + ctl + ' ' + saved, 45000);
      await inspect();
      await audit();
      el('notice').textContent = result.ok && result.text === 'cleaned' ?
        '已清理匹配的规则并完成复查。' : '清理未完成，状态变化或无法确认归属。请查看最新检查结果。';
    });
    return;
  }
  const token = session.token;
  perform(async () => {
    if (token) {
      el('hint').textContent = '正在等待守护进程清理网络规则…';
      const result = await run(ctl + ' stop ' + token, 48000);
      if (!result.ok || result.text !== 'closed') {
        await inspect('未确认原会话已正常关闭。请核对当前状态，网络仍异常时请重启设备。');
      } else {
        await inspect();
        if (session && !session.token) el('hint').textContent = '已确认守护进程正常退出。';
      }
    } else {
      await inspect();
      if (!session || session.token) return;
      el('hint').textContent = '正在向 APP 请求启动…';
      const result = await run(start);
      if (result.ok) for (let i=0; i<8; i++) {
        await wait(1000);
        await inspect();
        if (!session || session.token) return;
      }
      el('hint').textContent = '尚未确认启动。请稍后刷新，或打开 APP 检查 Root 授权、模式和配置。';
    }
  });
};
async function audit() {
  receipt = report = '';
  el('notice').textContent = '';
  el('summary').textContent = '正在读取内核规则…';
  const result = await run(guard + 'audit ' + ctl, 30000);
  const m = result.ok && /^(matched|empty|residue|unknown) ([01]) ([012]) (\d+) (\d+) (\d+) (\d+) (\d+) (none|[a-f0-9]{64})$/.exec(result.text);
  if (!m) { el('summary').textContent = '读取不完整或存在其他会话，清理已锁定。'; return; }
  const [,state,dev,core,tun,tp,dns,v4,v6,key] = m;
  const labels = {matched:'与运行快照一致', empty:'未发现匹配规则', residue:'发现本次开机的已核实残留', unknown:'规则变化或归属不明'};
  report = [labels[state], 'syj0  ' + (dev==='1'?'存在':'未检出') + '  ·  核心  ' + ['未检出','运行中','其他或未知'][core],
    'TUN 链  '+tun+'  ·  TProxy 链  '+tp+'  ·  DNS 特征  '+dns, '策略规则  IPv4  '+v4+'  /  IPv6  '+v6].join('\n');
  el('summary').textContent = report;
  if (state === 'residue' && key !== 'none' && session && !session.token) receipt = key;
}
el('check').onclick = () => perform(async () => { await inspect(); if (session) await audit(); });
el('copy').onclick = async () => {
  try { await navigator.clipboard.writeText(report); el('notice').textContent = '已复制诊断摘要。'; }
  catch (_) { el('notice').textContent = '请长按上方摘要手动复制。'; }
};
el('repair').onclick = () => {
  if (!receipt || busy || !session || session.token) return;
  repairing = true;
  el('question').textContent = '清理已核实的规则？';
  el('detail').textContent = '仅清理与本次开机记录完全匹配的 TUN 或 TProxy 规则。状态改变会中止。';
  el('accept').textContent = '确认清理';
  el('confirm').hidden = false;
  el('toggle').disabled = el('repair').disabled = true;
};
el('settings').onclick = () => perform(async () => {
  const result = await run(settings);
  if (!result.ok) el('hint').textContent = '无法打开服务设置，请确认已安装 YJ-Network。';
});
el('refresh').onclick = () => perform(() => inspect());
document.addEventListener('visibilitychange', () => { if (!document.hidden) el('refresh').click(); });
el('refresh').click();
