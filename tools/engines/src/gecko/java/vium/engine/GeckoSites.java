package vium.engine;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;

final class GeckoSites {
    private static String contextId(String name) {
        return "gvctx" + new BigInteger(name.getBytes(StandardCharsets.UTF_8)).toString(16);
    }

    private static boolean matches(String attributes,String requested,Set<String> regular) {
        String id = "";
        for (String item : attributes.replace('^','&').split("&")) {
            if (item.startsWith("privateBrowsingId=") && !item.equals("privateBrowsingId=0")) return false;
            if (item.startsWith("geckoViewSessionContextId=")) id = item.substring(item.indexOf('=')+1);
        }
        return requested == null ? id.isEmpty() || regular.contains(id) : requested.equals(id);
    }

    private static void read(File file,boolean cookies,String requested,Set<String> regular,Set<String> result) {
        if (!file.isFile()) return;
        String sql = cookies ? "SELECT DISTINCT host,originAttributes FROM moz_cookies"
                : "SELECT DISTINCT origin FROM origin";
        try (var db = SQLiteDatabase.openDatabase(file.getPath(),null,
                SQLiteDatabase.OPEN_READONLY | SQLiteDatabase.NO_LOCALIZED_COLLATORS,ignored -> {});
                var rows = db.rawQuery(sql,null)) {
            while (rows.moveToNext()) {
                String value = rows.getString(0);
                if (value == null || value.isEmpty()) continue;
                int marker = value.indexOf('^');
                String attributes = cookies ? rows.getString(1) : marker < 0 ? "" : value.substring(marker);
                if (attributes == null || !matches(attributes,requested,regular)) continue;
                if (cookies) result.add(value.startsWith(".") ? value.substring(1) : value);
                else if (value.startsWith("https://") || value.startsWith("http://"))
                    result.add(marker < 0 ? value : value.substring(0,marker));
            }
        } catch (android.database.sqlite.SQLiteException unavailable) {
            android.util.Log.w("ViumEngine","Gecko site list unavailable");
        }
    }

    static void list(Context context,String requested,Consumer<Collection<String>> done) {
        new Thread(() -> {
            var result = new TreeSet<String>();
            try {
                var regular = new TreeSet<String>();
                for (String key : context.getSharedPreferences("vium_profiles",Context.MODE_PRIVATE).getAll().keySet())
                    if (key.startsWith("vium-regular-")) regular.add(contextId(key));
                String id = requested == null || requested.isEmpty() ? requested : contextId(requested);
                File[] profiles = new File(context.getFilesDir(),"mozilla").listFiles(File::isDirectory);
                if (profiles != null) for (File profile : profiles) {
                    if (java.nio.file.Files.isSymbolicLink(profile.toPath())) continue;
                    read(new File(profile,"cookies.sqlite"),true,id,regular,result);
                    read(new File(profile,"storage.sqlite"),false,id,regular,result);
                }
            } finally {
                new Handler(Looper.getMainLooper()).post(() -> done.accept(result));
            }
        },"GeckoSiteData").start();
    }
}
