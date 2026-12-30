package org.chromium.chrome.browser.engine.webview;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.RemoteException;

import com.google.common.net.InternetDomainName;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;

public final class EngineData {
    private static final Set<String> BUSY = new HashSet<>();
    private static final Set<String> LOCKED = new HashSet<>();
    private static final Map<String,Long> GENERATIONS = new java.util.HashMap<>();

    private EngineData() {}

    public static String domain(String input) {
        String host = EngineRegistry.host(input);
        if (host == null) return null;
        if ("localhost".equals(host) || android.util.Patterns.IP_ADDRESS.matcher(host).matches()) return host;
        try {
            var domain = InternetDomainName.from(host);
            if (domain.isUnderPublicSuffix()) return domain.topPrivateDomain().toString();
            return domain.isPublicSuffix() || !host.contains(".") ? null : host;
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    static boolean locked(String id) { return LOCKED.contains(id); }

    static long generation(String id) { return GENERATIONS.getOrDefault(id,0L); }

    private static String key(String id,String profile) {
        return "storage:" + id + (profile == null || profile.isEmpty() ? "" : ":" + profile);
    }

    static void observe(Context context,String id,String profile,String url,long generation) {
        if (BUSY.contains(id) || generation != generation(id)
                || (profile != null && !profile.startsWith("vium-regular-"))) return;
        String origin = WebViewPermissionRequests.httpOrigin(url,true);
        if (origin == null) return;
        var values = origins(context,id,profile == null ? "" : profile);
        if (values.add(origin)) EngineRegistry.prefs(context).edit()
                .putStringSet(key(id,profile),values).apply();
    }

    private static Set<String> origins(Context context,String id,String profile) {
        var prefs = EngineRegistry.prefs(context);
        var info = EngineRegistry.installed(context,id);
        long installed = info == null ? -1 : info.firstInstallTime;
        String epoch = "storage-install:" + id;
        String prefix = key(id,null);
        if (installed != prefs.getLong(epoch,-1)) {
            var editor = prefs.edit().putLong(epoch,installed);
            for (String name : prefs.getAll().keySet())
                if (name.equals(prefix) || name.startsWith(prefix + ":")) editor.remove(name);
            editor.apply();
            return new HashSet<>();
        }
        if (profile != null) return new HashSet<>(prefs.getStringSet(key(id,profile),Set.of()));
        var result = new HashSet<String>();
        for (String name : prefs.getAll().keySet())
            if (name.equals(prefix) || name.startsWith(prefix + ":"))
                result.addAll(prefs.getStringSet(name,Set.of()));
        return result;
    }

    static void query(Context context,String id,String profile,Consumer<Set<String>> callback) {
        var info = EngineRegistry.installed(context,id);
        if (info == null || BUSY.contains(id) || (profile != null && !profile.isEmpty()
                && !EngineRegistry.capabilities(info,id).isolatedProfiles())) {
            callback.accept(Set.of());
            return;
        }
        if (!EngineRegistry.capabilities(info,id).siteStorage()) {
            callback.accept(origins(context,id,profile));
            return;
        }
        var result = new HashSet<String>();
        long version = generation(id);
        new Request(context.getApplicationContext(),id,"list",null,profile,info.applicationInfo.uid,ok -> {
            if (generation(id) != version || BUSY.contains(id)) {
                callback.accept(Set.of());
                return;
            }
            result.addAll(origins(context,id,profile));
            callback.accept(result);
        },result).start();
    }

    public static boolean supportsSingleSite(String id) {
        return !EngineRegistry.SYSTEM.equals(id) || WebViewProfileSessions.supportsSiteDataDeletion();
    }

    public static void sites(Context context,String id,Consumer<List<String>> callback) {
        if (EngineRegistry.SYSTEM.equals(id)) {
            WebViewProfileSessions.getInstance(context).getSiteData(null,false).getEntries(
                    android.webkit.WebStorage.getInstance(),entries -> {
                        var result = new TreeSet<String>();
                        for (var entry : entries) {
                            String site = domain(entry.origin());
                            if (site != null) result.add(site);
                        }
                        callback.accept(new ArrayList<>(result));
                    });
            return;
        }
        query(context,id,null,origins -> {
            var sites = new TreeSet<String>();
            for (String origin : origins) {
                String site = domain(origin);
                if (site != null) sites.add(site);
            }
            callback.accept(new ArrayList<>(sites));
        });
    }

    private static void forget(Context context,String id,String profile,String site) {
        var prefs = EngineRegistry.prefs(context);
        String prefix = key(id,profile);
        var editor = prefs.edit();
        for (String name : prefs.getAll().keySet()) {
            if (!name.equals(prefix) && !(profile == null && name.startsWith(prefix + ":"))) continue;
            if (site == null) editor.remove(name);
            else {
                var values = new HashSet<>(prefs.getStringSet(name,Set.of()));
                values.removeIf(origin -> {
                    String host = EngineRegistry.host(origin);
                    return host != null && (site.equals(host) || host.endsWith("." + site));
                });
                editor.putStringSet(name,values);
            }
        }
        editor.apply();
    }

    public static void clear(Context context,String id,String scope,String site,Consumer<Boolean> callback) {
        clear(context,id,scope,site,null,callback);
    }

    public static boolean clearBrowsingData(Context context,String regularId,boolean sites,boolean cache,
            String host,java.util.function.BiConsumer<Boolean,Boolean> callback) {
        String site = host == null ? null : domain(host);
        if ((!sites && !cache) || (host != null && (site == null || !sites || cache))) return false;
        String profile = regularId == null ? "" : WebViewProfileSessions.getRegularProfileName(regularId);
        var operations = new java.util.ArrayDeque<Consumer<Consumer<Boolean>>>();
        boolean[] result = {true,true};
        operations.add(reply -> {
            Runnable finished = () -> reply.accept(true);
            boolean started = false;
            try {
                started = site != null
                        ? WebViewProfileSessions.clearSiteData(context,regularId,null,site,finished)
                        : WebViewProfileSessions.clearProfileData(context,regularId,null,sites,cache,finished);
            } catch (RuntimeException unavailable) {
                started = false;
            }
            if (!started) {
                result[0] = !sites;
                result[1] = !cache;
                reply.accept(false);
            }
        });
        for (String id : EngineRegistry.IDS) {
            var info = EngineRegistry.installed(context,id);
            if (info == null || (regularId != null && !EngineRegistry.capabilities(info,id).isolatedProfiles()))
                continue;
            if (sites) operations.add(reply -> clear(context,id,site == null ? "sites" : "site",site,profile,ok -> {
                result[0] &= ok;
                reply.accept(ok);
            }));
            if (cache) operations.add(reply -> clear(context,id,"cache",null,profile,ok -> {
                result[1] &= ok;
                reply.accept(ok);
            }));
        }
        new Consumer<Boolean>() {
            @Override public void accept(Boolean ignored) {
                var next = operations.poll();
                if (next == null) callback.accept(result[0],result[1]);
                else next.accept(this);
            }
        }.accept(true);
        return true;
    }

    private static void clear(Context context,String id,String scope,String site,String profile,Consumer<Boolean> callback) {
        if (!Set.of("site","sites","cache").contains(scope)
                || ("site".equals(scope) != (site != null))
                || (site != null && !site.equals(domain(site))) || BUSY.contains(id)) {
            callback.accept(false);
            return;
        }
        if (EngineRegistry.SYSTEM.equals(id)) {
            Runnable success = () -> callback.accept(true);
            boolean started = site != null
                    ? WebViewProfileSessions.clearSiteData(context,null,null,site,success)
                    : WebViewProfileSessions.clearProfileData(context,null,null,
                            scope.equals("sites"),scope.equals("cache"),success);
            if (!started) callback.accept(false);
            return;
        }
        var info = EngineRegistry.installed(context,id);
        var capabilities = EngineRegistry.capabilities(info,id);
        if (info == null || !capabilities.siteStorage()) {
            callback.accept(false);
            return;
        }
        var pages = WebViewProfileSessions.getInstance(context).regularPlugins(id);
        boolean cache = "cache".equals(scope);
        boolean exclusive = capabilities.dedicatedProcess() && !cache;
        if (exclusive) {
            for (var page : pages) {
                if (!page.canReleaseStorage()) {
                    callback.accept(false);
                    return;
                }
            }
        }
        BUSY.add(id);
        if (!cache) GENERATIONS.put(id,generation(id)+1);
        var app = context.getApplicationContext();
        if (exclusive) {
            LOCKED.add(id);
            for (var page : pages) page.releaseStorage();
        }
        Consumer<Boolean> complete = ok -> {
            BUSY.remove(id);
            if (!cache) {
                GENERATIONS.put(id,generation(id)+1);
                if (ok) forget(app,id,profile,site);
            }
            if (exclusive) {
                LOCKED.remove(id);
                for (var page : WebViewProfileSessions.getInstance(app).regularPlugins(id))
                    page.storageReady();
            }
            callback.accept(ok);
        };
        if (cache && capabilities.dedicatedProcess()) {
            var operations = new ArrayList<Consumer<Consumer<Boolean>>>();
            for (var page : pages) operations.add(page::clearProcessCache);
            runAll(operations,complete);
            return;
        }
        new Request(app,id,scope,site,profile,info.applicationInfo.uid,complete,null).start();
    }

    static void runAll(List<Consumer<Consumer<Boolean>>> operations,Consumer<Boolean> done) {
        if (operations.isEmpty()) {
            done.accept(true);
            return;
        }
        int[] pending = {operations.size()};
        boolean[] success = {true};
        for (var operation : operations) {
            boolean[] answered = {false};
            Consumer<Boolean> reply = ok -> {
                if (answered[0]) return;
                answered[0] = true;
                success[0] &= ok;
                if (--pending[0] == 0) done.accept(success[0]);
            };
            try { operation.accept(reply); }
            catch (RuntimeException failure) { reply.accept(false); }
        }
    }

    private static final class Request implements ServiceConnection,Runnable {
        private final Context mContext;
        private final String mId;
        private final String mScope;
        private final String mHost;
        private final String mProfile;
        private final int mUid;
        private final Consumer<Boolean> mCallback;
        private final Handler mHandler = new Handler(Looper.getMainLooper());
        private final Set<String> mResults;
        private boolean mBound;
        private boolean mFinished;
        private boolean mSent;

        Request(Context context,String id,String scope,String host,String profile,int uid,Consumer<Boolean> callback,Set<String> results) {
            mResults = results;
            mContext = context;
            mId = id;
            mScope = scope;
            mHost = host;
            mProfile = profile;
            mUid = uid;
            mCallback = callback;
        }

        void start() {
            try {
                mBound = mContext.bindService(EngineRegistry.service(mId),this,Context.BIND_AUTO_CREATE);
                if (mBound) mHandler.postDelayed(this,mResults == null ? 30000 : 4000);
                else finish(false);
            } catch (RuntimeException unavailable) { finish(false); }
        }

        @Override public void run() { finish(false); }
        @Override public void onServiceDisconnected(ComponentName name) { finish(false); }
        @Override public void onBindingDied(ComponentName name) { finish(false); }
        @Override public void onNullBinding(ComponentName name) { finish(false); }
        @Override public void onServiceConnected(ComponentName name,IBinder binder) {
            if (mFinished || mSent) return;
            var current = EngineRegistry.installed(mContext,mId);
            if (current == null || current.applicationInfo.uid != mUid
                    || !EngineRegistry.service(mId).getComponent().equals(name)) {
                finish(false);
                return;
            }
            mSent = true;
            Message message = Message.obtain();
            Bundle args = new Bundle();
            args.putString("action",mResults == null ? "clearData" : "listData");
            args.putString("scope",mScope);
            if (mProfile != null) args.putString("storageProfile",mProfile);
            if (mHost != null) args.putString("host",mHost);
            message.setData(args);
            message.replyTo = new Messenger(new Handler(Looper.getMainLooper(),reply -> {
                if (mFinished || reply.sendingUid != mUid) return true;
                if (mResults != null && reply.arg1 == 1) {
                    var sites = reply.getData().getStringArrayList("sites");
                    if (sites != null) for (String site : sites) {
                        String host = EngineRegistry.host(site);
                        if (host == null) continue;
                        String origin = WebViewPermissionRequests.httpOrigin(site,true);
                        mResults.add(origin == null ? "https://" + host : origin);
                    }
                }
                finish(reply.arg1 == 1);
                return true;
            }));
            try { new Messenger(binder).send(message); }
            catch (RemoteException | RuntimeException failure) { finish(false); }
        }

        private void finish(boolean ok) {
            if (mFinished) return;
            mFinished = true;
            mHandler.removeCallbacks(this);
            if (mBound) {
                try { mContext.unbindService(this); } catch (IllegalArgumentException ignored) {}
            }
            mCallback.accept(ok);
        }
    }
}
