import assert from 'node:assert/strict'
import {readFileSync} from 'node:fs'
import {runInNewContext} from 'node:vm'

const listeners=new Map(), timers=new Map(), ports=[]
let serial=0
function open(){
  const port={
    sent:[],
    onDisconnect:{addListener:fn=>port.lost=fn},
    onMessage:{addListener:fn=>port.receive=fn},
    postMessage:msg=>port.sent.push(msg),
    disconnect:()=>port.lost()
  }
  ports.push(port)
  return port
}
const ctx={
  crypto,
  location:{href:'https://example.test/member'},
  browser:{runtime:{connectNative:open}},
  addEventListener:(name,fn)=>listeners.set(name,fn),
  setTimeout:fn=>{timers.set(++serial,fn);return serial},
  clearTimeout:id=>timers.delete(id),
  runs:0
}
ctx.top=ctx.window=ctx
const script=new URL('./src/gecko/assets/viumpage/page.js',import.meta.url)
runInNewContext(readFileSync(script,'utf8'),ctx)
function next(){
  assert.equal(timers.size,1)
  const [id,fn]=timers.entries().next().value
  timers.delete(id)
  fn()
  return ports.at(-1)
}
const first=ports[0]
assert.equal(first.sent[0].ready,true)
const documentId=first.sent[0].documentId
const command={id:1,url:ctx.location.href,documentId,script:'++runs'}
first.receive({...command,documentId:'different'})
first.receive({...command,url:'https://example.test/other'})
assert.equal(ctx.runs,0)
first.disconnect()
const second=next()
assert.equal(second.sent[0].documentId,documentId)
first.receive(command)
assert.equal(ctx.runs,0)
second.receive(command)
assert.equal(ctx.runs,1)
second.disconnect()
const third=next()
third.receive(command)
assert.equal(third.sent.at(-1).value,'1')
assert.equal(ctx.runs,1)
third.receive({ack:1,documentId})
third.receive({...command,id:2})
assert.equal(ctx.runs,2)
third.disconnect()
listeners.get('pagehide')()
assert.equal(timers.size,0)
listeners.get('pageshow')()
assert.equal(ports.length,4)
assert.equal(ports.at(-1).sent[0].ready,true)
listeners.get('pagehide')()
assert.equal(timers.size,0)
console.log('Gecko page port passed reconnect, reply replay, stale document and page lifecycle checks')
