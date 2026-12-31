// Exercise the same handlers as the module manager, without a real Root bridge.
'use strict';
const fs = require('node:fs');
const vm = require('node:vm');
const assert = require('node:assert/strict');
const base = __dirname + '/webroot/';
const html = fs.readFileSync(base+'index.html', 'utf8');
const source = fs.readFileSync(base+'control.js', 'utf8');
const token = '314.44faf765-4e67-4549-9e1a-507571bfc032';
const running = 'active tproxy running ' + token;
const tick = () => new Promise(resolve => setImmediate(resolve));

function manager(initial, unsupported=false) {
  const fields = {}, calls = [];
  for (const [,id] of html.matchAll(/ id="([A-Za-z]+)"/g)) {
    fields[id] = {dataset:{}, setAttribute(name, value){this[name]=value;},
      click(){ if (!this.disabled) this.onclick(); }};
  }
  const model = {current:initial, calls, fields};
  const bridge = {exec(command, _, key){
    calls.push(command);
    let code=0, result='';
    if (command.includes('guard.sh audit ')) {
      result=model.audit||'empty 0 0 0 0 0 0 0 none';
      if (model.restart) model.current=running;
    }
    else if (command.includes('guard.sh clean ')) { result='cleaned'; if (!model.stuck) model.audit=null; }
    else if (command.endsWith(' force-stop CONFIRM')) { result=model.forceResult||'closed'; model.current=model.afterForce||'idle'; }
    else if (command.endsWith(' live')) {
      if (model.block) { model.release = text => window[key](0,text,''); return; }
      result = model.current;
    }
    else if (command.endsWith(' stop '+token)) {
      if (model.current === running) { result = 'closed'; model.current='idle'; }
      else { code=3; result='changed'; }
    } else if (command.startsWith('/system/bin/am start-foreground-service --user 0 ')) model.current=running;
    else if (!command.startsWith('/system/bin/am start --user 0 ')) throw new Error('Unexpected command');
    window[key](code, result+'\n', '');
  }};
  fields.confirm.hidden=true;
  const document={getElementById:id=>fields[id], addEventListener(_,fn){model.hide=hidden=>{document.hidden=hidden;fn();};}};
  const setInterval=(fn,ms)=>{model.poll=fn; model.interval=ms; return 1;};
  const clearInterval=()=>{model.interval=null;};
  const window=unsupported ? {} : {ksu:bridge};
  vm.runInNewContext(source,{window,document,setTimeout,clearTimeout,setInterval,clearInterval});
  return model;
}

(async () => {
  const a = manager(running);
  await tick();
  const ui=a.fields;
  assert.equal(ui.mode.textContent,'TPROXY');
  assert.equal(ui.toggle['aria-checked'],'true');
  ui.toggle.click(); ui.cancel.click();
  assert.equal(a.calls.length,1);
  ui.toggle.click(); ui.accept.click(); ui.accept.click();
  await tick();
  assert.equal(a.calls.filter(x=>x.includes(' stop ')).length,1);
  assert.equal(ui.toggle['aria-checked'],'false');
  assert.match(ui.hint.textContent,/正常退出/);
  ui.toggle.click(); ui.accept.click();
  await new Promise(resolve=>setTimeout(resolve,1050));
  assert.equal(ui.toggle['aria-checked'],'true');
  ui.toggle.click(); a.current=running.replace('314.','315.'); ui.accept.click();
  await tick();
  assert.match(ui.hint.textContent,/未确认/);
  const denied=manager('unverified'); await tick();
  Object.assign(denied,{forceResult:'status_denied',afterForce:'unverified'});
  denied.fields.force.click(); denied.fields.accept.click(); await tick();
  await denied.poll();
  assert.match(denied.fields.hint.textContent,/状态回包校验失败/);
  const emergency=manager('unverified'); await tick();
  assert.equal(emergency.fields.force.hidden,false); emergency.fields.force.click(); emergency.fields.accept.click(); await tick();
  assert.ok(emergency.calls.some(x=>x.endsWith(' force-stop CONFIRM'))); assert.equal(emergency.fields.force.hidden,true);
  for (const [forceResult,afterForce,message] of [['closed',running,/未完成/],['no_match','idle',/未执行/]]) {
    const retry=manager(running); await tick();
    Object.assign(retry,{forceResult,afterForce});
    retry.fields.force.click(); retry.fields.accept.click(); await tick();
    assert.equal(retry.fields.force.hidden,false);
    assert.match(retry.fields.hint.textContent,message);
  }
  for (const [value,noApi] of [['unverified'],['unknown'],[running+' extra'],['idle',true]]) {
    const b=manager(value,noApi);
    await tick();
    assert.equal(b.fields.toggle.disabled,true);
    assert.equal(b.fields.panel.dataset.state,'error');
    assert.ok(b.calls.length<=1);
  }
  const leftover='residue 0 0 0 2 1 1 1 '+'a'.repeat(64);
  for (const [emergency,audit,stuck,restart,expectClean,message] of [
    [false,leftover,false,false,0,/清理残留/],
    [false,null,false,true,0,/复查时/],
    [true,leftover,false,false,1,/已断开/],
    [true,leftover,true,false,1,/清理残留/],
    [true,'empty 0 1 0 0 0 0 0 none',false,false,0,/未确认清除/],
    [true,'unknown 0 2 0 0 0 0 0 none',false,false,0,/未确认清除/],
    [true,'incomplete',false,false,0,/未确认清除/],
  ]) {
    const b=manager(running); await tick();
    Object.assign(b,{audit,stuck,restart});
    b.fields[emergency?'force':'toggle'].click(); b.fields.accept.click(); await tick();
    assert.equal(b.calls.filter(x=>x.includes('guard.sh clean ')).length,expectClean);
    assert.match(b.fields.hint.textContent,message);
    if (stuck) assert.equal(b.fields.repair.disabled,false);
  }
  const check=manager('idle');
  await tick();
  check.audit='residue 0 0 0 2 1 1 1 ' + 'd'.repeat(64);
  check.fields.check.click(); await tick();
  assert.equal(check.fields.repair.disabled,false);
  check.fields.repair.click(); check.fields.cancel.click();
  assert.equal(check.calls.filter(x=>x.includes('guard.sh clean')).length,0);
  check.fields.repair.click(); check.fields.accept.click(); await tick();
  assert.equal(check.fields.repair.disabled,true);
  assert.equal(check.calls.filter(x=>x.includes('guard.sh clean')).length,1);
  check.audit='residue 0 0 0 2 1 1 1 ;unexpected';
  check.fields.check.click(); await tick();
  assert.equal(check.fields.repair.disabled,true);
  const standby=manager(running.replace('running','stopped'));
  await tick();
  assert.equal(standby.fields.phase.textContent,'定时待机');
  assert.equal(standby.fields.toggle.disabled,false);
  const stats = manager(running+'\nmeter tproxy 65 ok 1536 4096 1048576 2097152 3 2 4194304');
  await tick();
  const s = stats.fields;
  assert.equal(stats.interval,1000);
  assert.equal(s.traffic.hidden,false);
  assert.equal(s.total.textContent,'3.00 MiB');
  assert.equal(s.elapsed.textContent,'00:01:05');
  assert.equal(s.upload.textContent,'1.50 KiB/s');
  assert.equal(s.download.textContent,'4.00 KiB/s');
  assert.match(s.resource.textContent,/入站 3.*出站 2.*4.00 MiB/);
  stats.current=running+'\nmeter tproxy 3601 pending';
  await stats.poll();
  assert.equal(s.elapsed.textContent,'01:00:01');
  assert.equal(s.total.textContent,'—');
  assert.equal(s.resource.textContent,'');
  stats.current=running+'\nmeter tproxy 3602 off 1 2 3 4 5 6 7';
  await stats.poll();
  assert.equal(s.total.textContent,'—');
  assert.match(s.info.textContent,/未提供/);
  stats.current=running;
  await stats.poll();
  assert.match(s.info.textContent,/未连接/);
  assert.equal(s.toggle.disabled,false);
  stats.block=true;
  const delayed=stats.poll();
  const before=stats.calls.length;
  await stats.poll();
  assert.equal(stats.calls.length,before);
  s.toggle.click();
  stats.release('idle'); await delayed;
  assert.equal(s.confirm.hidden,false);
  assert.equal(s.mode.textContent,'TPROXY');
  await stats.poll();
  assert.equal(stats.calls.length,before);
  s.cancel.click();
  stats.block=false;
  stats.current='idle';
  await stats.poll();
  assert.equal(s.traffic.hidden,true);
  assert.equal(s.toggle['aria-checked'],'false');
  stats.hide(true);
  assert.equal(stats.interval,null);
  const prev=stats.calls.length;
  await stats.poll();
  assert.equal(stats.calls.length,prev);
  stats.hide(false); await tick();
  assert.equal(stats.interval,1000);
  for (const mode of ['vpn','proxy']) {
    stats.current='idle\nmeter '+mode+' 10 ok 10 20 100 200 1 2 1024';
    await stats.poll();
    assert.equal(s.phase.textContent,'运行中');
    assert.equal(s.total.textContent,'300 B');
    assert.equal(s.toggle.disabled,true);
    stats.audit='residue 0 0 0 2 1 1 1 '+'e'.repeat(64);
    s.check.click(); await tick();
    assert.equal(s.repair.disabled,true);
  }
  for (const bad of ['idle\nmeter tun 3 pending', running+'\nmeter vpn 1 pending',
        running+'\nmeter tproxy 1 ok -1 0 0 0 0 0 0',running+'\nmeter tproxy 1 pending\nextra']) {
    stats.current=bad;
    await stats.poll();
    assert.equal(s.toggle.disabled,true);
    assert.equal(s.traffic.hidden,true);
    assert.equal(s.panel.dataset.state,'error');
  }
  check.audit='residue 0 0 0 2 1 1 1 '+'f'.repeat(64);
  check.fields.check.click(); await tick();
  await check.poll();
  assert.equal(check.fields.repair.disabled,false);
  check.current=running;
  await check.poll();
  assert.equal(check.fields.repair.disabled,true);
  console.log('WebUI live: rates, totals, timing, VPN/proxy, background, races, stale data, audit locks passed');
  console.log('WebUI passed: status, cancel, repeated tap, stop, start, replaced session, locked states, standby');
})().catch(e=>{ console.error(e); process.exitCode=1; });
