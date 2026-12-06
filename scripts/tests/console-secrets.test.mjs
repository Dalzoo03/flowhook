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

for(const name of ['endpointForm','keyForm']) {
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
      vm.runInContext(functionSource(name,name==='endpointForm'?'keyForm':'revokeKey'),context);
      vm.runInContext(`${name}()`,context);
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
