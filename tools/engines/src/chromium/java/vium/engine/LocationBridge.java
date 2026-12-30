package vium.engine;

import android.content.Context;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Handler;
import android.os.Looper;
import com.cefrium.CefriumBrowser;
import org.json.JSONObject;

final class LocationBridge implements LocationListener {
    private static final String SCRIPT = """
            (() => {
              if (!isSecureContext || top !== window || !navigator.geolocation ||
                  !/^https?:$/.test(location.protocol) || window.__viumPosition) return;
              const policy=document.permissionsPolicy || document.featurePolicy;
              if (!policy?.allowsFeature('geolocation')) return;
              const list=new Map(), geo=navigator.geolocation;
              const nonce=Array.from(crypto.getRandomValues(new Uint32Array(4))).join('_');
              let next=0;
              const notify=()=>window.__viumLocate?.('');
              const error=code=>({code,PERMISSION_DENIED:1,POSITION_UNAVAILABLE:2,TIMEOUT:3,
                  message:['','Permission denied','Location unavailable','Timeout'][code]});
              const cancel=id=>{
                clearTimeout(list.get(id)?.timer);
                list.delete(id);
                if (!list.size) notify();
              };
              const request=(watch,success,fail,options)=>{
                if (typeof success !== 'function') throw new TypeError('Missing position callback');
                const id=++next;
                list.set(id,{watch,success,fail,timeout:options?.timeout});
                notify();
                return id;
              };
              Object.defineProperty(window,'__viumPosition',{value:(id,position,code)=>{
                if (!id) return list.size && !document.hidden && policy.allowsFeature('geolocation') ? nonce : '';
                if (id !== nonce || document.hidden || !policy.allowsFeature('geolocation')) return;
                for(const [key,item] of Array.from(list)){
                  if (code === -1) {
                    if (!item.timer && Number.isFinite(item.timeout) && item.timeout < 2147483647) {
                      item.timer=setTimeout(()=>{
                        if (!item.watch) cancel(key);
                        if (typeof item.fail === 'function') item.fail(error(3));
                      },Math.max(0,item.timeout));
                    }
                    continue;
                  }
                  clearTimeout(item.timer);
                  if(!item.watch || code) list.delete(key);
                  queueMicrotask(()=>{
                    if(code) { if(typeof item.fail==='function') item.fail(error(code)); }
                    else item.success(position);
                  });
                }
                return list.size;
              }});
              Object.defineProperties(geo,{
                getCurrentPosition:{configurable:true,value:(...args)=>{request(false,...args)}},
                watchPosition:{configurable:true,value:(...args)=>request(true,...args)},
                clearWatch:{configurable:true,value:id=>cancel(Number(id))}
              });
              document.addEventListener('visibilitychange',notify);
              window.addEventListener('pageshow',notify);
            })()
            """;
    private final EngineService.Slot slot;
    private final CefriumBrowser browser;
    private final LocationManager manager;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable update = this::check;
    private final Runnable timeout = () -> dispatch(null,2);
    private boolean listening;
    private boolean checking;
    private boolean closed;
    private int pending;
    private int generation;
    private String document;
    private String page;
    private String initialized;

    LocationBridge(Context context,CefriumBrowser browser,EngineService.Slot slot) {
        this.slot = slot;
        this.browser = browser;
        manager = context.getSystemService(LocationManager.class);
        browser.executeDevToolsMethod("Runtime.addBinding","{\"name\":\"__viumLocate\"}",(ok,result) -> {});
        browser.addDocumentStartJavaScript(SCRIPT,java.util.Set.of("*"));
    }

    void ready() {
        initialized = browser.getUrl();
        if (EngineService.web(initialized)) {
            browser.evaluateJavaScript(SCRIPT);
            wake();
        }
    }

    void wake() {
        if (closed || !slot.visible || initialized == null) return;
        main.removeCallbacks(update);
        main.postDelayed(update,75);
    }

    void reset() {
        generation++;
        main.removeCallbacks(update);
        main.removeCallbacks(timeout);
        if (pending != 0) slot.withdraw(pending);
        pending = 0;
        if (listening) manager.removeUpdates(this);
        listening = false;
        checking = false;
        document = null;
        page = null;
    }

    void navigate() {
        reset();
        initialized = null;
    }

    void close() {
        closed = true;
        navigate();
    }

    private void check() {
        if (closed || checking || !slot.visible || !EngineService.web(initialized)) return;
        String url = browser.getUrl();
        if (!initialized.equals(url)) return;
        int epoch = generation;
        checking = true;
        browser.evaluateJavaScript("isSecureContext && location.href === "+JSONObject.quote(url)
                +" && window.__viumPosition?.()",raw -> {
            if (epoch != generation || closed) return;
            checking = false;
            if (raw == null || !raw.matches("\"[0-9_]{7,48}\"") || !slot.visible || !url.equals(browser.getUrl())) {
                reset();
                return;
            }
            if (raw.equals(document)) {
                if (listening) armTimeouts();
                return;
            }
            reset();
            document = raw;
            page = url;
            int id = generation;
            pending = slot.permission(url,new String[]{"LOCATION"},allow -> {
                if (id != generation) return;
                pending = 0;
                if (!allow) dispatch(null,1);
                else listen();
            });
        });
    }

    private void armTimeouts() {
        browser.evaluateJavaScript("isSecureContext && location.href === "+JSONObject.quote(page)
                +" && window.__viumPosition?.("+document+",null,-1)");
    }

    private void listen() {
        armTimeouts();
        if (manager != null && slot.visible && page.equals(browser.getUrl())) {
            try {
                for (String provider : manager.getProviders(true)) {
                    if (LocationManager.PASSIVE_PROVIDER.equals(provider)) continue;
                    manager.requestLocationUpdates(provider,1000,1,this,Looper.getMainLooper());
                    listening = true;
                }
            } catch (SecurityException | IllegalArgumentException ignored) {}
        }
        if (!listening) dispatch(null,2);
        else main.postDelayed(timeout,30000);
    }

    @Override public void onLocationChanged(Location location) {
        if (listening) dispatch(location,0);
    }

    private void dispatch(Location fix,int error) {
        main.removeCallbacks(timeout);
        if (closed || !slot.visible || document == null || !page.equals(browser.getUrl())) {
            reset();
            return;
        }
        String value = "null";
        if (fix != null) {
            value = "{coords:{latitude:"+fix.getLatitude()+",longitude:"+fix.getLongitude()
                    +",accuracy:"+fix.getAccuracy()+",altitude:null,altitudeAccuracy:null,heading:null,speed:null},timestamp:"
                    +fix.getTime()+"}";
        }
        int epoch = generation;
        browser.evaluateJavaScript("isSecureContext && location.href === "+JSONObject.quote(page)
                +" && window.__viumPosition?.("+document+","+value+","+error+")",count -> {
            if (epoch == generation && (count == null || !count.matches("[1-9][0-9]*"))) reset();
        });
    }
}
