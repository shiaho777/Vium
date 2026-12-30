import json
import re
import textwrap
from pathlib import Path

root = Path(__file__).resolve().parent
host = root.parents[1] / 'overlay/chrome/browser/engine/android/webview/java/src/org/chromium/chrome/browser/engine/webview'
plugin = root / 'src/main/java/vium/engine'


def block(source):
    return textwrap.dedent(source.split('"""')[1]).replace('\\\\', '\\')


autofill = (host / 'WebViewAutofillInteraction.java').read_text()
login = (host / 'WebViewCredentialInteraction.java').read_text()
tools = (plugin / 'PageTools.java').read_text()
fields = re.findall(r'"([a-z0-9-]+)"', autofill.split('FIELDS = Set.of(')[1].split(');')[0])
url = 'https://vium.test/login'
token = '__vium_playwright'
setup = block(tools.split('String setup = ')[1]) % tuple(map(json.dumps, [url, token, url]))
script = setup + (block(autofill) % json.dumps(fields)) + '\n' + block(login) + '\nreturn !!send;})()'
run = """async page => {
const check=(v,m)=>{if(!v)throw new Error(m)}
const url='https://vium.test/login'
await page.route('**/*',r=>r.fulfill({status:200,contentType:'text/html',body:`
<form method=post action=/login><input id=user autocomplete=username><input id=pw type=password autocomplete=current-password><button id=go>login</button></form>
<form method=post action=/address><input id=who autocomplete=name><input id=address autocomplete=street-address><input id=contact autocomplete=email></form>
<form method=post action=https://outside.test/login><input id=no type=password><input id=wrong autocomplete=email></form>
`}))
await page.goto(url)
const cdp=await page.context().newCDPSession(page)
const frameId=(await cdp.send('Page.getFrameTree')).frameTree.frame.id
const {executionContextId:contextId}=await cdp.send('Page.createIsolatedWorld',{frameId,worldName:'vium.forms'})
const run=async expression=>{
 const {result,exceptionDetails}=await cdp.send('Runtime.evaluate',{expression,contextId,returnByValue:true})
 if(exceptionDetails)throw new Error(exceptionDetails.exception.description)
 return result.value
}
await run(ACTUAL)
const take=async()=> (await run('__vium_playwright(-1)')).map(v=>JSON.parse(v.data))
const send=async(i,data)=>run('__vium_playwright('+i+','+JSON.stringify(JSON.stringify(data))+')')
await page.locator('#pw').click()
const ask=(await take()).at(-1)
check(ask?.requestId,'password focus')
await send(1,{requestId:ask.requestId,username:'user-test',password:'fixture-only'})
check((await page.locator('#user').inputValue())==='user-test','username')
check((await page.locator('#pw').inputValue())==='fixture-only','password')
await page.evaluate(()=>document.querySelector('form').onsubmit=e=>e.preventDefault())
await page.locator('#go').click()
check((await take()).some(v=>v.type==='submit' && v.username==='user-test' && v.password==='fixture-only'),'submit')
await page.locator('#who').click()
const address=(await take()).at(-1)
check(address?.field==='name','autofill focus')
await send(0,{id:address.id,values:{name:'Test User','street-address':'Demo Road',email:'test@example.invalid'}})
check((await page.locator('#address').inputValue())==='Demo Road','address')
check((await page.locator('#contact').inputValue())==='test@example.invalid','email')
await page.locator('#no').click()
await page.locator('#wrong').click()
check(!(await take()).some(v=>v.type==='fill'),'cross-origin')
await page.locator('#pw').fill('')
await page.locator('#user').click()
await page.locator('#pw').click()
const old=(await take()).at(-1)
check(old?.requestId,'focus for stale test')
await page.evaluate(()=>history.pushState({},'', '/other'))
await send(1,{requestId:old.requestId,password:'stale'})
check((await page.locator('#pw').inputValue())==='','stale')
return 'OK: isolated login, password, submission, address, email, cross-origin rejection, stale document rejection'
}"""
if __name__ == '__main__':
    print(run.replace('ACTUAL', json.dumps(script)), end='')
