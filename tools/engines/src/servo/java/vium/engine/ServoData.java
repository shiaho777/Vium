package vium.engine;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.AtomicFile;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.channels.FileLock;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.UUID;
import java.util.function.Consumer;

final class ServoData {
    private static final UUID NAMESPACE = UUID.fromString("379e56b0-1a76-44c5-a4db-e218c5c8a35d");

    static RandomAccessFile guard(Context context) throws IOException {
        return new RandomAccessFile(new File(context.getNoBackupFilesDir(),"servo-storage.lock"),"rw");
    }

    private static boolean matches(String origin,String site) {
        String host = Uri.parse(origin).getHost();
        return host != null && (host.equals(site) || host.endsWith("." + site));
    }

    private static String originDirectory(String origin) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-1");
        digest.update(ByteBuffer.allocate(16).putLong(NAMESPACE.getMostSignificantBits())
                .putLong(NAMESPACE.getLeastSignificantBits()).array());
        byte[] value = digest.digest(origin.getBytes(StandardCharsets.UTF_8));
        value[6] = (byte)((value[6] & 15) | 80);
        value[8] = (byte)((value[8] & 63) | 128);
        ByteBuffer id = ByteBuffer.wrap(value);
        return new UUID(id.getLong(),id.getLong()).toString();
    }

    private static void clearMap(File root,String file,String field,String site) throws Exception {
        AtomicFile source = new AtomicFile(new File(root,file));
        if (!source.getBaseFile().isFile() && !new File(root,file + ".bak").isFile()) return;
        JSONObject content = new JSONObject(new String(source.readFully(),StandardCharsets.UTF_8));
        JSONObject entries = content.getJSONObject(field);
        var names = new ArrayList<String>();
        var keys = entries.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            if ("cookies_map".equals(field) ? key.equals(site) || key.endsWith("." + site) : matches(key,site))
                names.add(key);
        }
        if (names.isEmpty()) return;
        for (String key : names) {
            if ("origin_descriptors".equals(field))
                remove(new File(new File(root,"webstorage"),originDirectory(key)));
            entries.remove(key);
        }
        var output = source.startWrite();
        try {
            output.write(content.toString().getBytes(StandardCharsets.UTF_8));
            source.finishWrite(output);
        } catch (IOException | RuntimeException failure) {
            source.failWrite(output);
            throw failure;
        }
    }

    private static void remove(File file) throws IOException {
        if (!ServoWorkspace.erase(file)) throw new IOException();
    }

    private static void clearDatabases(File root,String site) throws IOException {
        File base = new File(root,"clientstorage/default_v1");
        File registry = new File(base,"reg.sqlite");
        if (!registry.isFile()) return;
        try (var db = SQLiteDatabase.openDatabase(registry.getPath(),null,
                SQLiteDatabase.OPEN_READWRITE | SQLiteDatabase.NO_LOCALIZED_COLLATORS,ignored -> {})) {
            db.setForeignKeyConstraintsEnabled(true);
            db.beginTransaction();
            try {
                var ids = new ArrayList<String>();
                try (var rows = db.rawQuery("SELECT id,origin FROM shelves",null)) {
                    while (rows.moveToNext()) {
                        if (matches(rows.getString(1),site)) ids.add(rows.getString(0));
                    }
                }
                String sql = "SELECT d.path FROM directories d JOIN databases a ON a.id=d.database_id "
                        + "JOIN bottles b ON b.id=a.bottle_id JOIN buckets k ON k.id=b.bucket_id WHERE k.shelf_id=?";
                String bottles = new File(base,"bottles").getCanonicalPath() + File.separator;
                for (String id : ids) {
                    try (var paths = db.rawQuery(sql,new String[]{id})) {
                        while (paths.moveToNext()) {
                            File path = new File(paths.getString(0)).getCanonicalFile();
                            if (!path.getPath().startsWith(bottles)
                                    || !path.getName().matches("[0-9a-f-]{36}")) throw new IOException();
                            remove(path);
                        }
                    }
                    db.delete("shelves","id=?",new String[]{id});
                }
                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
        }
    }

    private static void collect(File root,String name,String field,java.util.Set<String> sites) {
        File file = new File(root,name);
        if (!file.isFile() || file.length() > 16 * 1024 * 1024) return;
        try {
            var bytes = java.nio.file.Files.readAllBytes(file.toPath());
            var values = new JSONObject(new String(bytes,StandardCharsets.UTF_8)).getJSONObject(field);
            var keys = values.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                var cookies = values.optJSONArray(key);
                if (!"cookies_map".equals(field) || (cookies != null && cookies.length() > 0)) sites.add(key);
            }
        } catch (IOException | org.json.JSONException ignored) {}
    }

    static void list(Context context,Consumer<java.util.Collection<String>> done) {
        new Thread(() -> {
            var sites = new java.util.TreeSet<String>();
            try {
                File root = context.getDir("servo",Context.MODE_PRIVATE);
                collect(root,"cookie_jar.json","cookies_map",sites);
                collect(root,"auth_cache.json","entries",sites);
                collect(root,"localstorage.json","origin_descriptors",sites);
                File registry = new File(root,"clientstorage/default_v1/reg.sqlite");
                if (registry.isFile()) {
                    try (var db = SQLiteDatabase.openDatabase(registry.getPath(),null,
                            SQLiteDatabase.OPEN_READONLY | SQLiteDatabase.NO_LOCALIZED_COLLATORS,ignored -> {});
                            var rows = db.rawQuery("SELECT DISTINCT origin FROM shelves",null)) {
                        while (rows.moveToNext()) sites.add(rows.getString(0));
                    }
                }
            } catch (RuntimeException unavailable) {
                android.util.Log.w("ViumServo","Site list unavailable");
            }
            new Handler(Looper.getMainLooper()).post(() -> done.accept(sites));
        },"ServoSites").start();
    }

    static void clear(Context context,String site,Consumer<Boolean> done) {
        new Thread(() -> {
            boolean success = false;
            try (var file = guard(context)) {
                long end = android.os.SystemClock.elapsedRealtime() + 12000;
                while (android.os.SystemClock.elapsedRealtime() < end) {
                    try (FileLock lock = file.getChannel().tryLock()) {
                        if (lock != null) {
                            File root = context.getDir("servo",Context.MODE_PRIVATE);
                            if (site == null) {
                                for (String name : new String[]{"cookie_jar.json","auth_cache.json","localstorage.json"}) {
                                    remove(new File(root,name));
                                    remove(new File(root,name + ".bak"));
                                    remove(new File(root,name + ".new"));
                                }
                                remove(new File(root,"webstorage"));
                                remove(new File(root,"clientstorage"));
                            } else {
                                clearMap(root,"cookie_jar.json","cookies_map",site);
                                clearMap(root,"auth_cache.json","entries",site);
                                clearMap(root,"localstorage.json","origin_descriptors",site);
                                clearDatabases(root,site);
                            }
                            success = true;
                            break;
                        }
                    }
                    Thread.sleep(80);
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } catch (Exception failure) {
                android.util.Log.w("ViumServo","Could not clear site storage");
            }
            boolean result = success;
            new Handler(Looper.getMainLooper()).post(() -> done.accept(result));
        },"ServoStorage").start();
    }
}
