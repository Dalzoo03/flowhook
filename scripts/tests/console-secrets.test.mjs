import test from 'node:test';
import assert from 'node:assert/strict';
import vm from 'node:vm';
import {readFileSync} from 'node:fs';

const source=readFileSync(new URL('../../backend/src/main/resources/static/console.js',import.meta.url),'utf8');
function functionSource(name,next) {
  const start=source.indexOf(`function ${name}(`),end=source.indexOf(`function ${next}(`,start);
  assert.ok(start>=0 && end>start);
  return source.slice(start,end);
}

const nextFunction={endpointForm:'keyForm',keyForm:'revokeKey',prepareSigningKeyForm:'activateSigningKeyForm'};
for(const name of ['endpointForm','keyForm','prepareSigningKeyForm']) {
  for(const interruption of ['none','close','logout','other-project','new-modal']) {
    test(`${name}: ${interruption} before issuance response`,async () => {
      let save,resolve,opened=0,rendered=0;
      const context={
        state:{user:{id:1},project:1},modalVersion:1,
        modal:{open:true,close(){this.open=false;}},
        projectPath:() => '/api/projects/1',
        editForm:(_title,_fields,_label,callback) => {save=callback;},
        api:() => new Promise(done => {resolve=done;}),
        openModal:() => {opened++;return {append(){}};},
        el:() => ({}),button:() => ({}),details(){},notify(){},render:async()=>{rendered++;},
      };
      vm.createContext(context);
      if(source.includes('function modalScope(')) vm.runInContext(functionSource('modalScope','editForm'),context);
      vm.runInContext(functionSource(name,nextFunction[name]),context);
      vm.runInContext(name==='prepareSigningKeyForm'?`${name}({id:7})`:`${name}()`,context);
      const pending=save({name:'synthetic'});
      if(interruption==='close') {context.modal.open=false;context.modalVersion++;}
      if(interruption==='logout') {context.modal.open=false;context.state.user=null;}
      if(interruption==='other-project') context.state.project=2;
      if(interruption==='new-modal') context.modalVersion++;
      resolve({signingKey:'synthetic-key',signingKeyId:'synthetic-id',key:'synthetic-key'});
      await pending;
      assert.equal(opened,interruption==='none'?1:0,'A secret must only render in its original live modal/session/project');
      if(interruption==='close'||interruption==='new-modal') assert.equal(rendered,1,'Same user/project must refresh the list');
      if(interruption==='logout'||interruption==='other-project') assert.equal(rendered,0,'Other session/project must not re-render');
    });
  }
}

function activateContext() {
  const calls=[],ctx={
    state:{user:{id:1},project:1},modalVersion:1,closed:0,rendered:0,notified:0,
    modal:{open:true,close(){this.open=false;ctx.closed++;}},
    projectPath:suffix => `/api/projects/1${suffix}`,
    editForm:(_t,_f,_l,callback) => {ctx.save=callback;},
    api:(path,options) => new Promise(done => {calls.push({path,options});ctx.resolve=done;}),
    el:() => ({}),details(){},notify(){ctx.notified++;},render:async()=>{ctx.rendered++;},
  };
  vm.createContext(ctx);
  vm.runInContext(functionSource('modalScope','editForm'),ctx);
  vm.runInContext(functionSource('activateSigningKeyForm','filters'),ctx);
  vm.runInContext(`activateSigningKeyForm({id:7,signingKeyId:'old-key',preparedSigningKeyId:'new-key',url:'https://receiver.test/hook'})`,ctx);
  return {ctx,calls};
}

test('activateSigningKeyForm: unchecked receiverReady blocks the request',async () => {
  const {ctx,calls}=activateContext();
  await assert.rejects(ctx.save({}));
  assert.equal(calls.length,0);
});

test('activateSigningKeyForm: sends exact path, method and payload',async () => {
  const {ctx,calls}=activateContext();
  const pending=ctx.save({receiverReady:'on'});
  ctx.resolve({});
  await pending;
  assert.equal(calls.length,1);
  assert.equal(calls[0].path,'/api/projects/1/endpoints/7/signing-keys/activate');
  assert.equal(calls[0].options.method,'POST');
  assert.deepEqual({...calls[0].options.body},{signingKeyId:'new-key',expectedCurrentKeyId:'old-key',expectedUrl:'https://receiver.test/hook',receiverReady:true});
  assert.equal(ctx.closed,1);assert.equal(ctx.rendered,1);assert.equal(ctx.notified,1);
});

test('activateSigningKeyForm: late response after new modal does not close it',async () => {
  const {ctx}=activateContext();
  const pending=ctx.save({receiverReady:'on'});
  ctx.modalVersion++;
  ctx.resolve({});
  await pending;
  assert.equal(ctx.closed,0);assert.equal(ctx.rendered,1);assert.equal(ctx.notified,0);
});
