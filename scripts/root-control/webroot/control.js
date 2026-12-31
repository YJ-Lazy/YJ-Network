// SPDX-License-Identifier: GPL-3.0
'use strict';
const el = id => document.getElementById(id);
const ctl = '/data/adb/modules/a_yj_network/yjctl';
const start = '/system/bin/am start-foreground-service --user 0 -n com.yjlazy.singbox/io.nekohasekai.sfa.bg.RootDaemonService';
const settings = '/system/bin/am start --user 0 -n com.yjlazy.singbox/io.nekohasekai.sfa.compose.MainActivity -a com.yjlazy.singbox.action.SERVICE_SETTINGS';
const guard = '/system/bin/sh /data/adb/modules/a_yj_network/yj-route-guard.sh ';
let receipt = '', repairing = false, report = '';
const phases = {validating:'检查配置', acquiring:'准备中', starting:'启动中', 'applying-rules':'应用规则中',
  running:'运行中', paused:'已暂停', stopped:'定时待机', stopping:'关闭中', failed:'后端异常'};
const modes = {vpn:'VPN', proxy:'代理', tproxy:'TPROXY', tun:'TUN', tun2socks:'TUN2SOCKS', bpf2socks:'BPF2SOCKS', ebpf:'eBPF'};
const active = /^active (tun|tproxy|tun2socks|bpf2socks|ebpf) (validating|acquiring|starting|applying-rules|running|stopping|stopped|failed|paused) ([1-9][0-9]{0,9}\.[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12})$/;
let sequence = 0, busy = false, session = null, forceAvailable = true;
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
  el('toggle').hidden = !!(session && session.local);
  el('toggle').setAttribute('aria-checked', String(!!session && !!session.token));
  el('force').hidden = !forceAvailable;
}
function lock(value) {
  busy = value;
  el('toggle').disabled = value || !session || session.local || session.phase === 'stopping';
  el('refresh').disabled = el('settings').disabled = el('check').disabled = value;
  el('repair').disabled = value || !receipt || !session || !!session.local || !!session.token;
  el('copy').disabled = value || !report;
  el('force').disabled = value;
}
function clearAudit() {
  receipt = report = '';
  el('summary').textContent = '点击检查以读取最新规则。';
  el('notice').textContent = '';
}

function bytes(value) {
  const units = ['B','KiB','MiB','GiB','TiB','PiB','EiB'];
  let i = 0;
  while (value >= 1024 && i < units.length-1) { value /= 1024; ++i; }
  return value.toFixed(i === 0 || value >= 100 ? 0 : value >= 10 ? 1 : 2) + ' ' + units[i];
}
function duration(seconds) {
  return [Math.floor(seconds/3600), Math.floor(seconds/60)%60, seconds%60]
    .map(n => String(n).padStart(2,'0')).join(':');
}

function parseMeter(line, root) {
  if (line === undefined) return null;
  const fields = line.split(' ');
  const [tag,mode,elapsed,state,...values] = fields;
  if (tag !== 'meter' || !/^[0-9]{1,10}$/.test(elapsed) ||
      (root ? root[1] !== mode || root[2] !== 'running' : !['vpn','proxy'].includes(mode)) ||
      !(state === 'pending' && !values.length ||
        ['ok','off'].includes(state) && values.length === 7 && values.every(v => /^[0-9]{1,19}$/.test(v)))) {
    throw new Error('invalid statistics');
  }
  return {mode, seconds:Number(elapsed), state, values:values.map(Number)};
}
function renderMeter(meter) {
  const on = meter && meter.state === 'ok';
  const [up,down,sent,received,inbound,outbound,memory] = meter ? meter.values : [];
  el('traffic').hidden = !meter && !(session && session.phase === 'running');
  el('elapsed').textContent = meter ? duration(meter.seconds) : '—';
  el('total').textContent = on ? bytes(sent+received) : '—';
  el('upload').textContent = on ? bytes(up)+'/s' : '—';
  el('download').textContent = on ? bytes(down)+'/s' : '—';
  el('sent').textContent = on ? '已上传 '+bytes(sent) : '已上传 —';
  el('received').textContent = on ? '已下载 '+bytes(received) : '已下载 —';
  el('resource').textContent = memory === undefined ? '' :
    '入站 '+inbound+'  ·  出站 '+outbound+'  ·  内存 '+bytes(memory);
  el('info').textContent = !meter ? '暂未连接统计，请确认新版 APP 正在管理本次服务。' :
    on ? '仅统计本次 sing-box 核心处理的流量。' :
    meter.state === 'off' ? '当前核心未提供流量统计。' : '正在等待核心数据…';
}

let revision = 0;
function failure() {
  session = null;
  clearAudit();
  renderMeter(null);
  show('error','状态未确认','—', window.ksu && window.ksu.exec ?
    '请刷新后再检查。如果后端无响应且网络仍异常，请重启设备。' :
    '当前管理器不支持此控制面板。请在 APP 的服务设置中检查 Root 会话。');
}
async function inspect(message = '', automatic = false, preserveAudit = false) {
  const ticket = ++revision;
  const stale = () => ticket !== revision ||
    (automatic && (document.hidden || busy || !el('confirm').hidden));
  let result;
  try { result = await run(ctl + ' live'); }
  catch (error) { if (stale()) return; throw error; }
  if (stale()) return;
  const lines = result.text.split('\n');
  if (lines.length > 2) throw new Error('invalid status');
  const match = result.ok && active.exec(lines[0]);
  if (!match && !(result.ok && lines[0] === 'idle')) {
    if (result.text !== 'unverified') throw new Error('unknown');
    session = null;
    forceAvailable = true;
    if (automatic && el('phase').textContent === '无法确认归属') return;
    clearAudit();
    renderMeter(null);
    show('error','无法确认归属','—','控制接口无法确认归属。可使用紧急停止清理所有已识别的 AsteriskBOX 守护进程。');
    return;
  }
  const meter = parseMeter(lines[1], match);
  const next = match ? {mode:match[1], phase:match[2], token:match[3]} :
    meter ? {mode:meter.mode, phase:'running', local:true, token:null} : {token:null};
  const same = session && next.token === session.token && next.mode === session.mode && next.phase === session.phase;
  session = next;
  forceAvailable = true;
  if (preserveAudit && same) return;
  if (!automatic || !same) {
    clearAudit();
    if (match) {
      show('active', phases[session.phase], modes[session.mode], message || '已核实为 YJ-Network 会话，关闭时会一并退出定时待机。');
    } else if (next.local) {
      show('active','运行中',modes[next.mode],'当前模式仅显示统计。请在 APP 内管理此服务。');
    } else {
      show('idle','未检测到会话','未运行',message || '开启时使用 APP 中已保存的 Root 模式和所选配置。');
    }
  } else el('time').textContent = new Date().toTimeString().slice(0,8);
  renderMeter(meter);
}
async function perform(action) {
  if (busy) return;
  ++revision;
  el('confirm').hidden = true;
  lock(true);
  try { await action(); }
  catch (_) { failure(); }
  finally { lock(false); }
}
el('force').onclick = () => {
  if (busy || !forceAvailable) return;
  ++revision; repairing = 'force';
  el('question').textContent = '停止所有 AsteriskBOX 及残留的 YJ 核心？';
  el('detail').textContent = '会中断所有已识别的 AsteriskBOX 实例和残留的 YJ 核心。若更新后无法识别守护进程文件，将核验 Root 控制接口和进程身份，请求守护进程自行退出。仅清理与本次开机记录匹配的网络规则。';
  el('accept').textContent = '强制停止'; el('confirm').hidden = false; el('toggle').disabled = true;
};
el('toggle').onclick = () => {
  if (!session || session.local || busy) return;
  ++revision;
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
  if (el('confirm').hidden || ((!session || session.local) && repairing !== 'force')) return;
  if (repairing === 'force') {
    repairing = false;
    perform(async () => {
      el('hint').textContent = '正在停止守护进程并检查 YJ 核心残留…';
      const result = await run(ctl + ' force-stop CONFIRM', 60000);
      await inspect();
      await verifyDisconnect(result, true);
      const reasons = new Map([
        ['peer_denied','无法验证控制接口的 Root 身份'],
        ['status_denied','守护进程状态回包校验失败'],
        ['peer_changed','进程已变化或无法读取启动时间'],
        ['shutdown_failed','守护进程未确认退出请求'],
        ['still_running','已收到退出回包，但进程仍在运行'],
        ['channel_failed','无法连接控制接口'],
        ['no_match','未找到可核验的目标进程'],
        ['unknown','进程或控制接口未通过退出复查'],
      ]);
      if (reasons.has(result.text) && !idleSession()) {
        el('hint').textContent = '强制停止未完成。' + reasons.get(result.text) + '。';
      }
    });
    return;
  }
  if (repairing) {
    repairing = false;
    const saved = receipt;
    if (!/^[a-f0-9]{64}$/.test(saved) || session.token) return;
    perform(async () => {
      const result = await run(guard + 'clean ' + ctl + ' ' + saved, 45000);
      await inspect();
      const state = await audit();
      await inspect('', false, true);
      el('notice').textContent = result.ok && result.text === 'cleaned' && idleSession() && state === 'empty' ?
        '已清理匹配的规则并完成复查。' : '清理未完成，状态变化或无法确认归属。请查看最新检查结果。';
    });
    return;
  }
  const token = session.token;
  perform(async () => {
    if (token) {
      el('hint').textContent = '正在等待守护进程清理网络规则…';
      const result = await run(ctl + ' stop ' + token, 48000);
      await inspect();
      await verifyDisconnect(result, false);
    } else {
      await inspect();
      if (!session || session.local || session.token) return;
      el('hint').textContent = '正在向 APP 请求启动…';
      const result = await run(start);
      if (result.ok) for (let i=0; i<8; i++) {
        await wait(1000);
        await inspect();
        if (!session || session.local || session.token) return;
      }
      el('hint').textContent = '尚未确认启动。请稍后刷新，或打开 APP 检查 Root 授权、模式和配置。';
    }
  });
};
function idleSession() {
  return session && !session.local && !session.token;
}
async function verifyDisconnect(result, emergency) {
  const closed = result.ok && result.text === 'closed';
  const incomplete = emergency ? '强制停止未完成。' : '未确认正常停止。';
  forceAvailable = true;
  el('force').hidden = false;
  if (!idleSession()) {
    el('hint').textContent = incomplete + '仍有活动会话或无法核实状态，请刷新检查。';
    return;
  }
  el('hint').textContent = '正在核验核心进程和网络规则…';
  let state = await audit();
  if (emergency && closed && state === 'residue' && receipt) {
    const saved = receipt;
    receipt = '';
    await run(guard + 'clean ' + ctl + ' ' + saved, 45000);
    state = await audit();
  }
  // An audit may take seconds. Check for a restarted service before reporting success.
  await inspect('', false, true);
  if (!idleSession()) {
    el('hint').textContent = incomplete + '复查时会话已恢复或状态未知。';
  } else if (state === 'residue') {
    el('hint').textContent = incomplete + '仍有匹配的网络规则，请使用下方「清理残留」。';
  } else if (state !== 'empty') {
    el('hint').textContent = incomplete + '核心、辅助进程或网络规则未确认清除，请查看诊断。';
  } else if (!closed) {
    el('hint').textContent = result.text === 'no_match' ?
      '未找到可核验的进程，未执行强停。当前未检测到接管规则。' : incomplete + '当前未检测到接管规则。';
  } else {
    forceAvailable = false;
    el('force').hidden = true;
    el('hint').textContent = (emergency ? '强制停止完成。' : '守护进程正常退出。') + '已断开，未检测到活动核心或匹配规则。';
  }
}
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
  if (state === 'residue' && key !== 'none' && session && !session.local && !session.token) receipt = key;
  if (state === 'empty' && [dev,core,tun,tp,dns,v4,v6].some(n => n !== '0')) return 'unknown';
  return state;
}
el('check').onclick = () => perform(async () => { await inspect(); if (session) await audit(); });
el('copy').onclick = async () => {
  try { await navigator.clipboard.writeText(report); el('notice').textContent = '已复制诊断摘要。'; }
  catch (_) { el('notice').textContent = '请长按上方摘要手动复制。'; }
};
el('repair').onclick = () => {
  if (!receipt || busy || !session || session.local || session.token) return;
  ++revision;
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
// Do not overlap slow bridge calls, change the subject of a confirmation,
// or overwrite an audit receipt with an ordinary traffic refresh.
let polling = false, timer = null;
async function poll() {
  if (polling || busy || document.hidden || !el('confirm').hidden) return;
  polling = true;
  const expected = revision + 1;
  try { await inspect('', true); }
  catch (_) { if (revision === expected) failure(); }
  finally {
    polling = false;
    if (!busy && el('confirm').hidden) lock(false);
  }
}
function visibility() {
  if (timer !== null) clearInterval(timer);
  timer = null;
  if (document.hidden) return;
  if (!busy && el('confirm').hidden) el('refresh').click();
  if (window.ksu && window.ksu.exec) timer = setInterval(poll, 1000);
}
document.addEventListener('visibilitychange', visibility);
visibility();
