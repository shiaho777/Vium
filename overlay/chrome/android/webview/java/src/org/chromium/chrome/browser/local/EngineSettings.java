package org.chromium.chrome.browser.local;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.format.Formatter;
import android.widget.EditText;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.FileProvider;
import androidx.preference.PreferenceFragmentCompat;

import org.chromium.base.supplier.MonotonicObservableSupplier;
import org.chromium.base.supplier.ObservableSuppliers;
import org.chromium.base.supplier.SettableMonotonicObservableSupplier;
import org.chromium.base.task.PostTask;
import org.chromium.base.task.TaskTraits;
import org.chromium.chrome.R;
import org.chromium.chrome.browser.engine.webview.EngineData;
import org.chromium.chrome.browser.engine.webview.EngineRegistry;
import org.chromium.chrome.browser.settings.ChromeBaseSettingsFragment;
import org.chromium.components.browser_ui.settings.ChromeBasePreference;
import org.chromium.components.browser_ui.settings.ChromeSwitchPreference;
import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Locale;
import java.util.concurrent.Callable;

public final class EngineSettings extends ChromeBaseSettingsFragment {
    private final SettableMonotonicObservableSupplier<String> mTitle = ObservableSuppliers.createMonotonic();
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private ActivityResultLauncher<String[]> mOpen;
    private ActivityResultLauncher<Intent> mPermission;
    private record PendingInstall(String id,long build) {}
    private PendingInstall mPending;
    private EngineStore mJob;
    private JSONArray mCatalog = new JSONArray();
    private boolean mStore;
    private boolean mRefreshing;
    private boolean mOffline;
    private boolean mRefreshAgain;
    private String mFilter = "";
    private AlertDialog mProgress;

    static void addSetting(PreferenceFragmentCompat parent) {
        var context = parent.requireContext();
        var pref = new ChromeBasePreference(context);
        pref.setKey("vium_engines");
        pref.setOrder(4);
        pref.setTitle(R.string.vium_engine_engines);
        pref.setSummary(name(EngineRegistry.selected(context)));
        pref.setFragment(EngineSettings.class.getName());
        parent.getPreferenceScreen().addPreference(pref);
    }

    private static String name(String id) {
        return switch (id) {
            case "gecko" -> "GeckoView";
            case "chromium" -> "Chromium · Cefrium";
            case "webkit" -> "WPE WebKit";
            case "servo" -> "Servo";
            default -> "Android System WebView";
        };
    }

    private String technology(String id) {
        return switch (id) {
            case "gecko" -> "Mozilla Firefox · Gecko · SpiderMonkey";
            case "chromium" -> "Chromium 158 · Blink · V8";
            case "servo" -> "Rust · WebRender · " + getString(R.string.vium_engine_experimental);
            case "webkit" -> "Igalia · WebKit · JavaScriptCore · " + getString(R.string.vium_engine_experimental);
            default -> getString(R.string.vium_engine_system_info);
        };
    }

    @Override public @AnimationType int getAnimationType() { return AnimationType.PROPERTY; }

    @Override public MonotonicObservableSupplier<String> getPageTitle() { return mTitle; }

    @Override public void onCreatePreferences(Bundle state, String root) {
        mStore = getArguments() != null && getArguments().getBoolean("catalog");
        mTitle.set(getString(mStore ? R.string.vium_engine_store : R.string.vium_engine_engines));
        setPreferenceScreen(getPreferenceManager().createPreferenceScreen(requireContext()));
        mOpen = registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
            if (uri == null) return;
            var task = new EngineStore(requireContext());
            transfer(task,null,() -> task.read(uri));
        });
        mPermission = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
            if (mPending != null && requireContext().getPackageManager().canRequestPackageInstalls())
                resumeInstall(mPending.id(),mPending.build());
        });
        var prefs = EngineRegistry.prefs(requireContext());
        try {
            mCatalog = EngineStore.parseIndex(prefs.getString("catalog","").getBytes(StandardCharsets.UTF_8));
        } catch (Exception missing) {
            mCatalog = new JSONArray();
        }
        if (state != null) {
            mFilter = state.getString("filter","");
            String retry = state.getString("permissionEngine");
            long build = state.getLong("permissionBuild",0);
            if (retry != null && EngineRegistry.IDS.contains(retry) && build > 0)
                mPending = new PendingInstall(retry,build);
        }
        if (mStore || (prefs.getBoolean("auto",true)
                && System.currentTimeMillis() - prefs.getLong("checked",0) > 86400000L)) refresh();
    }

    @Override public void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("filter",mFilter);
        if (mPending != null) {
            state.putString("permissionEngine",mPending.id());
            state.putLong("permissionBuild",mPending.build());
        }
    }

    @Override public void onResume() {
        super.onResume();
        render();
    }

    @Override public void onDestroy() {
        if (mJob != null) mJob.paused = true;
        if (mProgress != null) mProgress.dismiss();
        mHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private ChromeBasePreference row(String title, String summary, Runnable click) {
        ChromeBasePreference pref = new ChromeBasePreference(requireContext());
        pref.setTitle(title);
        pref.setSummary(summary);
        pref.setPersistent(false);
        if (click != null) pref.setOnPreferenceClickListener(item -> { click.run(); return true; });
        else pref.setSelectable(false);
        getPreferenceScreen().addPreference(pref);
        return pref;
    }

    private void render() {
        if (!isAdded()) return;
        var context = requireContext();
        var prefs = EngineRegistry.prefs(context);
        String active = EngineRegistry.selected(context);
        getPreferenceScreen().removeAll();
        if (mStore) {
            row(getString(R.string.vium_engine_search), mFilter.isEmpty() ? null : mFilter,
                    () -> input(R.string.vium_engine_search,mFilter, value -> { mFilter = value.trim(); render(); }));
        } else {
            row(getString(R.string.vium_engine_selected),name(active),null);
            if (prefs.contains("failed")) row(getString(R.string.vium_engine_fallback),null,null);
            var provider = android.webkit.WebView.getCurrentWebViewPackage();
            row(name("system"),getString(R.string.vium_engine_system_info)
                    + (provider == null ? "" : " · " + provider.versionName), () -> select("system"));
            row(getString(R.string.vium_manage_engine_data),name(EngineRegistry.SYSTEM),
                    () -> manageData(EngineRegistry.SYSTEM));
            var list = new ArrayList<String>();
            for (int i = 0; i < mCatalog.length(); ++i)
                list.add(name(mCatalog.optJSONObject(i).optString("id")));
            var link = row(getString(R.string.vium_engine_store),
                    list.isEmpty() ? getString(R.string.vium_engine_search) : String.join(" · ",list), null);
            link.setSelectable(true);
            link.setFragment(EngineSettings.class.getName());
            link.getExtras().putBoolean("catalog",true);
            row(getString(R.string.vium_engine_import),getString(R.string.vium_engine_import_info),
                    () -> mOpen.launch(new String[]{"application/zip","application/x-zip-compressed","application/octet-stream"}));
        }
        int visible = 0;
        var cache = new EngineStore(context);
        for (String id : EngineRegistry.IDS) {
            var installed = EngineRegistry.installed(context,id);
            long staged = prefs.getLong("staged:" + id,0);
            if (staged > 0 && !cache.hasPackage(id,staged)) {
                prefs.edit().remove("staged:" + id).remove("verified:" + id + ":" + staged).apply();
                staged = 0;
            }
            if (staged > 0 && mFilter.isEmpty()) {
                if (installed != null && installed.getLongVersionCode() >= staged) {
                    prefs.edit().remove("staged:" + id).remove("verified:" + id + ":" + staged)
                            .remove("disabled:" + id).apply();
                } else {
                    long build = staged;
                    row(name(id) + " · " + getString(R.string.vium_engine_install),
                            getString(R.string.vium_engine_verified),() -> resumeInstall(id,build));
                }
            }
            JSONObject entry = null;
            for (int i = 0; i < mCatalog.length(); i++) {
                var item = mCatalog.optJSONObject(i);
                if (id.equals(item.optString("id"))) entry = item;
            }
            if (installed == null && (!mStore || entry == null)) continue;
            if (!(name(id) + " " + technology(id)).toLowerCase(Locale.ROOT)
                    .contains(mFilter.toLowerCase(Locale.ROOT))) continue;
            visible++;
            var item = entry;
            boolean update = installed != null && item != null
                    && installed.getLongVersionCode() < item.optLong("build");
            boolean supported = installed != null || (EngineRegistry.supportsBuild(id,item == null ? 0 : item.optLong("build"))
                    && (item == null || Build.VERSION.SDK_INT >= item.optInt("minSdk")));
            String version = installed == null ? item.optString("version") : installed.versionName;
            String status = !supported ? getString(R.string.vium_engine_restricted)
                    : installed == null ? getString(R.string.vium_engine_download) + " · "
                            + Formatter.formatFileSize(context,item.optLong("size"))
                    : update ? getString(R.string.vium_engine_update)
                    : getString(id.equals(active) ? R.string.vium_engine_selected : R.string.vium_engine_installed);
            long partial = item == null ? 0 : cache.resumable(item);
            if (partial > 0 && supported && (installed == null || update)) {
                row(name(id) + " · " + getString(R.string.vium_engine_resume),
                        Formatter.formatFileSize(context,partial) + " / " +
                                Formatter.formatFileSize(context,item.optLong("size")),() -> download(item));
                continue;
            }
            row(name(id),technology(id) + "\n" + version + " · " + status,
                    () -> actions(id,item)).setEnabled(supported || installed != null);
        }
        if (mRefreshing) row(getString(R.string.vium_engine_checking),null,null);
        else if (mOffline) row(getString(R.string.vium_engine_retry),null,this::refresh);
        else if (mStore && visible == 0) row(getString(R.string.vium_engine_empty),null,null);
        if (!mStore) {
            row(getString(R.string.vium_site_engine),getString(R.string.vium_site_hint),
                    () -> input(R.string.vium_site_engine,"",this::pickSiteEngine));
            EngineRegistry.rules(context).forEach((host,id) -> {
                boolean unavailable = !EngineRegistry.SYSTEM.equals(id)
                        && (prefs.getBoolean("disabled:" + id,false) || EngineRegistry.installed(context,id) == null);
                row(host,name(id) + (unavailable ? " · " + name(EngineRegistry.SYSTEM) : ""),
                        () -> pickSiteEngine(host));
            });
            String base = prefs.getString("source","");
            row(getString(R.string.vium_engine_source),base.isEmpty() ? getString(R.string.vium_engine_auto)
                    : base.equals(EngineStore.ORIGIN) ? getString(R.string.vium_engine_direct)
                    : base.equals(EngineStore.MIRROR) ? getString(R.string.vium_engine_mirror) : base,this::sources);
            if (!mRefreshing && !mOffline) row(getString(R.string.vium_engine_check),null,this::refresh);
            ChromeSwitchPreference auto = new ChromeSwitchPreference(context);
            auto.setPersistent(false);
            auto.setTitle(R.string.vium_engine_checks);
            auto.setSummary(R.string.vium_engine_checks_info);
            auto.setChecked(prefs.getBoolean("auto",true));
            auto.setOnPreferenceChangeListener((p,v) -> {
                prefs.edit().putBoolean("auto",(boolean)v).apply();
                return true;
            });
            getPreferenceScreen().addPreference(auto);
            row(getString(R.string.vium_engine_hint),null,null);
        }
    }

    private void select(String id) {
        EngineRegistry.select(requireContext(),id);
        toast(id.equals(EngineRegistry.selected(requireContext())) ? R.string.vium_engine_active
                : R.string.vium_engine_restricted);
        render();
    }

    private void actions(String id, JSONObject item) {
        var current = EngineRegistry.installed(requireContext(),id);
        boolean installed = current != null;
        if (!installed && item == null) {
            render();
            return;
        }
        boolean update = installed && item != null && current.getLongVersionCode() < item.optLong("build");
        ArrayList<String> labels = new ArrayList<>();
        ArrayList<Runnable> tasks = new ArrayList<>();
        if (installed) {
            labels.add(getString(R.string.vium_engine_use));
            tasks.add(() -> select(id));
            labels.add(getString(R.string.vium_engine_defaults));
            tasks.add(() -> defaults(id));
            if (EngineRegistry.capabilities(current,id).siteStorage()) {
                labels.add(getString(R.string.vium_manage_engine_data));
                tasks.add(() -> manageData(id));
            }
            labels.add(getString(R.string.vium_engine_data));
            tasks.add(() -> {
                try {
                    startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:" + EngineRegistry.packageName(id))));
                } catch (android.content.ActivityNotFoundException | SecurityException error) {
                    toast(R.string.vium_engine_restricted);
                }
            });
        }
        if (!installed || update) {
            labels.add(getString(update ? R.string.vium_engine_update : R.string.vium_engine_download)
                    + " · " + Formatter.formatFileSize(requireContext(), item.optLong("size")));
            tasks.add(() -> download(item));
        }
        if (installed) {
            labels.add(getString(R.string.vium_engine_remove));
            tasks.add(() -> startActivity(new Intent(Intent.ACTION_DELETE,
                    Uri.parse("package:" + EngineRegistry.packageName(id)))));
        }
        if (item != null) {
            for (String field : new String[]{"source","license"}) {
                String url = item.optString(field);
                if (!url.startsWith("https://")) continue;
                labels.add(getString(field.equals("source") ? R.string.vium_engine_origin : R.string.vium_engine_license));
                tasks.add(() -> startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(url))));
            }
        }
        new AlertDialog.Builder(requireContext()).setTitle(name(id))
                .setItems(labels.toArray(new String[0]),(dialog,which) -> tasks.get(which).run())
                .setNegativeButton(android.R.string.cancel,null).show();
    }

    private void refresh() {
        if (mRefreshing) {
            mRefreshAgain = true;
            return;
        }
        mRefreshing = true;
        render();
        var store = new EngineStore(requireContext());
        PostTask.postTask(TaskTraits.USER_VISIBLE_MAY_BLOCK, () -> {
            JSONArray loaded;
            try { loaded = store.refresh(); }
            catch (Exception failure) { loaded = null; }
            JSONArray result = loaded;
            PostTask.postTask(TaskTraits.UI_DEFAULT, () -> {
                mRefreshing = false;
                if (!isAdded()) return;
                if (mRefreshAgain) {
                    mRefreshAgain = false;
                    refresh();
                    return;
                }
                mOffline = result == null;
                if (result != null) mCatalog = result;
                render();
            });
        });
    }

    private void input(int title, String initial, java.util.function.Consumer<String> callback) {
        EditText text = new EditText(requireContext());
        text.setSingleLine();
        text.setText(initial);
        text.selectAll();
        new AlertDialog.Builder(requireContext()).setTitle(title).setView(text)
                .setPositiveButton(android.R.string.ok,(d,n) -> callback.accept(text.getText().toString()))
                .setNegativeButton(android.R.string.cancel,null).show();
    }

    private void manageData(String id) {
        var labels = new ArrayList<String>();
        labels.add(getString(R.string.vium_clear_engine_cache));
        labels.add(getString(R.string.vium_clear_engine_sites));
        if (EngineData.supportsSingleSite(id)) labels.add(getString(R.string.vium_clear_one_site));
        new AlertDialog.Builder(requireContext()).setTitle(name(id))
                .setItems(labels.toArray(new String[0]),(dialog,index) -> {
                    if (index == 2) pickDataSite(id);
                    else confirmClear(id,index == 0 ? "cache" : "sites",null);
                }).setNegativeButton(android.R.string.cancel,null).show();
    }

    private void pickDataSite(String id) {
        EngineData.sites(requireContext(),id,sites -> {
            if (!isAdded()) return;
            var labels = new ArrayList<String>();
            labels.add(getString(R.string.vium_enter_data_site));
            labels.addAll(sites);
            new AlertDialog.Builder(requireContext()).setTitle(name(id))
                    .setItems(labels.toArray(new String[0]),(dialog,index) -> {
                        if (index > 0) confirmClear(id,"site",sites.get(index - 1));
                        else input(R.string.vium_enter_data_site,"",value -> {
                            String site = EngineData.domain(value);
                            if (site == null) toast(R.string.vium_site_invalid);
                            else confirmClear(id,"site",site);
                        });
                    }).setNegativeButton(android.R.string.cancel,null).show();
        });
    }

    private void confirmClear(String id,String scope,String site) {
        String message = site != null ? getString(R.string.vium_clear_site_confirm,site)
                : getString("cache".equals(scope) ? R.string.vium_clear_engine_cache
                        : EngineRegistry.SYSTEM.equals(id) ? R.string.vium_clear_system_confirm
                        : R.string.vium_clear_engine_confirm);
        if ("servo".equals(id) && !"cache".equals(scope))
            message += "\n\n" + getString(R.string.vium_servo_storage_pause);
        new AlertDialog.Builder(requireContext()).setTitle(name(id)).setMessage(message)
                .setNegativeButton(android.R.string.cancel,null)
                .setPositiveButton(android.R.string.ok,(dialog,which) -> {
                    Context context = requireContext().getApplicationContext();
                    EngineData.clear(context,id,scope,site,ok -> {
                        Toast.makeText(context,ok ? R.string.vium_engine_cleared : R.string.vium_clear_failed,
                                Toast.LENGTH_LONG).show();
                        if (isAdded()) render();
                    });
                }).show();
    }

    private void pickSiteEngine(String input) {
        String host = EngineRegistry.host(input);
        if (host == null) {
            toast(R.string.vium_site_invalid);
            return;
        }
        var ids = new ArrayList<String>();
        ids.add(EngineRegistry.SYSTEM);
        for (String id : EngineRegistry.IDS)
            if (EngineRegistry.installed(requireContext(),id) != null) ids.add(id);
        var names = new ArrayList<String>();
        names.add(getString(R.string.vium_site_default));
        for (String id : ids) names.add(name(id));
        String selected = EngineRegistry.rules(requireContext()).get(host);
        int checked = selected == null ? 0 : ids.contains(selected) ? ids.indexOf(selected) + 1 : -1;
        new AlertDialog.Builder(requireContext()).setTitle(host)
                .setSingleChoiceItems(names.toArray(new String[0]),checked,(dialog,index) -> {
                    try {
                        EngineRegistry.route(requireContext(),host,index == 0 ? null : ids.get(index-1));
                        render();
                    } catch (IllegalArgumentException unavailable) {
                        toast(R.string.vium_engine_restricted);
                    }
                    dialog.dismiss();
                }).setNegativeButton(android.R.string.cancel,null).show();
    }

    private void defaults(String id) {
        var prefs = EngineRegistry.prefs(requireContext());
        int zoom = prefs.getInt("zoom:" + id,100);
        int delay = prefs.getInt("sleep:" + id,0);
        String[] entries = {
                getString(R.string.vium_engine_desktop),
                getString(R.string.vium_engine_muted),
                getString(R.string.vium_engine_scale) + " · " + zoom + "%",
                getString(R.string.vium_engine_sleep) + " · " + sleepLabel(delay),
                getString(R.string.vium_reset_options)};
        String[] flags = {"desktop:" + id,"mute:" + id};
        for (int i = 0; i < flags.length; ++i)
            if (prefs.getBoolean(flags[i],false)) entries[i] = "✓  " + entries[i];
        new AlertDialog.Builder(requireContext()).setTitle(R.string.vium_engine_defaults)
                .setItems(entries,(dialog,i) -> {
                    if (i < flags.length) {
                        prefs.edit().putBoolean(flags[i],!prefs.getBoolean(flags[i],false)).apply();
                    } else if (i < 4) {
                        boolean scale = i == 2;
                        int[] values = scale ? new int[]{75,90,100,110,125,150,175,200} : new int[]{0,5,15,30,60};
                        String[] labels = new String[values.length];
                        for (int n = 0; n < labels.length; n++)
                            labels[n] = scale ? values[n] + "%" : sleepLabel(values[n]);
                        new AlertDialog.Builder(requireContext()).setTitle(scale
                                ? R.string.vium_engine_scale : R.string.vium_engine_sleep)
                                .setItems(labels,(picker,n) -> {
                                    prefs.edit().putInt((scale ? "zoom:" : "sleep:") + id,values[n]).apply();
                                    defaults(id);
                                }).show();
                        return;
                    } else {
                        prefs.edit().remove(flags[0]).remove(flags[1]).remove("zoom:" + id)
                                .remove("sleep:" + id).apply();
                    }
                    defaults(id);
                }).setNegativeButton(android.R.string.cancel,null).show();
    }

    private String sleepLabel(int minutes) {
        return minutes == 0 ? getString(R.string.vium_sleep_never) : getString(R.string.vium_minutes,minutes);
    }

    private void sources() {
        String[] labels = {getString(R.string.vium_engine_auto),getString(R.string.vium_engine_direct),
                getString(R.string.vium_engine_mirror),getString(R.string.vium_engine_custom)};
        var prefs = EngineRegistry.prefs(requireContext());
        new AlertDialog.Builder(requireContext()).setTitle(R.string.vium_engine_source)
                .setItems(labels,(dialog,index) -> {
                    if (index == 3) {
                        input(R.string.vium_engine_custom,prefs.getString("custom","https://"),value -> {
                            try {
                                String base = EngineStore.custom(value);
                                prefs.edit().putString("custom",base).putString("source",base).apply();
                                refresh();
                            } catch (IllegalArgumentException error) { toast(R.string.vium_engine_invalid); }
                        });
                    } else {
                        prefs.edit().putString("source",new String[]{"", EngineStore.ORIGIN,
                                EngineStore.MIRROR}[index]).apply();
                        refresh();
                    }
                }).show();
    }

    private void download(JSONObject item) {
        var task = new EngineStore(requireContext());
        transfer(task,item,() -> task.download(item));
    }

    private void transfer(EngineStore task, JSONObject item, Callable<EngineStore.EnginePackage> operation) {
        if (mJob != null) return;
        mJob = task;
        var builder = new AlertDialog.Builder(requireContext()).setCancelable(false)
                .setTitle(item == null ? getString(R.string.vium_engine_import) : name(item.optString("id")))
                .setMessage(R.string.vium_engine_checking_zip)
                .setNegativeButton(android.R.string.cancel,(d,i) -> task.canceled = true);
        if (item != null) builder.setNeutralButton(R.string.vium_engine_pause,(d,i) -> task.paused = true);
        var dialog = builder.show();
        mProgress = dialog;
        if (item != null) {
            mHandler.post(new Runnable() {
                @Override public void run() {
                    if (mJob != task || !dialog.isShowing() || !isAdded()) return;
                    long size = item.optLong("size");
                    dialog.setMessage(task.bytes >= size ? getString(R.string.vium_engine_checking_zip)
                            : task.source + "\n" + Formatter.formatFileSize(requireContext(),task.bytes)
                                    + " / " + Formatter.formatFileSize(requireContext(),size)
                                    + "  ·  " + task.bytes * 100 / size + "%");
                    mHandler.postDelayed(this,350);
                }
            });
        }
        PostTask.postTask(TaskTraits.USER_VISIBLE_MAY_BLOCK, () -> {
            EngineStore.EnginePackage result;
            int issue = item == null ? R.string.vium_engine_invalid : R.string.vium_engine_failed;
            try { result = operation.call(); }
            catch (Exception failure) {
                if (failure instanceof java.io.EOFException) issue = R.string.vium_engine_space;
                result = null;
            }
            var ready = result;
            int error = issue;
            PostTask.postTask(TaskTraits.UI_DEFAULT,() -> {
                mJob = null;
                dialog.dismiss();
                if (!isAdded() || task.canceled) return;
                if (task.paused && item != null) {
                    new AlertDialog.Builder(requireContext()).setTitle(R.string.vium_engine_paused)
                            .setPositiveButton(R.string.vium_engine_resume,(d,i) -> download(item))
                            .setNegativeButton(android.R.string.cancel,null).show();
                } else if (ready == null) { toast(error); render(); }
                else new AlertDialog.Builder(requireContext()).setTitle(name(ready.id()) + " " + ready.version())
                        .setMessage(getString(R.string.vium_engine_verified) + "\n\n" + getString(R.string.vium_engine_details))
                        .setPositiveButton(R.string.vium_engine_install,(d,i) -> install(ready))
                        .setNegativeButton(android.R.string.cancel,null).show();
            });
        });
    }

    private void resumeInstall(String id,long build) {
        if (mJob != null || !isAdded()) return;
        mPending = null;
        Context context = requireContext().getApplicationContext();
        var task = new EngineStore(context);
        transfer(task,null,() -> {
            try { return task.recover(id,build); }
            catch (Exception invalid) {
                var prefs = EngineRegistry.prefs(context);
                if (prefs.getLong("staged:" + id,0) == build)
                    prefs.edit().remove("staged:" + id).remove("verified:" + id + ":" + build).apply();
                throw invalid;
            }
        });
    }

    private void install(EngineStore.EnginePackage pkg) {
        var context = requireContext();
        try {
            if (!context.getPackageManager().canRequestPackageInstalls()) {
                mPending = new PendingInstall(pkg.id(),pkg.build());
                toast(R.string.vium_engine_unknown);
                mPermission.launch(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + context.getPackageName())));
                return;
            }
            mPending = null;
            Uri uri = FileProvider.getUriForFile(context,context.getPackageName() + ".FileProvider",pkg.apk());
            startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(uri,
                    "application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        } catch (RuntimeException problem) { toast(R.string.vium_engine_failed); }
    }

    private void toast(int message) {
        Toast.makeText(requireContext(),message,Toast.LENGTH_LONG).show();
    }
}
