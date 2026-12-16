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
    if (command.includes('guard.sh audit ')) result=model.audit||'empty 0 0 0 0 0 0 0 none';
    else if (command.includes('guard.sh clean ')) { result='cleaned'; model.audit=null; }
    else if (command.endsWith(' status')) result = model.current;
    else if (command.endsWith(' stop '+token)) {
      if (model.current === running) { result = 'closed'; model.current='idle'; }
      else { code=3; result='changed'; }
    } else if (command.startsWith('/system/bin/am start-foreground-service --user 0 ')) model.current=running;
    else if (!command.startsWith('/system/bin/am start --user 0 ')) throw new Error('Unexpected command');
    window[key](code, result+'\n', '');
  }};
  const document={getElementById:id=>fields[id], addEventListener(){}};
  const window=unsupported ? {} : {ksu:bridge};
  vm.runInNewContext(source,{window,document,setTimeout,clearTimeout});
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
  for (const [value,noApi] of [['unverified'],['unknown'],[running+' extra'],['idle',true]]) {
    const b=manager(value,noApi);
    await tick();
    assert.equal(b.fields.toggle.disabled,true);
    assert.equal(b.fields.panel.dataset.state,'error');
    assert.ok(b.calls.length<=1);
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
  console.log('WebUI passed: status, cancel, repeated tap, stop, start, replaced session, locked states, standby');
})().catch(e=>{ console.error(e); process.exitCode=1; });
