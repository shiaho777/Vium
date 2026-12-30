package vium.engine;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import org.json.JSONObject;
import org.json.JSONArray;
import java.util.UUID;
import java.util.function.Consumer;

final class PageTools {
    interface Runner { void run(String script, Consumer<String> reply); }
    private final EngineService.Slot slot;
    private final Runner runner;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private String current;
    private String token;
    private int epoch;
    private boolean polling;
    private boolean connected;
    private long until;
    private final Runnable tick = this::poll;

    PageTools(EngineService.Slot slot,Runner runner) {
        this.slot = slot;
        this.runner = runner;
    }

    void reset() {
        epoch++;
        token = null;
        connected = false;
        current = null;
        polling = false;
        handler.removeCallbacks(tick);
    }

    void attach(String url) {
        reset();
        if (!EngineService.web(url)) return;
        current = url;
        int page = epoch;
        runner.run("navigator.userAgent",value -> {
            if (page == epoch && value != null) slot.event("agent",unquote(value));
        });
        if (!url.startsWith("https://") || slot.autofill == null || slot.login == null) return;
        token = "__vium_" + UUID.randomUUID().toString().replace("-","");
        String setup = String.format(java.util.Locale.ROOT,"""
                (() => {
                  if (window !== top || location.href !== %s) return;
                  const queue=[], listeners=[], token=%s;
                  const send=globalThis.__viumForm || globalThis.webkit?.messageHandlers?.viumForm?.postMessage?.bind(globalThis.webkit.messageHandlers.viumForm);
                  const channel = login => ({
                    postMessage: data => {
                      if (typeof data !== 'string' || data.length > 24576) return;
                      if (send) {
                        try { send(JSON.stringify({token,login,data})); return; } catch (_) {}
                      }
                      if (queue.length < 12) queue.push({token,login,data});
                    },
                    addEventListener: (name,listener) => {
                      if (name === 'message') listeners[Number(login)]=listener;
                    }
                  });
                  const ViumAutofill=channel(false), ViumCredentials=channel(true);
                  const doc=document;
                  Object.defineProperty(globalThis,token,{value:(index,data) => {
                    if (document !== doc || location.href !== %s) return null;
                    if (index === -1) return queue.splice(0);
                    listeners[index]?.({data});
                  }});
                """,JSONObject.quote(url),JSONObject.quote(token),JSONObject.quote(url));
        runner.run(setup+slot.autofill+"\n"+slot.login+"\nreturn !!send;})()",value -> {
            if (page == epoch) connected = "true".equals(value);
        });
    }

    private static String unquote(String data) {
        try {
            Object value = new org.json.JSONTokener(data).nextValue();
            if (value instanceof String text) return text;
        } catch (org.json.JSONException ignored) {}
        return data;
    }

    void message(String value) {
        if (!slot.visible || token == null || value == null || value.length() > 64000) return;
        try {
            JSONObject entry = new JSONObject(value);
            if (!token.equals(entry.getString("token"))) return;
            Bundle b = new Bundle();
            b.putString("token",token);
            b.putString("url",current);
            b.putString("value",entry.getString("data"));
            b.putBoolean("login",entry.getBoolean("login"));
            slot.emit("form",b);
        } catch (org.json.JSONException ignored) {}
    }

    void touch() {
        if (connected || token == null || !slot.visible) return;
        until = android.os.SystemClock.uptimeMillis() + 9800;
        handler.removeCallbacks(tick);
        handler.postDelayed(tick,85);
    }

    private void poll() {
        if (!slot.visible || token == null || polling) return;
        polling = true;
        int page = epoch;
        runner.run("globalThis."+token+"?.(-1)", result -> {
            if (page != epoch) return;
            polling = false;
            if (result != null && result.length() <= 96000) {
                try {
                    JSONArray list = new JSONArray(unquote(result));
                    for (int i=0; i<list.length(); ++i) {
                        message(list.getJSONObject(i).toString());
                    }
                } catch (org.json.JSONException ignored) {}
            }
            if (android.os.SystemClock.uptimeMillis() < until) handler.postDelayed(tick,180);
        });
    }

    void fill(Bundle data) {
        if (!slot.visible || token == null || !token.equals(data.getString("token"))
                || !current.equals(data.getString("url"))) return;
        runner.run("globalThis."+token+"?.("+(data.getBoolean("login") ? 1 : 0)+","
                +JSONObject.quote(data.getString("value",""))+")", ignored -> {});
    }

    void mute(boolean value) {
        runner.run(String.format(java.util.Locale.ROOT,"""
                (() => {
                  const key = Symbol.for("vium.muted");
                  const old = window[key];
                  if (old) old.stop();
                  delete window[key];
                  if (!%s) return;
                  const media = new Set();
                  const mute = el => {
                    if (el instanceof HTMLMediaElement && !el.muted) {
                      media.add(el);
                      el.muted = true;
                    }
                  };
                  const update = e => mute(e.target);
                  document.querySelectorAll('audio,video').forEach(mute);
                  document.addEventListener('play',update,true);
                  document.addEventListener('volumechange',update,true);
                  window[key] = {stop() {
                    document.removeEventListener('play',update,true);
                    document.removeEventListener('volumechange',update,true);
                    for(const el of media) el.muted = false;
                  }};
                })()
                """,value),ignored -> {});
    }

    void find(String text,boolean forward) {
        String script = String.format(java.util.Locale.ROOT,"""
                (() => {
                    const text=%s;
                    const key=Symbol.for('vium.find');
                    const old=window[key];
                    if (old?.range) getSelection()?.removeAllRanges();
                    if (!text) { delete window[key]; return '0/0'; }
                    const walker=document.createTreeWalker(document.body,NodeFilter.SHOW_TEXT);
                    const needle=text.toLowerCase(), ranges=[];
                    while(walker.nextNode() && ranges.length<5000) {
                      const node=walker.currentNode, parent=node.parentElement;
                      if(!parent || !parent.getClientRects().length || ['SCRIPT','STYLE','NOSCRIPT'].includes(parent.tagName)) continue;
                      const str=node.data.toLowerCase();
                      for(let i=str.indexOf(needle);i>=0 && ranges.length<5000;i=str.indexOf(needle,i+needle.length)) {
                        let range=document.createRange();
                        if(i+needle.length>node.length) break;
                        range.setStart(node,i);range.setEnd(node,i+needle.length);
                        if(range.getClientRects().length) ranges.push(range);
                      }
                    }
                    if(!ranges.length) { delete window[key]; return '0/0'; }
                    const index=old?.text===text ? (old.index+%s+ranges.length)%%ranges.length : 0;
                    const range=ranges[index];
                    window[key]={text,index,range};
                    getSelection().removeAllRanges();getSelection().addRange(range);
                    range.startContainer.parentElement.scrollIntoView({block:'center'});
                    return (index+1)+'/'+ranges.length;
                })()
                """,JSONObject.quote(text),forward ? "1":"-1");
        runner.run(script, value -> {
            if (value == null) return;
            var parts = unquote(value).split("/");
            if (parts.length != 2) return;
            try { slot.result(Integer.parseInt(parts[0]), Integer.parseInt(parts[1])); }
            catch (NumberFormatException ignored) {}
        });
    }
}
