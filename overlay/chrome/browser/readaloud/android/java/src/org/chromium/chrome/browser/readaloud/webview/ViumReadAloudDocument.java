package org.chromium.chrome.browser.readaloud.webview;

import org.json.JSONException;
import org.json.JSONObject;

import org.chromium.build.annotations.NullMarked;
import org.chromium.build.annotations.Nullable;
import org.chromium.chrome.browser.tab.Tab;
import org.chromium.chrome.browser.translate.TranslateBridge;

import java.util.Locale;
import java.util.function.Consumer;

@NullMarked
record ViumReadAloudDocument(String url, String title, String publisher, String language, String text) {
    static final String COLLECT = """
            ()=>{
              if(!document.body)return null;
              const candidates=Array.from(document.querySelectorAll('article,main,[role=main]'));
              candidates.sort((a,b)=>b.innerText.length-a.innerText.length);
              const root=candidates.find(e=>e.innerText.trim().length>=100)||document.body;
              const walker=document.createTreeWalker(root,NodeFilter.SHOW_TEXT);
              let text='',lastBlock=null,trailing=false,node;
              const spans=[];
              while((node=walker.nextNode())) {
                const parent=node.parentElement, raw=node.data;
                if(!parent || !raw.trim() || parent.closest('script,style,noscript,template,input,textarea,select,[hidden],[aria-hidden=true],[contenteditable]')) continue;
                const style=getComputedStyle(parent);
                if(style.visibility==='hidden'||style.visibility==='collapse') continue;
                const visible=document.createRange(); visible.selectNodeContents(node);
                if(visible.getClientRects().length===0) continue;
                const block=parent.closest('p,li,h1,h2,h3,h4,h5,h6,div,section,article,blockquote,pre,tr')||root;
                const first=raw.search(/\\S/), value=raw.trim();
                if(text) {
                  if(block!==lastBlock) text+='\\n';
                  else if(trailing||first>0) text+=' ';
                }
                const start=text.length; text+=value;
                spans.push({node,start,end:text.length,nodeStart:first});
                lastBlock=block; trailing=first+value.length<raw.length;
                if(text.length>400000) return null;
              }
              return {text,spans};
            }
            """;
    private static final String EXTRACT = """
            (()=>{
              const article=(%s)();
              if(!article||!article.text)return null;
              return {title:document.title||'',publisher:document.querySelector('meta[property="og:site_name"]')?.content||location.hostname,
                text:article.text,language:document.documentElement.lang||''};
            })()
            """.formatted(COLLECT);

    static void extract(Tab tab, Consumer<@Nullable ViumReadAloudDocument> callback) {
        String url = tab.getPageSession().getLastCommittedPageUrl();
        if (url == null || tab.isNativePage() || tab.isShowingErrorPage()) {
            callback.accept(null);
            return;
        }
        tab.getPageSession().evaluatePageScript(url, EXTRACT, value -> {
            if (value == null) {
                callback.accept(null);
                return;
            }
            try {
                JSONObject result = new JSONObject(value);
                String language = TranslateBridge.getCurrentLanguage(tab);
                if (language.isEmpty() || language.equals("und")) language = result.optString("language");
                if (language.isEmpty() || language.equals("und")) language = Locale.getDefault().toLanguageTag();
                callback.accept(new ViumReadAloudDocument(url, result.optString("title"),
                        result.optString("publisher"), language, result.getString("text")));
            } catch (JSONException e) {
                callback.accept(null);
            }
        });
    }

    static String baseLanguage(String code) {
        String language = Locale.forLanguageTag(code).getLanguage();
        return "he".equals(language) ? "iw" : language;
    }
}
