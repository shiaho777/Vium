package org.chromium.chrome.browser.engine.webview;

import android.content.Context;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.ParcelFileDescriptor;
import android.print.PageRange;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.util.Base64;
import android.util.Base64OutputStream;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import org.chromium.chrome.browser.engine.PageSession;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Predicate;

final class PluginDocument extends PrintDocumentAdapter {
    static final int LIMIT = 12_000_000;
    static final String SNAPSHOT = snapshot(false);
    static final String ARCHIVE = snapshot(true);

    private static String snapshot(boolean archive) {
        return """
            (() => {
              if (!document.body || !document.documentElement) return null;
              const archive = ARCHIVE_ENABLED;
              const assets = [];
              function asset(kind, href, base = document.baseURI) {
                try {
                  const url = new URL(href, base);
                  if (!archive || !['http:', 'https:'].includes(url.protocol) || !href ||
                      url.username || url.password || url.href.length > 4096 || assets.length >= 512) return '';
                  return 'vium-asset-' + (assets.push([kind,url.href]) - 1) + '-end';
                } catch { return ''; }
              }
              function urls(text, base) {
                if (!archive) return text;
                return text.replace(/url\\(\\s*(['"]?)([^'"()]+)\\1\\s*\\)/gi,(all,quote,ref)=>{
                  if (ref.startsWith('#') || /^data:/i.test(ref)) return all;
                  return 'url("' + asset('file',ref,base) + '")';
                });
              }
              async function collect(html) {
                const resources = Object.create(null), seen = new Set();
                const work = assets.filter((_,i)=>html.includes('vium-asset-'+i+'-end'));
                let room = Math.min(8000000,11000000-html.length);
                const controller = typeof AbortController === 'function' ? new AbortController() : null;
                let expired = false;
                const stop = new Promise(resolve=>setTimeout(()=>{
                  expired = true;
                  controller?.abort();
                  resolve();
                },8500));
                async function load() {
                  while (!expired && work.length && room > 0 && seen.size < 64) {
                    const [kind,ref,depth=0] = work.shift();
                    try {
                      const target = new URL(ref);
                      if (depth>3 || seen.has(ref) || target.username || target.password ||
                          target.protocol !== 'https:' || location.protocol !== 'https:') continue;
                      seen.add(ref);
                      const options = {credentials:'include', mode:'cors', redirect:'error', referrerPolicy:'no-referrer'};
                      if (controller) options.signal = controller.signal;
                      const response = await fetch(ref,options);
                      if (response.status!==200 || response.type==='opaque') continue;
                      const mime=(response.headers.get('Content-Type')||'').toLowerCase().split(';')[0].trim();
                      const css=kind==='css'||kind==='import';
                      if (css ? mime!=='text/css' : !/^(image\\/(png|jpeg|webp|gif|bmp|avif|x-icon)|font\\/(woff2?|ttf|otf)|application\\/(font-woff|font-sfnt|x-font-ttf))$/.test(mime)) continue;
                      const limit=Math.min(room,css ? 524288 : 4000000);
                      const length=Number(response.headers.get('Content-Length'));
                      if (length>limit) continue;
                      const parts=[];
                      let size=0;
                      if (response.body && response.body.getReader) {
                        const reader=response.body.getReader();
                        while(true) {
                          const part=await reader.read();
                          if(part.done) break;
                          size+=part.value.byteLength;
                          if (expired||size>limit) {await reader.cancel();break;}
                          parts.push(part.value);
                        }
                      } else if (length>0) {
                        const bytes=new Uint8Array(await response.arrayBuffer());
                        size=bytes.length;
                        parts.push(bytes);
                      }
                      if (!size||expired||size>limit) continue;
                      const blob=new Blob(parts,{type:mime});
                      const data=await new Promise((resolve,reject)=>{
                        const reader=new FileReader();
                        reader.onload=()=>resolve(reader.result);
                        reader.onerror=()=>reject(reader.error);
                        if(css) reader.readAsText(blob); else reader.readAsDataURL(blob);
                      });
                      if (expired||!data||data.length>room) continue;
                      room-=data.length;
                      resources[ref]=[mime,data];
                      if (css && depth<3) {
                        const pattern=/(@import\\s+(?:url\\(\\s*)?|url\\(\\s*)['"]?([^'"()\\s]+)/ig;
                        let match;
                        while(work.length<512 && (match=pattern.exec(data))) {
                          if (/^(#|data:)/i.test(match[2])) continue;
                          try {
                            const link=new URL(match[2],ref);
                            if(link.href.length<=4096) work.push([match[1][0]==='@'?'css':'file',link.href,depth+1]);
                          } catch {}
                        }
                      }
                    } catch {}
                  }
                }
                await Promise.race([Promise.all([load(),load(),load(),load()]), stop]);
                return JSON.stringify({html,assets,resources});
              }
              const owner = document.implementation.createHTMLDocument('');
              const root = owner.importNode(document.documentElement,true);
              const live = Array.from(document.querySelectorAll('*'));
              const nodes = [root,...root.querySelectorAll('*')];
              const scoped = new Set();
              function project(destination, children) {
                destination.replaceChildren();
                for(const child of children) {
                  if(child.nodeType===3) {
                    destination.appendChild(owner.createTextNode(child.data));
                  } else if(child.nodeType===1) {
                    const copy=owner.importNode(child,true);
                    destination.appendChild(copy);
                    const before=live.length;
                    live.push(child,...child.querySelectorAll('*'));
                    nodes.push(copy,...copy.querySelectorAll('*'));
                    if(live.length!==nodes.length||live.length>120000) throw new Error();
                    for(let j=before;j<live.length;j++) scoped.add(j);
                  }
                }
              }
              if (live.length !== nodes.length || live.length > 120000) return null;
              let budget = 8000000;
              for (let i = 0; i < nodes.length; i++) {
                const el = nodes[i], src = live[i], tag = el.localName.toLowerCase();
                if (archive && tag==='iframe') {
                  try {
                    const frame=src.contentDocument;
                    if (frame?.body && frame.defaultView.location.origin===location.origin) {
                      const section=owner.createElement('section');
                      project(section,frame.body.childNodes);
                      el.replaceWith(section);
                      continue;
                    }
                  } catch {}
                }
                if (archive && src.shadowRoot) project(el,src.shadowRoot.childNodes);
                if (archive && tag==='slot' && scoped.has(i) && src.assignedNodes) {
                  const assigned=src.assignedNodes({flatten:true});
                  if(assigned.length) project(el,assigned);
                }
                if (archive && scoped.has(i) && scoped.size<5000) {
                  try {
                    const css=src.ownerDocument.defaultView.getComputedStyle(src);
                    for(const key of ['display','color','background-color','background-image','font-size','font-weight',
                        'line-height','text-align','white-space','padding','margin','border','border-radius','visibility'])
                      el.style.setProperty(key,css.getPropertyValue(key));
                  } catch {}
                }
                if (['script','noscript','template','iframe','frame','object','embed','base','link',
                     'meta','source','track','portal','applet','input','textarea','select','datalist',
                     'audio','animate','set','animatetransform','foreignobject'].includes(tag)) {
                  el.remove();
                  continue;
                }
                for (const a of Array.from(el.attributes)) {
                  const name = a.localName.toLowerCase();
                  if (name.startsWith('on') || (archive && name.startsWith('data-')) || ['src','href','srcdoc','srcset','poster','action',
                      'formaction','ping','background','autoplay','nonce','integrity','contenteditable',
                      'autofocus','value','data','manifest'].includes(name)) el.removeAttributeNode(a);
                }
                if (archive && el.hasAttribute('style'))
                  el.setAttribute('style',urls(el.getAttribute('style'),src.baseURI));
                if (tag === 'a') {
                  try {
                    const url = new URL(src.getAttribute('href'),src.baseURI);
                    if (src.hasAttribute('href') && ['https:','http:'].includes(url.protocol)
                        && !url.username && !url.password) el.setAttribute('href',url.href);
                  } catch {}
                }
                if (tag === 'img' || tag === 'canvas' || tag === 'video') {
                  try {
                    if (archive && tag === 'img' && (src.currentSrc || src.src)) {
                      const ref = asset('image',src.currentSrc || src.src);
                      if (ref) {
                        el.removeAttribute('loading');
                        el.setAttribute('src',ref);
                      }
                    }
                    if (archive && tag === 'video' && src.poster)
                      el.setAttribute('poster',asset('image',src.poster));
                    const w = src.naturalWidth || src.videoWidth || src.width;
                    const h = src.naturalHeight || src.videoHeight || src.height;
                    if (!w || !h || budget <= 0 || w*h > 32000000) continue;
                    const scale = Math.min(1,1600/Math.max(w,h));
                    const canvas = owner.createElement('canvas');
                    canvas.width = Math.max(1,Math.round(w*scale));
                    canvas.height = Math.max(1,Math.round(h*scale));
                    canvas.getContext('2d').drawImage(src,0,0,canvas.width,canvas.height);
                    const data = canvas.toDataURL(w*h > 300000 ? 'image/jpeg' : 'image/png',0.88);
                    if (data.length > budget || !data.startsWith('data:image/')) continue;
                    budget -= data.length;
                    const image = tag === 'img' ? el : owner.createElement('img');
                    if (image !== el) {
                      image.className = el.className;
                      image.style.cssText = el.style.cssText;
                      image.width = src.clientWidth || w;
                      image.height = src.clientHeight || h;
                      el.replaceWith(image);
                    }
                    image.removeAttribute('loading');
                    image.src = data;
                  } catch {}
                }
              }
              const head = root.querySelector('head');
              if (!head) return null;
              for (const style of root.querySelectorAll('style')) style.remove();
              for (const sheet of Array.from(document.styleSheets)) {
                if (sheet.disabled) continue;
                const style = owner.createElement('style');
                try {
                  const base = sheet.href || document.baseURI;
                  const rules = Array.from(sheet.cssRules,rule=>{
                    if (archive && rule.type === 3 && rule.href) {
                      const ref = asset('import',rule.href,base);
                      return rule.cssText.replace(/^@import\\s+(?:url\\(\\s*)?(?:"[^"]*"|'[^']*'|[^\\s;)]+)\\s*\\)?/i,
                          '@import url("' + ref + '") ');
                    }
                    return urls(rule.cssText,base);
                  });
                  if (archive && !rules.length && sheet.href) style.textContent = asset('css',sheet.href);
                  else style.textContent = rules.join('\\n').replace(/<\\/style/ig,'<\\\\/style');
                } catch {
                  if (!archive || !sheet.href) continue;
                  style.textContent = asset('css',sheet.href);
                }
                style.media = sheet.media ? sheet.media.mediaText : '';
                head.appendChild(style);
              }
              if(archive) {
                const walker=owner.createTreeWalker(root,128);
                const comments=[];
                while(walker.nextNode()) comments.push(walker.currentNode);
                for(const comment of comments) comment.remove();
              }
              const policy = owner.createElement('meta');
              policy.httpEquiv = 'Content-Security-Policy';
              policy.content = "default-src 'none'; style-src 'unsafe-inline' data:; img-src data:; font-src data:; base-uri 'none'; form-action 'none'";
              head.prepend(policy);
              const charset = owner.createElement('meta');
              charset.setAttribute('charset','utf-8');
              head.prepend(charset);
              const html = '<!doctype html>' + root.outerHTML;
              return archive ? collect(html) : html;
            })()
            """.replace("ARCHIVE_ENABLED", Boolean.toString(archive));
    }

    static void readDocument(PageSession session, String expected, String expression, int limit, Consumer<String> result) {
        String key = "__vium_document_" + java.util.UUID.randomUUID().toString().replace("-", "");
        String extract = "(() => {const pending = " + expression + "\n;"
                + "const start=data=>{"
                + "if(typeof data!=='string'||!data||data.length>" + limit + ")return null;"
                + "const page=document, name='" + key + "';"
                + "const read=pos=>{"
                + "if (document!==page) return null;"
                + "let end=Math.min(pos+45000,data.length);"
                + "if (end<data.length && /[\\uD800-\\uDBFF]/.test(data[end-1])) end--;"
                + "if (end===data.length) delete globalThis[name];"
                + "return {text:data.slice(pos,end),last:end===data.length};};"
                + "if(data.length>45000){globalThis[name]=read;"
                + "setTimeout(()=>{if(globalThis[name]===read)delete globalThis[name]},90000);}"
                + "return read(0)};"
                + "if(!pending||typeof pending.then!=='function')return start(pending);"
                + "const field='" + key + "';let ready=false,value=null;"
                + "const poll=()=>{if(!ready)return {pending:true};delete globalThis[field];return start(value)};"
                + "globalThis[field]=poll;setTimeout(()=>{if(globalThis[field]===poll)delete globalThis[field]},15000);"
                + "pending.then(s=>{value=s;ready=true},()=>{ready=true});return {pending:true}})()";
        readChunk(session, expected, key, limit, extract, new StringBuilder(), result, 0);
    }

    private static void readChunk(PageSession session, String expected, String key, int limit, String script, StringBuilder data,
            Consumer<String> result, int polls) {
        session.evaluatePageScript(expected, script, value -> {
            if (value == null) {
                result.accept(null);
                return;
            }
            try {
                var chunk = new org.json.JSONObject(value);
                if (chunk.optBoolean("pending") && data.length() == 0 && polls < 100) {
                    new Handler(android.os.Looper.getMainLooper()).postDelayed(
                            () -> readChunk(session, expected, key, limit, "globalThis." + key + "?.(0)",
                                    data, result, polls + 1), 120);
                    return;
                }
                String text = chunk.getString("text");
                boolean last = chunk.getBoolean("last");
                if (text.isEmpty() || text.length() > 45000 || (!last && text.length() < 44999)
                        || data.length() + text.length() > limit) {
                    result.accept(null);
                    return;
                }
                data.append(text);
                if (last) result.accept(data.toString());
                else readChunk(session, expected, key, limit, "globalThis." + key + "?.(" + data.length() + ")",
                        data, result, polls);
            } catch (org.json.JSONException e) {
                result.accept(null);
            }
        });
    }

    static void save(File file, String url, String html, Handler handler, Consumer<Boolean> done) {
        new Thread(() -> {
            boolean success = false;
            try (var out = new BufferedOutputStream(new FileOutputStream(file))) {
                String document = html.startsWith("{") ? new PluginArchive(url).inline(html) : html;
                String boundary = "----Vium" + UUID.randomUUID();
                URI source = URI.create(url);
                String address = source.getScheme() + "://" + source.getRawAuthority().replaceFirst("^.*@", "")
                        + source.getRawPath();
                address = URI.create(address).toASCIIString();
                String header = "From: <Saved by Vium>\r\nSnapshot-Content-Location: " + address
                        + "\r\nMIME-Version: 1.0\r\nContent-Type: multipart/related; type=\"text/html\";"
                        + " boundary=\"" + boundary + "\"\r\n\r\n--" + boundary
                        + "\r\nContent-Type: text/html; charset=UTF-8\r\nContent-Transfer-Encoding: base64"
                        + "\r\nContent-Location: " + address + "\r\n\r\n";
                out.write(header.getBytes(StandardCharsets.US_ASCII));
                try (var body = new Base64OutputStream(out,Base64.CRLF | Base64.NO_CLOSE)) {
                    body.write(document.getBytes(StandardCharsets.UTF_8));
                }
                out.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.US_ASCII));
                success = true;
            } catch (IOException | org.json.JSONException | RuntimeException error) {
                success = false;
            }
            boolean saved = success;
            handler.post(() -> done.accept(saved));
        }, "ViumArchive").start();
    }

    private final Handler mUi = new Handler(android.os.Looper.getMainLooper());
    private final WebView mView;
    private final Runnable mDone;
    private final Runnable mTimeout = this::failed;
    private PrintDocumentAdapter mAdapter;
    private boolean mFinished;
    private boolean mStarted;

    PluginDocument(Context context, Runnable done) {
        mDone = done;
        mView = new WebView(context);
        var settings = mView.getSettings();
        settings.setJavaScriptEnabled(false);
        settings.setBlockNetworkLoads(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
    }

    static void showError(Context context) {
        Toast.makeText(context, java.util.Locale.getDefault().getLanguage().equals("zh") ? "无法打印此页面" : "Could not print this page", Toast.LENGTH_SHORT).show();
    }

    private void failed() {
        if (mFinished) return;
        showError(mView.getContext());
        onFinish();
    }

    void start(String html, String title, Predicate<PrintDocumentAdapter> submit) {
        mView.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView view, String url) {
                if (mFinished || mAdapter != null) return;
                mUi.removeCallbacks(mTimeout);
                mAdapter = view.createPrintDocumentAdapter(title);
                if (!submit.test(PluginDocument.this)) failed();
            }

            @Override public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                failed();
                return true;
            }
        });
        mUi.postDelayed(mTimeout,30000);
        mView.loadDataWithBaseURL(null,html,"text/html","UTF-8",null);
    }

    @Override public void onStart() {
        if (mFinished || mStarted) return;
        mStarted = true;
        mAdapter.onStart();
    }

    @Override public void onLayout(PrintAttributes old, PrintAttributes current,
            CancellationSignal signal, LayoutResultCallback callback, Bundle extras) {
        if (mFinished || signal.isCanceled()) callback.onLayoutCancelled();
        else mAdapter.onLayout(old,current,signal,callback,extras);
    }

    @Override public void onWrite(PageRange[] ranges, ParcelFileDescriptor file,
            CancellationSignal signal, WriteResultCallback callback) {
        if (mFinished || signal.isCanceled()) {
            try {
                file.close();
            } catch (IOException ignored) {}
            callback.onWriteCancelled();
        } else {
            mAdapter.onWrite(ranges,file,signal,callback);
        }
    }

    @Override public void onFinish() {
        if (mFinished) return;
        mFinished = true;
        mUi.removeCallbacks(mTimeout);
        try {
            if (mStarted) mAdapter.onFinish();
        } finally {
            mView.destroy();
            mDone.run();
        }
    }
}
